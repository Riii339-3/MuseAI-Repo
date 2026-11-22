// ASSUMPTION: 設計書 §4.7 の NetworkPolicyTest。private IP・DNS リバインディング・
//             allowlist 外へのリダイレクトを検証する（INV-10）。
package app.muse.runtime

import app.muse.runtime.security.NetworkPolicy
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPolicyTest {

    private val allowlist = setOf("api.example.com", "*.example.org")

    private fun check(url: String, allow: Collection<String> = allowlist) = NetworkPolicy.checkUrl(url, allow)

    /** 型を検証しつつキャストする（JUnit には kotlin.test.assertIs が無いため）。 */
    private inline fun <reified T> assertIs(value: Any?, message: String? = null): T {
        assertTrue(message ?: "unexpected type: ${value?.javaClass}", value is T)
        return value as T
    }

    @Test
    fun httpsOnAllowlistedHostIsAllowed() {
        val decision = assertIs<NetworkPolicy.Decision.Allow>(check("https://api.example.com/v1/items?q=1"))
        assertEquals("api.example.com", decision.host)
        assertEquals(443, decision.port)
    }

    @Test
    fun httpIsRejected() {
        val decision = assertIs<NetworkPolicy.Decision.Deny>(check("http://api.example.com/v1"))
        assertEquals("E_INVALID_ARG", decision.errorCode)
    }

    @Test
    fun nonDefaultPortIsRejected() {
        val decision = assertIs<NetworkPolicy.Decision.Deny>(check("https://api.example.com:8443/v1"))
        assertEquals("E_INVALID_ARG", decision.errorCode)
    }

    @Test
    fun userInfoIsRejected() {
        val decision = assertIs<NetworkPolicy.Decision.Deny>(check("https://user:pass@api.example.com/v1"))
        assertEquals("E_INVALID_ARG", decision.errorCode)
    }

    @Test
    fun hostOutsideAllowlistIsRejected() {
        val decision = assertIs<NetworkPolicy.Decision.Deny>(check("https://evil.test/v1"))
        assertEquals("E_PERMISSION_DENIED", decision.errorCode)
    }

    @Test
    fun wildcardMatchesSubdomainOnly() {
        assertTrue(NetworkPolicy.hostAllowed("a.example.org", allowlist))
        assertTrue(NetworkPolicy.hostAllowed("a.b.example.org", allowlist))
        // apex はワイルドカードに含めない（* は 1 つ以上のラベルを要求）
        assertFalse(NetworkPolicy.hostAllowed("example.org", allowlist))
        // 接尾辞の部分一致では許可されない
        assertFalse(NetworkPolicy.hostAllowed("evilexample.org", allowlist))
        assertFalse(NetworkPolicy.hostAllowed("example.org.evil.test", allowlist))
    }

    @Test
    fun ipLiteralsUsedAsHostResolveToForbiddenAddresses() {
        // 設計書 §3.5-2: 接続直前に解決済み IP を検証する。ホスト名が IP リテラルの場合も同じ経路で拒否される。
        listOf(
            "127.0.0.1" to "https://127.0.0.1/",
            "10.0.0.1" to "https://10.0.0.1/",
            "192.168.1.1" to "https://192.168.1.1/",
            "169.254.169.254" to "https://169.254.169.254/latest/meta-data/",
        ).forEach { (host, url) ->
            // allowlist に IP を入れてしまっても、解決後 IP の検証で止まる（多層防御）
            val decision = assertIs<NetworkPolicy.Decision.Allow>(
                NetworkPolicy.checkUrl(url, setOf(host)),
                "url should parse: $url",
            )
            val address = InetAddress.getByName(decision.host!!)
            assertTrue("expected forbidden address for $host", NetworkPolicy.isForbiddenAddress(address))
            assertIs<NetworkPolicy.Decision.Deny>(NetworkPolicy.checkResolvedAddresses(listOf(address)))
        }
    }

    @Test
    fun privateAddressIsForbidden() {
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("10.1.2.3")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("172.16.0.1")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("192.168.0.1")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("127.0.0.1")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("169.254.169.254")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("100.64.0.1")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("198.18.0.1")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("0.0.0.0")))
    }

    @Test
    fun publicAddressIsAllowed() {
        assertFalse(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("93.184.216.34")))
        assertFalse(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test
    fun ipv6MappedPrivateIsForbidden() {
        // ::ffff:192.168.0.1 は IPv4-mapped として再判定される
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("::ffff:192.168.0.1")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("fd00::1")))
        assertTrue(NetworkPolicy.isForbiddenAddress(InetAddress.getByName("::1")))
    }

    @Test
    fun dnsRebindingWithMixedAddressesIsRejected() {
        // 1 つでも危険な IP が返れば拒否（名前解決結果の全件検査）
        val mixed = listOf(
            InetAddress.getByName("93.184.216.34"),
            InetAddress.getByName("127.0.0.1"),
        )
        val decision = assertIs<NetworkPolicy.Decision.Deny>(NetworkPolicy.checkResolvedAddresses(mixed))
        assertEquals("E_PERMISSION_DENIED", decision.errorCode)
    }

    @Test
    fun publicOnlyAddressesAreAllowed() {
        assertIs<NetworkPolicy.Decision.Allow>(
            NetworkPolicy.checkResolvedAddresses(listOf(InetAddress.getByName("93.184.216.34"))),
        )
    }

    @Test
    fun emptyResolutionIsRejected() {
        val decision = assertIs<NetworkPolicy.Decision.Deny>(NetworkPolicy.checkResolvedAddresses(emptyList()))
        assertEquals("E_UNAVAILABLE", decision.errorCode)
    }

    @Test
    fun redirectOutsideAllowlistIsRejected() {
        // 設計書 §3.5-3: 各ホップで 1・2 を再検証
        assertIs<NetworkPolicy.Decision.Allow>(NetworkPolicy.checkUrl("https://api.example.com/short", allowlist))
        val hop = assertIs<NetworkPolicy.Decision.Deny>(NetworkPolicy.checkRedirect("https://evil.test/landing", allowlist))
        assertEquals("E_PERMISSION_DENIED", hop.errorCode)
        // allowlist 内なら通る
        assertIs<NetworkPolicy.Decision.Allow>(NetworkPolicy.checkRedirect("https://a.example.org/ok", allowlist))
    }

    @Test
    fun redirectLimitIsThree() {
        assertEquals(3, NetworkPolicy.MAX_REDIRECTS)
        assertEquals(20, NetworkPolicy.MAX_CALLS_PER_EXECUTION)
    }

    @Test
    fun forbiddenHeadersAreRejected() {
        assertTrue(NetworkPolicy.checkHeaders(mapOf("Host" to "evil.test")).isFailure)
        assertTrue(NetworkPolicy.checkHeaders(mapOf("Cookie" to "a=b")).isFailure)
        assertTrue(NetworkPolicy.checkHeaders(mapOf("Proxy-Authorization" to "x")).isFailure)
        assertTrue(NetworkPolicy.checkHeaders(mapOf("X-Ok" to "line\r\nInjected: 1")).isFailure)
        val ok = NetworkPolicy.checkHeaders(mapOf("Accept" to "application/json"))
        assertTrue(ok.isSuccess)
        assertEquals("application/json", ok.getOrNull()?.get("Accept"))
    }

    @Test
    fun timeoutIsClamped() {
        assertEquals(NetworkPolicy.MAX_TIMEOUT_MS, NetworkPolicy.clampTimeout(null))
        assertEquals(NetworkPolicy.MAX_TIMEOUT_MS, NetworkPolicy.clampTimeout(60_000L))
        assertEquals(1L, NetworkPolicy.clampTimeout(0L))
        assertEquals(1_000L, NetworkPolicy.clampTimeout(1_000L))
    }
}
