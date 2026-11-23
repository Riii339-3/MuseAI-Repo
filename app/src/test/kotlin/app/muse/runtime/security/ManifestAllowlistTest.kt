// ASSUMPTION: 設計書 §3.5 の `networkAllowlist` の読み出し規則を固定する。
//             http.* の安全性は「allowlist が空なら全拒否」に依存するため、
//             壊れた入力が空集合に落ちることを明示的にテストする（fail-closed）。
// INV-10: 正規化（小文字・trim）と昇順を固定し、表記ゆれで許可が漏れないようにする。
package app.muse.runtime.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestAllowlistTest {

    @Test
    fun `通常の allowlist を読む`() {
        val parsed = ManifestAllowlist.parse("""{"networkAllowlist":["api.example.com","*.foo.dev"]}""")
        assertEquals(listOf("*.foo.dev", "api.example.com"), parsed.toList())
    }

    @Test
    fun `大文字と空白を正規化する`() {
        val parsed = ManifestAllowlist.parse("""{"networkAllowlist":[" API.Example.COM "]}""")
        assertEquals(setOf("api.example.com"), parsed)
    }

    @Test
    fun `重複を除去する`() {
        val parsed = ManifestAllowlist.parse("""{"networkAllowlist":["a.com","a.com","b.com"]}""")
        assertEquals(2, parsed.size)
    }

    @Test
    fun `networkAllowlist が無ければ空`() {
        assertTrue(ManifestAllowlist.parse("""{"name":"x"}""").isEmpty())
    }

    @Test
    fun `壊れた JSON は空`() {
        // 閉じ括弧が無い（三重引用符を壊さないよう通常文字列で書く）
        assertTrue(ManifestAllowlist.parse("{\"networkAllowlist\":[\"a.com\"").isEmpty())
        assertTrue(ManifestAllowlist.parse("not json at all").isEmpty())
    }

    @Test
    fun `null と空文字は空`() {
        assertTrue(ManifestAllowlist.parse(null).isEmpty())
        assertTrue(ManifestAllowlist.parse("").isEmpty())
    }

    @Test
    fun `文字列以外の要素は無視する`() {
        val parsed = ManifestAllowlist.parse("""{"networkAllowlist":["a.com",1,true,null,"b.com"]}""")
        assertEquals(setOf("a.com", "b.com"), parsed)
    }

    @Test
    fun `過大な manifest は空（暴走防止）`() {
        val huge = "{\"networkAllowlist\":[\"a.com\"],\"pad\":\"" +
            "x".repeat(ManifestAllowlist.MAX_MANIFEST_CHARS) + "\"}"
        assertTrue(ManifestAllowlist.parse(huge).isEmpty())
    }

    @Test
    fun `空文字列の要素は捨てる`() {
        val parsed = ManifestAllowlist.parse("""{"networkAllowlist":["  ","a.com"]}""")
        assertEquals(setOf("a.com"), parsed)
    }
}
