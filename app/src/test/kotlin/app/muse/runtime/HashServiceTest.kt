// ASSUMPTION: 設計書 §4.7 HashServiceTest。1文字置換・空白追加・CRLF変更・フィールド境界のずらしが
//             すべて別ハッシュになることを検証する。
// ASSUMPTION: 既知のゴールデン値はこのテスト内で計算した期待値ではなく、バイト列の手動組み立てと
//             突き合わせる（設計が変わったときの差分検出のため）。
package app.muse.runtime

import app.muse.runtime.core.EntryId
import app.muse.runtime.security.ApprovalMacPayload
import app.muse.runtime.security.CanonicalBundle
import app.muse.runtime.security.HashService
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class HashServiceTest {

    private val entryId = EntryId.parse("demo:hello")
    private val code = "Muse.log.info(\"hi\");\n"
    private val manifest = "{\"declaredPermissions\":[],\"minAppVersion\":1}"
    private val triggers = "[{\"key\":\"t1\",\"type\":\"MANUAL\"}]"

    private fun bundle(
        entry: String = entryId.value,
        codeText: String = code,
        manifestJson: String = manifest,
        triggersJson: String = triggers,
    ) = CanonicalBundle(EntryId.parse(entry), codeText, manifestJson, triggersJson)

    private fun hex(b: CanonicalBundle) = HashService.bundleSha256Hex(b)

    @Test
    fun `同一バンドルは同一ハッシュ`() {
        assertEquals(hex(bundle()), hex(bundle()))
        assertEquals(64, hex(bundle()).length)
        assertTrue(HashService.isValidHex(hex(bundle())))
    }

    @Test
    fun `コードの1文字置換は別ハッシュ`() {
        assertNotEquals(hex(bundle()), hex(bundle(codeText = "Muse.log.info(\"hj\");\n")))
    }

    @Test
    fun `空白1つの追加は別ハッシュ`() {
        assertNotEquals(hex(bundle()), hex(bundle(codeText = code + " ")))
        assertNotEquals(hex(bundle()), hex(bundle(codeText = " Muse.log.info(\"hi\");\n")))
    }

    @Test
    fun `CRLFへの変更は別ハッシュ`() {
        assertNotEquals(hex(bundle()), hex(bundle(codeText = code.replace("\n", "\r\n"))))
    }

    @Test
    fun `フィールド境界のずらしは別ハッシュ`() {
        // field(code) の末尾 1 文字を field(manifest) の先頭へ移す（長さ接頭辞が無ければ衝突しうる）
        val a = bundle(codeText = "Muse.log.info(\"hi\");", manifestJson = "X" + manifest)
        val b = bundle(codeText = "Muse.log.info(\"hi\");X", manifestJson = manifest)
        assertNotEquals(hex(a), hex(b))
        // entryId の最後の 1 文字を code の先頭へ移す
        val c = bundle(entry = "demo:hell", codeText = "o" + code)
        val d = bundle(entry = "demo:hello", codeText = code)
        assertNotEquals(hex(c), hex(d))
    }

    @Test
    fun `バイト列レイアウトは設計書4_2のとおり`() {
        val bytes = bundle().toBytes()
        val expected = ByteArrayOutputStream().apply {
            write("MUSE-BUNDLE-v1".toByteArray(Charsets.US_ASCII))
            write(0x0A)
            listOf(entryId.value, code, manifest, triggers).forEach { field ->
                val f = field.toByteArray(Charsets.UTF_8)
                val len = f.size.toLong()
                for (shift in 56 downTo 0 step 8) write(((len ushr shift) and 0xFF).toInt())
                write(f)
            }
        }.toByteArray()
        assertArrayEquals(expected, bytes)
    }

    @Test
    fun `トリガーだけの差し替えも別ハッシュ`() {
        assertNotEquals(hex(bundle()), hex(bundle(triggersJson = "[{\"key\":\"t1\",\"type\":\"ON_BOOT\"}]")))
    }

    @Test
    fun `定数時間比較は不正なhexを拒否する`() {
        val h = hex(bundle())
        assertTrue(HashService.constantTimeEqualsHex(h, h))
        assertFalse(HashService.constantTimeEqualsHex(h, h.uppercase()))
        assertFalse(HashService.constantTimeEqualsHex(h, h.dropLast(1)))
        assertFalse(HashService.constantTimeEqualsHex(null, h))
        assertFalse(HashService.constantTimeEqualsHex(h, null))
        assertFalse(HashService.constantTimeEqualsHex("zz".repeat(32), "zz".repeat(32)))
    }

    @Test
    fun `hex変換は往復可能`() {
        val bytes = HashService.sha256("abc".toByteArray())
        assertEquals(HashService.toLowerHex(bytes), HashService.sha256Hex("abc".toByteArray()))
        assertArrayEquals(bytes, HashService.fromHex(HashService.toLowerHex(bytes)))
        assertThrows(IllegalArgumentException::class.java) { HashService.fromHex("xyz") }
    }

    @Test
    fun `承認MACの入力は並び順に依存しない`() {
        val a = ApprovalMacPayload.build(
            entryId = entryId,
            revisionId = 7,
            approvedBundleSha256Hex = hex(bundle()),
            approvedTier = 2,
            approvedPermissions = listOf("http.get", "a11y.click"),
            approvedAt = 1_700_000_000_000,
            approvalExpiresAt = null,
        )
        val b = ApprovalMacPayload.build(
            entryId = entryId,
            revisionId = 7,
            approvedBundleSha256Hex = hex(bundle()),
            approvedTier = 2,
            approvedPermissions = listOf("a11y.click", "http.get"),
            approvedAt = 1_700_000_000_000,
            approvalExpiresAt = null,
        )
        assertArrayEquals(a, b)
        // 期限の有無は別 MAC
        val c = ApprovalMacPayload.build(
            entryId = entryId,
            revisionId = 7,
            approvedBundleSha256Hex = hex(bundle()),
            approvedTier = 2,
            approvedPermissions = listOf("a11y.click", "http.get"),
            approvedAt = 1_700_000_000_000,
            approvalExpiresAt = 1_700_000_100_000,
        )
        assertFalse(a.contentEquals(c))
        // revision_id の差は別 MAC
        val otherRevision = ApprovalMacPayload.build(
            entryId = entryId,
            revisionId = 8,
            approvedBundleSha256Hex = hex(bundle()),
            approvedTier = 2,
            approvedPermissions = listOf("a11y.click", "http.get"),
            approvedAt = 1_700_000_000_000,
            approvalExpiresAt = null,
        )
        assertFalse(a.contentEquals(otherRevision))
        assertThrows(IllegalArgumentException::class.java) {
            ApprovalMacPayload.build(entryId, 7, "NOTHEX", 2, emptyList(), 1, null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ApprovalMacPayload.build(entryId, 7, hex(bundle()), 3, emptyList(), 1, null)
        }
    }
}
