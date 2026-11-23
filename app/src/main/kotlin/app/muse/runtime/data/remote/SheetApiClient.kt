// ASSUMPTION: 設計書 §2.5 の `GET {gasUrl}?cursor={last_cursor}` を実装する。
//             GAS は 302 で googleusercontent へリダイレクトするため追従するが、
//             各ホップで「https のみ・ユーザー情報なし・リダイレクト最大 3 回」を検証する
//             （GAS のホストはユーザー入力のため allowlist 照合はしない。INV-10 の https と
//             リダイレクト規則だけを適用する。理由: 送信先が端末利用者の設定値であり、
//             allowlist はスクリプトの http.* 用に予約されている）。
// ASSUMPTION: 応答本文は 4MB まで（200 entries × 256KB を超えない範囲の保守値）。
//             超過は SyncNetworkException（全体破棄）。
// ASSUMPTION: タイムアウトは接続 10 秒・読取 30 秒・全体 60 秒。
// ASSUMPTION: クエリパラメータは URL へ文字列連結せず、HttpUrl で組み立てる（エンコード漏れ防止）。
// ASSUMPTION: `If-None-Match` は送らない（GAS は ETag を返さない想定）。last_etag は将来用に保持する。
// INV-8: 例外メッセージに URL・本文・シークレットを含めない。HTTP ステータスと例外種別のみ。
// INV-10: https 限定・リダイレクト再検証。スクリプト由来の通信ではないため SSRF の IP 検証は
//         行わないが、`http://` へのダウングレードは必ず拒否する。
package app.muse.runtime.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 同期通信の失敗（全体破棄）。
 *
 * @property kind 例外種別（ログに出すのはこれだけ: INV-8）
 * @property httpStatus 取得できた場合の HTTP ステータス
 */
class SyncNetworkException(
    val kind: Kind,
    val httpStatus: Int? = null,
    override val message: String = kind.name,
) : Exception(message) {
    enum class Kind {
        /** GAS URL が不正（https でない等）。 */
        INVALID_URL,

        /** 接続・DNS・TLS の失敗。 */
        NETWORK,

        /** タイムアウト。 */
        TIMEOUT,

        /** リダイレクト過多・許可されないリダイレクト。 */
        REDIRECT,

        /** 4xx。 */
        CLIENT_ERROR,

        /** 5xx。 */
        SERVER_ERROR,

        /** 本文が大きすぎる。 */
        TOO_LARGE,

        /** 空応答。 */
        EMPTY,
    }
}

/**
 * 同期応答の取得（設計書 §2.5）。
 */
interface SheetApiClient {
    /**
     * @param gasUrl 設定画面で入力された GAS Web App の URL
     * @param cursor 前回のカーソル（null は初回）
     * @return 応答本文（JSON 文字列）
     */
    suspend fun fetch(gasUrl: String, cursor: String?): String
}

/**
 * OkHttp 実装。
 *
 * @param client 共有の OkHttpClient（証明書ピン留め等は行わない: GAS は Google 管理）
 */
