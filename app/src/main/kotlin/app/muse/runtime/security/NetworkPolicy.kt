// ASSUMPTION: 設計書 §3.5「http 共通制限」を純粋関数群として実装する。
//             OkHttp への結線（Dns 固定・Interceptor・リダイレクト追跡）は Tier2 の HttpApi（P3）が行う。
// ASSUMPTION: IP 判定は java.net.InetAddress の型（isLoopbackAddress / isSiteLocalAddress /
//             isLinkLocalAddress / isAnyLocalAddress / isMulticastAddress）に加え、
//             明示的に CGNAT(100.64.0.0/10)、クラウドメタデータ（169.254.169.254, fd00:ec2::254）、
//             IPv6 の unique local(fc00::/7)、IPv4-mapped IPv6 を拒否する。
// ASSUMPTION: allowlist は「完全一致」または「`*.example.com` 形式（サブドメインのみ）」。
//             `*.example.com` は example.com 自身を含まない（設計書の表現を厳格に解釈）。
// ASSUMPTION: ポートは 443 のみ許可する（https 限定の徹底。設計書にポートの記載は無いが保守的）。
package app.muse.runtime.security

import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * http 系 API の通信制限（設計書 §3.5 / INV-10）。
 *
 * 判定はすべて fail-closed（判定不能は拒否）。
 */
object NetworkPolicy {

    /** 禁止ヘッダー（設計書 §3.5-4）。 */
    private val FORBIDDEN_HEADERS: Set<String> = setOf("host", "cookie")

    /** リダイレクト上限（設計書 §3.5-3）。 */
    const val MAX_REDIRECTS = 3

    /** 1 実行あたりの http 呼び出し上限（設計書 §3.5-5）。 */
    const val MAX_CALLS_PER_EXECUTION = 20

    /** 本文サイズ上限（1MB、設計書 §3.5）。 */
    const val MAX_BODY_BYTES = 1024 * 1024

    /** ポスト本文の上限（256KB、設計書 §3.5）。 */
    const val MAX_POST_BODY_BYTES = 256 * 1024

    /** タイムアウト上限（15000ms、設計書 §3.5）。 */
    const val MAX_TIMEOUT_MS = 15_000L

    /** 許可するスキーム。 */
    const val ALLOWED_SCHEME = "https"

    /** 許可するポート。 */
    const val ALLOWED_PORT = 443

    /**
     * URL の形式と allowlist を検証する（接続前の段階）。
     *
     * @param allowlist 承認済み `networkAllowlist`（部分一致・ワイルドカードは下記の規則のみ）
     */
    fun checkUrl(url: String, allowlist: Collection<String>): Decision {
        val uri = try {
            URI(url)
        } catch (e: Exception) {
            return Decision.Deny("E_INVALID_ARG", "invalid url")
        }
        if (!uri.scheme.equals(ALLOWED_SCHEME, ignoreCase = true)) {
            return Decision.Deny("E_INVALID_ARG", "only https is allowed")
        }
        if (uri.userInfo != null) {
            return Decision.Deny("E_INVALID_ARG", "userinfo is not allowed")
        }
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return Decision.Deny("E_INVALID_ARG", "missing host")
        if (host.isEmpty()) return Decision.Deny("E_INVALID_ARG", "missing host")
        val port = if (uri.port == -1) ALLOWED_PORT else uri.port
        if (port != ALLOWED_PORT) return Decision.Deny("E_INVALID_ARG", "only port 443 is allowed")
        if (!hostAllowed(host, allowlist)) {
            return Decision.Deny("E_PERMISSION_DENIED", "host is not in the approved allowlist")
        }
        return Decision.Allow(host = host, port = port)
    }

    /** allowlist の照合。完全一致、または `*.suffix` のサブドメイン一致のみ。 */
    fun hostAllowed(host: String, allowlist: Collection<String>): Boolean {
        val normalizedHost = host.lowercase().trimEnd('.')
        if (normalizedHost.isEmpty() || normalizedHost.contains('/')) return false
        return allowlist.asSequence()
            .map { it.trim().lowercase().trimEnd('.') }
            .filter { it.isNotEmpty() }
            .any { pattern ->
                when {
                    pattern.startsWith("*.") -> {
                        val suffix = pattern.removePrefix("*.")
                        suffix.isNotEmpty() &&
                            normalizedHost.length > suffix.length + 1 &&
                            normalizedHost.endsWith(".$suffix")
                    }
                    // ワイルドカードは `*.` 接頭辞の形だけを許可する（`*` 単体や部分一致を許さない）
                    pattern.contains('*') -> false
                    else -> pattern == normalizedHost
                }
            }
    }

