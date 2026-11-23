// ASSUMPTION: 設計書 §2.5 の応答 JSON の受理・破棄条件を検証する。
//             未知 schemaVersion・型違反は SyncParseException（fail-closed）。
package app.muse.runtime.sync

import app.muse.runtime.data.remote.SyncDtos
import app.muse.runtime.data.remote.SyncParseException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncDtosTest {

    @Test
    fun `最小の応答を受理する`() {
        val envelope = SyncDtos.decode(
            """{"schemaVersion":1,"generatedAt":1700000000000,"entries":[]}""",
        )
        assertEquals(1, envelope.schemaVersion)
        assertEquals(1700000000000L, envelope.generatedAt)
        assertNull(envelope.cursor)
        assertTrue(envelope.entries.isEmpty())
        assertTrue(envelope.tombstones.isEmpty())
        assertFalse(envelope.hasSignature)
    }

    @Test
    fun `entry と tombstone と sig を読む`() {
        val envelope = SyncDtos.decode(
            """
            {"schemaVersion":1,"generatedAt":1,"cursor":"c1",
             "entries":[{"entryId":"ns:path","name":"名前","enabled":false,
                        "code":"Muse.log.info('x');",
                        "triggers":[{"key":"t1","type":"DAILY_AT","params":{"time":"07:30","days":[1,2]},
                                     "requiredTier":0,"enabled":true,"priority":5,"minIntervalMs":60000}],
                        "declaredPermissions":["log.info"],"networkAllowlist":["a.example"],"minAppVersion":3}],
             "tombstones":["old:entry"],"sig":"deadbeef"}
            """,
        )
        assertEquals(1, envelope.entries.size)
        val entry = envelope.entries.first()
        assertEquals("ns:path", entry.entryId)
        assertEquals("名前", entry.name)
        assertFalse(entry.enabled)
        assertEquals(listOf("log.info"), entry.declaredPermissions)
        assertEquals(listOf("a.example"), entry.networkAllowlist)
        assertEquals(3, entry.minAppVersion)
        val trigger = entry.triggers.single()
        assertEquals("DAILY_AT", trigger.type)
        assertEquals("07:30", trigger.params["time"])
        assertEquals(5, trigger.priority)
        assertEquals(listOf("old:entry"), envelope.tombstones)
        assertEquals("deadbeef", envelope.sig)
        assertTrue(envelope.hasSignature)
        assertEquals("c1", envelope.cursor)
    }

    @Test
    fun `未知の schemaVersion は破棄`() {
        assertParseFailure("""{"schemaVersion":2,"generatedAt":1,"entries":[]}""")
    }

    @Test
    fun `schemaVersion 欠落は破棄`() {
        assertParseFailure("""{"generatedAt":1,"entries":[]}""")
    }

    @Test
    fun `entries が配列でないと破棄`() {
        assertParseFailure("""{"schemaVersion":1,"generatedAt":1,"entries":{}}""")
    }

    @Test
    fun `entryId 欠落は破棄`() {
        assertParseFailure(
            """{"schemaVersion":1,"generatedAt":1,"entries":[{"code":"x=1;","triggers":[]}]}""",
        )
    }

    @Test
    fun `code 欠落は破棄`() {
        assertParseFailure(
            """{"schemaVersion":1,"generatedAt":1,"entries":[{"entryId":"a:b","triggers":[]}]}""",
        )
    }

    @Test
    fun `tombstones に文字列以外が混ざると破棄`() {
        assertParseFailure("""{"schemaVersion":1,"generatedAt":1,"entries":[],"tombstones":[1]}""")
    }

    @Test
    fun `シグネチャは文字列のみ受理`() {
        assertParseFailure("""{"schemaVersion":1,"generatedAt":1,"entries":[],"sig":1}""")
    }

    @Test
    fun `JSON でなければ破棄`() {
        assertParseFailure("not json")
    }

    @Test
    fun `未知のキーは無視する`() {
        val envelope = SyncDtos.decode(
            """{"schemaVersion":1,"generatedAt":1,"entries":[],"unknownField":{"a":1}}""",
        )
        assertNotNull(envelope)
        assertEquals(0, envelope.entries.size)
    }

    private fun assertParseFailure(raw: String) {
        try {
            SyncDtos.decode(raw)
            fail("expected SyncParseException")
        } catch (e: SyncParseException) {
            assertTrue("message must not leak content", e.message!!.length < 200)
        }
    }
}
