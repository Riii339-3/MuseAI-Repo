// ASSUMPTION: 設計書 §3.5 の http 共通制限を OkHttp で実装する（P6 の AppContainer が配線する）。
//             - https のみ・allowlist 完全一致（`*.example.com` のサブドメイン一致も可）
//             - 接続直前の IP 検証 + 解決済み IP への固定（カスタム Dns）
//             - リダイレクトは手動で最大 3 ホップ（各ホップで URL・IP を再検証）
//             - 禁止ヘッダーは NetworkPolicy.checkHeaders で除去（INV-10）
//             - クッキージャーは持たない・Set-Cookie は返さない
// INV-10: 検証を 1 つでも飛ばさない。判断に迷う入力は拒否する（fail-closed）。
// INV-8: 例外メッセージに URL のクエリ・本文を含めない。
// ASSUMPTION: NetworkPolicy は object（設計書 §4.7 の NetworkPolicyTest と同じ静的 API）。
package app.muse.runtime.platform.adapter

import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.tier2.HttpRequest
import app.muse.runtime.bridge.tier2.HttpResponse
import app.muse.runtime.bridge.tier2.HttpTransport
import app.muse.runtime.security.NetworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * スクリプトの `http.*` 実行（設計書 §3.5、Tier 2）。
 */
class OkHttpHttpTransport : HttpTransport {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        // 解決結果を検証して「その IP に固定」する（DNS リバインディング対策）
        .dns(VerifyingDns)
        .callTimeout(MAX_TIMEOUT_MILLIS + 5_000, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun execute(request: HttpRequest): HttpResponse = withContext(Dispatchers.IO) {
        var currentUrl = request.url
        var hops = 0
        while (true) {
            // ---- 1. URL・allowlist の再検証（毎ホップ）----
            when (NetworkPolicy.checkUrl(currentUrl, request.allowlist)) {
                is NetworkPolicy.Decision.Allow -> Unit
                is NetworkPolicy.Decision.Deny -> throw MuseError.permissionDenied("url rejected")
            }
            // 禁止ヘッダー（Host / Cookie / Proxy-*）は NetworkPolicy 側で拒否する（INV-10）
            val headers = NetworkPolicy.checkHeaders(request.headers)
                .getOrElse { throw MuseError.invalidArg("forbidden header") }

            val builder = Request.Builder()
                .url(currentUrl)
                .header("Accept-Encoding", "identity")
            headers.forEach { (name, value) -> builder.header(name, value) }

            val method = request.method.uppercase()
            if (method == "POST") {
                val mediaType = (request.contentType ?: "application/json").toMediaTypeOrNull()
                builder.method(method, (request.body ?: "").toRequestBody(mediaType))
            } else {
                builder.method(method, null)
            }

            val response = try {
                client.newCall(builder.build()).execute()
            } catch (e: UnknownHostException) {
                // 解決結果が危険な IP だった場合もここに落とす（理由は外へ出さない）
                throw MuseError.permissionDenied("host rejected")
            } catch (e: IOException) {
                // INV-8: 例外メッセージ（URL を含み得る）は外へ出さない
                throw MuseError.osRestricted("network unavailable")
            }

            response.use { res ->
                if (res.isRedirect) {
                    hops++
                    if (hops > MAX_REDIRECTS) throw MuseError.permissionDenied("too many redirects")
                    val location = res.header("Location")
                        ?: throw MuseError.permissionDenied("redirect without location")
                    // 各ホップで URL・IP を再検証する（ループ先頭に戻る）
                    currentUrl = res.request.url.resolve(location)?.toString()
                        ?: throw MuseError.permissionDenied("invalid redirect target")
                    // 3xx の本文は捨てて次ホップへ
                } else {
                    val body = res.body ?: throw MuseError.osRestricted("empty response")
                    val bytes = body.bytes()
                    if (bytes.size > MAX_BODY_BYTES) throw MuseError.invalidArg("response too large")
                    return@withContext HttpResponse(
                        status = res.code,
                        headers = res.headers.toMultimap()
                            .filterKeys { key -> key.lowercase() !in OMITTED_HEADERS }
                            .mapValues { (_, values) -> values.joinToString(", ") },
                        body = bytes.toString(Charsets.UTF_8),
                    )
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw MuseError.internalError("redirect loop")
    }

    /**
     * 解決した IP を検証し、そのまま接続に使う Dns。
     *
     * ASSUMPTION: 候補が 1 つでも危険な範囲（private / loopback / link-local / CGNAT / メタデータ）なら
     *             UnknownHostException にして接続させない（NetworkPolicy の仕様どおり）。
     */
    private object VerifyingDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            return when (NetworkPolicy.checkResolvedAddresses(addresses)) {
                is NetworkPolicy.Decision.Allow -> addresses
                is NetworkPolicy.Decision.Deny -> throw UnknownHostException("blocked address")
            }
        }
    }

    private companion object {
        const val MAX_REDIRECTS = 3
        const val MAX_BODY_BYTES = 1024 * 1024
        const val MAX_TIMEOUT_MILLIS = 15_000L

        /** `Set-Cookie` は返さない（クッキージャーを持たない方針と揃える）。 */
        val OMITTED_HEADERS = setOf("set-cookie")
    }
}
