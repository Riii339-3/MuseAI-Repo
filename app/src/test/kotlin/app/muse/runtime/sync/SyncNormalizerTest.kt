// ASSUMPTION: 設計書 §2.5-5 の正規化（LF・BOM 除去・キーソート）を検証する。
//             正規化の冪等性と、ハッシュ対象が正規化後のみであることを固定する。
package app.muse.runtime.sync

import app.muse.runtime.data.remote.SyncEntryDto
import app.muse.runtime.data.remote.SyncEnvelope
import app.muse.runtime.data.remote.SyncNormalizer
import app.muse.runtime.data.remote.SyncTriggerDto
import app.muse.runtime.security.CanonicalBundle
import app.muse.runtime.security.HashService
import app.muse.runtime.core.EntryId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncNormalizerTest {

    @Test
    fun `BOM を除去する`() {
        assertEquals("var a = 1;", SyncNormalizer.normalizeCode("\uFEFFvar a = 1;"))
    }

    @Test
    fun `CRLF を LF にする`() {
        assertEquals("a\nb\n", SyncNormalizer.normalizeCode("a\r\nb\r\n"))
    }

    @Test
    fun `単独の CR も LF にする`() {
        assertEquals("a\nb", SyncNormalizer.normalizeCode("a\rb"))
    }

    @Test
    fun `LF は変更しない`() {
        assertEquals("a\nb", SyncNormalizer.normalizeCode("a\nb"))
    }

    @Test
    fun `正規化は冪等`() {
        val raw = "\uFEFFa\r\nb\rc\n"
        val once = SyncNormalizer.normalizeCode(raw)
        assertEquals(once, SyncNormalizer.normalizeCode(once))
    }

    @Test
    fun `キーは昇順にソートされる`() {
        val sorted = SyncNormalizer.sortKeys(
            kotlinx.serialization.json.Json.parseToJsonElement("""{"b":1,"a":2}"""),
        )
        assertEquals("""{"a":2,"b":1}""", sorted.toString())
    }

    @Test
    fun `配列の順序は保存される`() {
        val sorted = SyncNormalizer.sortKeys(
            kotlinx.serialization.json.Json.parseToJsonElement("""[{"b":1,"a":2},{"a":3}]"""),
        )
        assertEquals("""[{"a":2,"b":1},{"a":3}]""", sorted.toString())
    }

    @Test
    fun `トリガーJSONは決定論的`() {
        val a = SyncNormalizer.normalizeTriggers(listOf(trigger(key = "t1")))
        val b = SyncNormalizer.normalizeTriggers(listOf(trigger(key = "t1")))
        assertEquals(a, b)
        assertTrue(a.startsWith("["))
        assertTrue(a.contains("\"key\":\"t1\""))
    }

    @Test
    fun `manifest はキーソートされ最小キーを持つ`() {
        val manifest = SyncNormalizer.normalizeManifest(entry())
        assertTrue(manifest.startsWith("{\"declaredPermissions\""))
        assertTrue(manifest.contains("\"networkAllowlist\""))
        assertTrue(manifest.contains("\"minAppVersion\""))
    }

    @Test
    fun `改行コードの違いは同じハッシュになる`() {
        assertEquals(
            HashService.bundleSha256Hex(bundle(SyncNormalizer.normalizeCode("a\nb"))),
            HashService.bundleSha256Hex(bundle(SyncNormalizer.normalizeCode("a\r\nb"))),
        )
    }

    @Test
    fun `BOM の違いは同じハッシュになる`() {
        assertEquals(
            HashService.bundleSha256Hex(bundle("a")),
            HashService.bundleSha256Hex(bundle(SyncNormalizer.normalizeCode("\uFEFFa"))),
        )
    }

    @Test
    fun `1文字の違いは別ハッシュになる`() {
        assertNotEquals(
            HashService.bundleSha256Hex(bundle("a")),
            HashService.bundleSha256Hex(bundle("b")),
        )
    }

    @Test
    fun `署名対象は generatedAt と正規化 entries から決まる`() {
        val a = SyncNormalizer.signaturePayload(envelope(generatedAt = 1, code = "a"))
        val b = SyncNormalizer.signaturePayload(envelope(generatedAt = 1, code = "a"))
        val c = SyncNormalizer.signaturePayload(envelope(generatedAt = 2, code = "a"))
        val d = SyncNormalizer.signaturePayload(envelope(generatedAt = 1, code = "b"))
        assertTrue(a.contentEquals(b))
        assertTrue(!a.contentEquals(c))
        assertTrue(!a.contentEquals(d))
        assertTrue(String(a, Charsets.UTF_8).startsWith("1\n"))
    }

    @Test
    fun `署名対象は CRLF の違いを吸収する`() {
        val a = SyncNormalizer.signaturePayload(envelope(generatedAt = 1, code = "a\nb"))
        val b = SyncNormalizer.signaturePayload(envelope(generatedAt = 1, code = "a\r\nb"))
        assertTrue(a.contentEquals(b))
    }

    private fun bundle(code: String): CanonicalBundle = CanonicalBundle(
        entryId = EntryId.parse("ns:path"),
        code = code,
        manifestJson = "{}",
        triggersJson = "[]",
    )

    private fun entry(code: String = "a") = SyncEntryDto(
        entryId = "ns:path",
        name = "n",
        enabled = true,
        code = code,
        triggers = listOf(trigger()),
        declaredPermissions = listOf("log.info"),
        networkAllowlist = listOf("b.example", "a.example"),
        minAppVersion = 0,
    )

    private fun envelope(generatedAt: Long, code: String) = SyncEnvelope(
        schemaVersion = 1,
        generatedAt = generatedAt,
        cursor = null,
        entries = listOf(entry(code)),
        tombstones = emptyList(),
        sig = null,
    )

    private fun trigger(key: String = "t1") = SyncTriggerDto(
        key = key,
        type = "DAILY_AT",
        params = mapOf("time" to "07:30", "days" to listOf(1, 2)),
        requiredTier = null,
        enabled = true,
        priority = 0,
        misfirePolicy = null,
        minIntervalMs = null,
    )
}