    /**
     * 名前解決後の IP を検証する（設計書 §3.5-2）。
     *
     * @return すべての候補 IP が安全なら Allow。1 つでも危険なら Deny（DNS リバインディング対策）。
     */
    fun checkResolvedAddresses(addresses: Collection<InetAddress>): Decision {
        if (addresses.isEmpty()) return Decision.Deny("E_UNAVAILABLE", "dns resolution returned no address")
        for (address in addresses) {
            if (isForbiddenAddress(address)) {
                return Decision.Deny("E_PERMISSION_DENIED", "resolved ip is in a forbidden range")
            }
        }
        return Decision.Allow(host = null, port = ALLOWED_PORT)
    }

    /** private / loopback / link-local / CGNAT / メタデータ等を拒否する。 */
    fun isForbiddenAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        // IPv4-mapped IPv6（::ffff:192.168.0.1 等）は IPv4 として再判定する
        if (address is Inet6Address) {
            val bytes = address.address
            val isMapped = bytes.size == 16 && bytes.take(10).all { it == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            if (isMapped) {
                val v4 = InetAddress.getByAddress(bytes.copyOfRange(12, 16)) as InetAddress
                return isForbiddenAddress(v4)
            }
            // IPv6 unique local fc00::/7
            if ((bytes[0].toInt() and 0xFE) == 0xFC) return true
            // IPv6 loopback / link local は上で検出済み
        }
        val raw = address.address
        if (raw.size == 4) {
            val b0 = raw[0].toInt() and 0xFF
            val b1 = raw[1].toInt() and 0xFF
            val b2 = raw[2].toInt() and 0xFF
            // CGNAT 100.64.0.0/10
            if (b0 == 100 && b1 in 64..127) return true
            // 0.0.0.0/8, 192.0.0.0/24, 198.18.0.0/15（ベンチマーク）, 192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24
            if (b0 == 0) return true
            if (b0 == 192 && b1 == 0 && b2 == 0) return true
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true
            if (b0 == 192 && b1 == 0 && b2 == 2) return true
            if (b0 == 198 && b1 == 51 && b2 == 100) return true
            if (b0 == 203 && b1 == 0 && b2 == 113) return true
            // 169.254.169.254 / 169.254.170.2（クラウドメタデータ）は link-local 判定に含まれるが明示する
            if (b0 == 169 && b1 == 254) return true
        }
        return false
    }

    /**
     * ヘッダーを検証する（設計書 §3.5-4）。
     *
     * @return 正規化済みヘッダー、または Deny
     */
    fun checkHeaders(headers: Map<String, String>): Result<Map<String, String>> {
        if (headers.size > MAX_HEADER_COUNT) {
            return Result.failure(IllegalArgumentException("too many headers"))
        }
        val normalized = LinkedHashMap<String, String>(headers.size)
        for ((rawName, value) in headers) {
            val name = rawName.trim()
            val lower = name.lowercase()
            if (name.isEmpty()) return Result.failure(IllegalArgumentException("empty header name"))
            if (!HEADER_NAME_PATTERN.matches(name)) return Result.failure(IllegalArgumentException("invalid header name"))
            if (lower in FORBIDDEN_HEADERS || lower.startsWith("proxy-")) {
                return Result.failure(IllegalArgumentException("forbidden header"))
            }
            if (value.length > MAX_HEADER_VALUE_CHARS) return Result.failure(IllegalArgumentException("header value too long"))
            if (value.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                return Result.failure(IllegalArgumentException("invalid header value"))
            }
            normalized[name] = value
        }
        return Result.success(normalized)
    }

    /** 転送先 URL の再検証（各ホップで呼ぶ）。 */
    fun checkRedirect(target: String, allowlist: Collection<String>): Decision = checkUrl(target, allowlist)

    /** タイムアウト値の正規化。 */
    fun clampTimeout(timeoutMs: Long?): Long = when {
        timeoutMs == null -> MAX_TIMEOUT_MS
        timeoutMs <= 0 -> 1L
        timeoutMs > MAX_TIMEOUT_MS -> MAX_TIMEOUT_MS
        else -> timeoutMs
    }

    private const val MAX_HEADER_COUNT = 32
    private const val MAX_HEADER_VALUE_CHARS = 8 * 1024
    private val HEADER_NAME_PATTERN = Regex("^[A-Za-z0-9!#$%&'*+.^_`|~-]+$")

    /** 判定結果。 */
    sealed interface Decision {
        /** 許可。 */
        data class Allow(val host: String?, val port: Int) : Decision

        /** 拒否（MuseError のコードと、秘匿値を含まない理由）。 */
        data class Deny(val errorCode: String, val reason: String) : Decision
    }
}