class OkHttpSheetApiClient(
    private val client: OkHttpClient = defaultClient(),
) : SheetApiClient {

    override suspend fun fetch(gasUrl: String, cursor: String?): String = withContext(Dispatchers.IO) {
        val baseUrl = gasUrl.trim().toHttpUrlOrNull()
            ?: throw SyncNetworkException(SyncNetworkException.Kind.INVALID_URL)
        if (!baseUrl.isHttps) throw SyncNetworkException(SyncNetworkException.Kind.INVALID_URL)
        if (baseUrl.username.isNotEmpty() || baseUrl.password.isNotEmpty()) {
            throw SyncNetworkException(SyncNetworkException.Kind.INVALID_URL)
        }
        val initialUrl = if (cursor.isNullOrEmpty()) {
            baseUrl
        } else {
            baseUrl.newBuilder().addQueryParameter("cursor", cursor).build()
        }

        var current = initialUrl
        var hops = 0
        while (true) {
            val request = Request.Builder()
                .url(current)
                .header("Accept", "application/json")
                .get()
                .build()
            val outcome: FetchOutcome = try {
                client.newCall(request).execute().use { response ->
                    if (response.isRedirect || response.code in 300..399) {
                        val location = response.header("Location")
                            ?: throw SyncNetworkException(SyncNetworkException.Kind.REDIRECT, response.code)
                        FetchOutcome.Moved(response.code, location)
                    } else {
                        FetchOutcome.Body(readBody(response))
                    }
                }
            } catch (e: SyncNetworkException) {
                throw e
            } catch (e: java.net.SocketTimeoutException) {
                throw SyncNetworkException(SyncNetworkException.Kind.TIMEOUT)
            } catch (e: IOException) {
                throw SyncNetworkException(SyncNetworkException.Kind.NETWORK)
            }
            when (outcome) {
                is FetchOutcome.Body -> return@withContext outcome.json
                is FetchOutcome.Moved -> {
                    hops++
                    if (hops > MAX_REDIRECTS) {
                        throw SyncNetworkException(SyncNetworkException.Kind.REDIRECT, outcome.status)
                    }
                    // 各ホップで https を必須にする（http へのダウングレードは拒否: INV-10）
                    val next = current.resolve(outcome.location)
                        ?: throw SyncNetworkException(SyncNetworkException.Kind.REDIRECT, outcome.status)
                    if (!next.isHttps) throw SyncNetworkException(SyncNetworkException.Kind.REDIRECT, outcome.status)
                    if (next.username.isNotEmpty() || next.password.isNotEmpty()) {
                        throw SyncNetworkException(SyncNetworkException.Kind.REDIRECT, outcome.status)
                    }
                    current = next
                }
            }
        }
        // Kotlin は while(true) を Nothing と推論しないため、到達不能な throw で型を確定させる
        @Suppress("UNREACHABLE_CODE")
        throw SyncNetworkException(SyncNetworkException.Kind.NETWORK)
    }

    /** 1 リクエスト分の結果（本文かリダイレクト）。 */
    private sealed interface FetchOutcome {
        data class Body(val json: String) : FetchOutcome

        data class Moved(val status: Int, val location: String) : FetchOutcome
    }

    /** 成功応答の本文を読む（サイズ上限付き）。 */
    private fun readBody(response: okhttp3.Response): String {
        if (response.code in 400..499) throw SyncNetworkException(SyncNetworkException.Kind.CLIENT_ERROR, response.code)
        if (response.code in 500..599) throw SyncNetworkException(SyncNetworkException.Kind.SERVER_ERROR, response.code)
        if (!response.isSuccessful) throw SyncNetworkException(SyncNetworkException.Kind.NETWORK, response.code)
        val body = response.body ?: throw SyncNetworkException(SyncNetworkException.Kind.EMPTY, response.code)
        val length = body.contentLength()
        if (length > MAX_BODY_BYTES) throw SyncNetworkException(SyncNetworkException.Kind.TOO_LARGE, response.code)
        val bytes = body.bytes()
        if (bytes.isEmpty()) throw SyncNetworkException(SyncNetworkException.Kind.EMPTY, response.code)
        if (bytes.size.toLong() > MAX_BODY_BYTES) {
            throw SyncNetworkException(SyncNetworkException.Kind.TOO_LARGE, response.code)
        }
        return bytes.toString(Charsets.UTF_8)
    }

    companion object {
        /** 応答本文の上限（200 entries × 256KB を超えない保守値）。 */
        const val MAX_BODY_BYTES = 4L * 1024 * 1024

        /** 追従するリダイレクトの最大回数（設計書 §2.5 の GAS 302 を許容する範囲）。 */
        const val MAX_REDIRECTS = 3

        /** 自動リダイレクトを無効化し、タイムアウトを固定する。 */
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
