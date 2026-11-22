// ASSUMPTION: 設計書 §3.5 の http.get / http.post を実装する。
// INV-10: https 限定・allowlist・接続直前の IP 検証・リダイレクト再検証。すべて NetworkPolicy を通す。
// ASSUMPTION: 通信は [HttpTransport] に委譲し、P4（SheetApiClient と同じ基盤）/ P5 が OkHttp で実装する。
//             この層の責務は「ポリシー強制・サイズ制限・回数制限・ヘッダー検証」であり、
//             IP 固定（カスタム Dns）とリダイレクト追跡（最大3回・各ホップ再検証）は Transport が担う。
//             Transport は暗黙のリダイレクト追従を無効にし、[HttpRequest.allowlist] の外へ出ない契約とする。
// ASSUMPTION: 戻り値の body は 1MB 以下の UTF-8 テキストのみ。バイナリは E_UNAVAILABLE。
// ASSUMPTION: ログには URL（クエリを除く）とサイズだけを記録し本文は保存しない（§3.5-5 / INV-8）。
// ASSUMPTION: 承認済み `networkAllowlist` は Application/AppContainer が実行時スナップショットから注入する。
//             （リビジョンごとに許可先が異なるため、ApiDescriptor の生成時ではなく
//              [allowlistProvider] で都度取得する。INV-1: DB ではなく承認済みスナップショットを読む）
package app.muse.runtime.bridge.tier2

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.MuseException
import app.muse.runtime.core.Tier
import app.muse.runtime.engine.ExecutionContext
import app.muse.runtime.security.NetworkPolicy

/** 検証済みの HTTP リクエスト。 */
data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String?,
    val contentType: String?,
    val timeoutMs: Long,
    /** 承認済み allowlist（Transport はこの外へ出てはならない）。 */
    val allowlist: Set<String>,
)

/** HTTP 応答。 */
data class HttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
)

/**
 * HTTP 実行の境界（P4 が実装。OkHttp + カスタム Dns + リダイレクト再検証）。
 */
interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpResponse
}

/**
 * 実行ごとの承認済み networkAllowlist。
 */
fun interface NetworkAllowlistProvider {
    fun allowlistFor(ctx: ExecutionContext): Set<String>
}

/**
 * http.get / http.post（設計書 §3.5、Tier 2）。
 */
object HttpApi {

    private val FORBIDDEN_REQUEST_HEADERS = setOf("host", "cookie")

    fun descriptors(
        transport: HttpTransport,
        allowlists: NetworkAllowlistProvider,
    ): List<ApiDescriptor> = listOf(
        ApiDescriptor(
            apiId = "http.get",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(
                listOf(
                    ArgSpec("url", ArgType.STRING, maxChars = 2048),
                    ArgSpec("options", ArgType.OBJECT, required = false),
                ),
            ),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { ctx, args ->
                ctx.countHttpCall()
                val reader = JsArgs.Reader(args)
                val url = reader.string(0, "url", maxChars = 2048) ?: ""
                val options = reader.objectMap(1, "options", required = false).orEmpty()
                val headers = parseHeaders(options["headers"])
                val timeout = NetworkPolicy.clampTimeout(JsArgs.toLongOrNull(options["timeoutMs"]))
                val allowlist = allowlists.allowlistFor(ctx)
                checkUrl(url, allowlist)
                val response = transport.execute(
                    HttpRequest("GET", url, headers, null, null, timeout, allowlist),
                )
                validateResponse(response)
            },
        ),
        ApiDescriptor(
            apiId = "http.post",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(
                listOf(
                    ArgSpec("url", ArgType.STRING, maxChars = 2048),
                    ArgSpec("options", ArgType.OBJECT, required = false),
                ),
            ),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { ctx, args ->
                ctx.countHttpCall()
                val reader = JsArgs.Reader(args)
                val url = reader.string(0, "url", maxChars = 2048) ?: ""
                val options = reader.objectMap(1, "options", required = false).orEmpty()
                val headers = parseHeaders(options["headers"])
                val body = when (val raw = options["body"]) {
                    null -> ""
                    is String -> raw
                    else -> throw MuseError.invalidArg("body must be a string")
                }
                if (body.toByteArray(Charsets.UTF_8).size > NetworkPolicy.MAX_POST_BODY_BYTES) {
                    throw MuseError.invalidArg("body exceeds 256KB")
                }
                val contentType = when (val raw = options["contentType"]) {
                    null -> "text/plain; charset=utf-8"
                    is String -> {
                        if (raw.length > 128 || raw.any { it == '\r' || it == '\n' }) {
                            throw MuseError.invalidArg("invalid contentType")
                        }
                        raw
                    }
                    else -> throw MuseError.invalidArg("contentType must be a string")
                }
                val timeout = NetworkPolicy.clampTimeout(JsArgs.toLongOrNull(options["timeoutMs"]))
                val allowlist = allowlists.allowlistFor(ctx)
                checkUrl(url, allowlist)
                val response = transport.execute(
                    HttpRequest("POST", url, headers, body, contentType, timeout, allowlist),
                )
                validateResponse(response)
            },
        ),
    )

    private fun checkUrl(url: String, allowlist: Set<String>) {
        when (val decision = NetworkPolicy.checkUrl(url, allowlist)) {
            is NetworkPolicy.Decision.Deny -> throw networkError(decision)
            is NetworkPolicy.Decision.Allow -> Unit
        }
    }

    private fun parseHeaders(raw: Any?): Map<String, String> {
        if (raw == null) return emptyMap()
        if (raw !is Map<*, *>) throw MuseError.invalidArg("headers must be an object")
        val map = LinkedHashMap<String, String>(raw.size)
        raw.forEach { (k, v) ->
            val key = k as? String ?: throw MuseError.invalidArg("header names must be strings")
            val value = v as? String ?: throw MuseError.invalidArg("header values must be strings")
            val lower = key.lowercase()
            if (lower in FORBIDDEN_REQUEST_HEADERS || lower.startsWith("proxy-")) {
                throw MuseError.invalidArg("forbidden header")
            }
            map[key] = value
        }
        return NetworkPolicy.checkHeaders(map).getOrElse { throw MuseError.invalidArg("invalid headers") }
    }

    private fun validateResponse(response: HttpResponse): Map<String, Any?> {
        if (response.status !in 100..599) throw MuseError.unavailable("invalid http status")
        val bodyBytes = response.body.toByteArray(Charsets.UTF_8)
        if (bodyBytes.size > NetworkPolicy.MAX_BODY_BYTES) {
            throw MuseError.unavailable("response body exceeds 1MB")
        }
        return mapOf(
            "status" to response.status,
            "headers" to response.headers,
            "body" to response.body,
        )
    }

    private fun networkError(decision: NetworkPolicy.Decision.Deny): MuseException = when (decision.errorCode) {
        MuseError.E_PERMISSION_DENIED -> MuseError.permissionDenied(decision.reason)
        MuseError.E_INVALID_ARG -> MuseError.invalidArg(decision.reason)
        else -> MuseError.unavailable(decision.reason)
    }
}
