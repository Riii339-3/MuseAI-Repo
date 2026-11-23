// ASSUMPTION: 設計書 §2.5 の取り込み規則 1〜5 をインメモリ実装で検証する。
//             解析は FixtureSandbox（acorn を実行しない）で AST を固定し、判定ロジックのみを見る。
// ASSUMPTION: Tier 表は TestTierTable（設計書 §3 のコピー）を注入する（INV-2 は本番 Registry が担保）。
package app.muse.runtime.sync

import app.muse.runtime.FixtureSandbox
import app.muse.runtime.analysis.TestTierTable
import app.muse.runtime.bridge.TestApiCatalog
import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.data.remote.DefaultScriptIngestor
import app.muse.runtime.data.remote.SyncDtos
import app.muse.runtime.security.KeystoreMac
import app.muse.runtime.security.SecurityEventLogger
import app.muse.runtime.security.analysis.StaticAnalyzer
import app.muse.runtime.Estree
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptIngestorTest {

    private val store = FakeIngestStore()
    private val events = RecordingSecurityEvents()
    private val mac = FakeMac()

    private fun ingestor(appVersionCode: Int = 1): DefaultScriptIngestor = DefaultScriptIngestor(
        store = store,
        analyzer = StaticAnalyzer(
            sandbox = FixtureSandbox(
                Estree.program(
                    Estree.exprStatement(
                        Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "log"), "info"), Estree.literal("x")),
                    ),
                ),
            ),
            tierOf = { TestTierTable.tierOf(it) },
        ),
        registry = TestApiCatalog.registry(),
        mac = mac,
        securityEvents = events,
        appVersionCode = appVersionCode,
        clock = { 1_000L },
    )

    @Test
    fun `新規 entry はリビジョン1でTier0ならACTIVE`() {
        val result = runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('x');")), fullSync = true) }
        assertEquals(1, result.added)
        assertEquals(1, result.autoApproved)
        val revision = store.revisions.values.single()
        assertEquals(1, revision.revisionNo)
        assertEquals(ScriptStatus.ACTIVE, revision.status)
        assertEquals(ScriptEntryEntity.REMOTE_PRESENT, store.entries.getValue(ENTRY).remoteState)
        assertEquals(revision.revisionId, store.entries.getValue(ENTRY).activeRevisionId)
        assertEquals(1, store.approvalRecords.size)
        assertEquals("AUTO_TIER0", revision.approvalKind)
        assertNotNull(revision.approvedMac)
        assertEquals("Muse.log.info('x');", revision.code)
    }

    @Test
    fun `同じ内容の再同期は no-op`() {
        val envelope = dtoEnvelope(entry(code = "Muse.log.info('x');"))
        runBlocking { ingestor().ingest(envelope, fullSync = true) }
        val second = runBlocking { ingestor().ingest(envelope, fullSync = true) }
        assertEquals(0, second.added)
        assertEquals(1, second.unchanged)
        assertEquals(1, store.revisions.size)
    }

    @Test
    fun `内容が変わるとリビジョン2になり旧ACTIVEはSUPERSEDED`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('x');")), fullSync = false) }
        val result = runBlocking {
            ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('y');")), fullSync = false)
        }
        assertEquals(1, result.added)
        assertEquals(2, store.revisions.size)
        val statuses = store.revisions.values.sortedBy { it.revisionNo }.map { it.status }
        assertEquals(listOf(ScriptStatus.SUPERSEDED, ScriptStatus.ACTIVE), statuses)
        assertEquals(store.revisions.values.maxByOrNull { it.revisionNo }!!.revisionId, store.entries.getValue(ENTRY).activeRevisionId)
    }

    @Test
    fun `CRLF と BOM の違いは同一内容として扱う`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "a\nb")), fullSync = false) }
        val result = runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "\uFEFFa\r\nb")), fullSync = false) }
        assertEquals(1, result.unchanged)
        assertEquals(1, store.revisions.size)
    }

    @Test
    fun `tombstone で REVOKED と TOMBSTONED になる`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('x');")), fullSync = true) }
        val revisionId = store.revisions.keys.single()
        val envelope = SyncDtos.decode(
            """{"schemaVersion":1,"generatedAt":2,"entries":[],"tombstones":["${ENTRY.value}"]}""",
        )
        val result = runBlocking { ingestor().ingest(envelope, fullSync = false) }
        assertEquals(1, result.tombstoned)
        assertEquals(ScriptStatus.REVOKED, store.statusOf(revisionId))
        assertEquals(ScriptEntryEntity.REMOTE_TOMBSTONED, store.entries.getValue(ENTRY).remoteState)
        assertNull(store.entries.getValue(ENTRY).activeRevisionId)
    }

    @Test
    fun `全件同期で消えた entry は削除される`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('x');")), fullSync = true) }
        val envelope = SyncDtos.decode("""{"schemaVersion":1,"generatedAt":2,"entries":[]}""")
        val result = runBlocking { ingestor().ingest(envelope, fullSync = true) }
        assertEquals(1, result.tombstoned)
        assertEquals(ScriptEntryEntity.REMOTE_TOMBSTONED, store.entries.getValue(ENTRY).remoteState)
    }

    @Test
    fun `差分同期で消えた entry は削除しない`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('x');")), fullSync = true) }
        val envelope = SyncDtos.decode("""{"schemaVersion":1,"generatedAt":2,"entries":[]}""")
        val result = runBlocking { ingestor().ingest(envelope, fullSync = false) }
        assertEquals(0, result.tombstoned)
        assertEquals(ScriptEntryEntity.REMOTE_PRESENT, store.entries.getValue(ENTRY).remoteState)
    }

    @Test
    fun `enabled false はトリガーだけ止めて承認を維持する`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('x');")), fullSync = true) }
        val revisionBefore = store.revisions.values.single()
        val result = runBlocking {
            ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('x');", enabled = false)), fullSync = false)
        }
        assertEquals(1, result.unchanged)
        assertEquals(1, result.disabled)
        assertEquals(1, store.revisions.size)
        assertTrue(store.triggers.isNotEmpty())
        assertTrue("triggers must be disabled", store.triggers.none { it.enabled })
        assertEquals(ScriptStatus.ACTIVE, store.statusOf(revisionBefore.revisionId))
        assertEquals(revisionBefore.approvedMac, store.revisions.getValue(revisionBefore.revisionId).approvedMac)
    }

    @Test
    fun `禁止構文は REJECTED_STATIC と STATIC_REJECT 記録`() {
        val ingestorWithEval = DefaultScriptIngestor(
            store = store,
            analyzer = StaticAnalyzer(
                sandbox = FixtureSandbox(
                    Estree.program(
                        Estree.exprStatement(
                            Estree.call(Estree.identifier("eval"), Estree.literal("1")),
                        ),
                    ),
                ),
                tierOf = { TestTierTable.tierOf(it) },
            ),
            registry = TestApiCatalog.registry(),
            mac = mac,
            securityEvents = events,
            appVersionCode = 1,
            clock = { 1_000L },
        )
        val result = runBlocking { ingestorWithEval.ingest(dtoEnvelope(entry(code = "eval('1')")), fullSync = false) }
        assertEquals(1, result.rejected)
        assertEquals(ScriptStatus.REJECTED_STATIC, store.revisions.values.single().status)
        assertTrue(events.types.contains(SecurityEventEntity.Type.STATIC_REJECT))
        assertNull(store.entries.getValue(ENTRY).activeRevisionId)
    }

    @Test
    fun `Tier1 は PENDING_APPROVAL になり承認識別子を返す`() {
        val gated = DefaultScriptIngestor(
            store = store,
            analyzer = StaticAnalyzer(
                sandbox = FixtureSandbox(
                    Estree.program(
                        Estree.exprStatement(
                            Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "alarm"), "schedule"), Estree.literal("x")),
                        ),
                    ),
                ),
                tierOf = { TestTierTable.tierOf(it) },
            ),
            registry = TestApiCatalog.registry(),
            mac = mac,
            securityEvents = events,
            appVersionCode = 1,
            clock = { 1_000L },
        )
        val result = runBlocking { gated.ingest(dtoEnvelope(entry(code = "Muse.alarm.schedule('x')")), fullSync = false) }
        assertEquals(1, result.pendingApproval)
        assertEquals(1, result.pendingRevisionIds.size)
        assertEquals(ScriptStatus.PENDING_APPROVAL, store.statusOf(result.pendingRevisionIds.single()))
        assertNull(store.entries.getValue(ENTRY).activeRevisionId)
    }

    @Test
    fun `新リビジョン到着で旧 PENDING は SUPERSEDED`() {
        val gated = DefaultScriptIngestor(
            store = store,
            analyzer = StaticAnalyzer(
                sandbox = FixtureSandbox(
                    Estree.program(
                        Estree.exprStatement(
                            Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "alarm"), "schedule"), Estree.literal("x")),
                        ),
                    ),
                ),
                tierOf = { TestTierTable.tierOf(it) },
            ),
            registry = TestApiCatalog.registry(),
            mac = mac,
            securityEvents = events,
            appVersionCode = 1,
            clock = { 1_000L },
        )
        val first = runBlocking { gated.ingest(dtoEnvelope(entry(code = "Muse.alarm.schedule('a')")), fullSync = false) }
        val second = runBlocking { gated.ingest(dtoEnvelope(entry(code = "Muse.alarm.schedule('b')")), fullSync = false) }
        assertEquals(ScriptStatus.SUPERSEDED, store.statusOf(first.pendingRevisionIds.single()))
        assertEquals(ScriptStatus.PENDING_APPROVAL, store.statusOf(second.pendingRevisionIds.single()))
    }

    @Test
    fun `minAppVersion が大きい entry はスキップして SYNC_ANOMALY`() {
        val result = runBlocking {
            ingestor(appVersionCode = 5).ingest(dtoEnvelope(entry(code = "Muse.log.info('x');", minAppVersion = 6)), fullSync = false)
        }
        assertEquals(1, result.skipped)
        assertEquals(0, store.revisions.size)
        assertTrue(events.types.contains(SecurityEventEntity.Type.SYNC_ANOMALY))
    }

    @Test
    fun `不正な entryId はスキップして他は取り込む`() {
        val envelope = SyncDtos.decode(
            """{"schemaVersion":1,"generatedAt":1,"entries":[
                 {"entryId":"BAD ID","code":"Muse.log.info('x');","triggers":[]},
                 {"entryId":"ns:path","code":"Muse.log.info('x');","triggers":[]}]}""",
        )
        val result = runBlocking { ingestor().ingest(envelope, fullSync = false) }
        assertEquals(1, result.skipped)
        assertEquals(1, result.added)
    }

    @Test
    fun `トリガーは revison に紐づき requiredTier が入る`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "Muse.log.info('x');")), fullSync = false) }
        val revisionId = store.revisions.keys.single()
        val trigger = store.triggers.single()
        assertEquals(revisionId, trigger.revisionId)
        assertEquals("DAILY_AT", trigger.type)
        assertEquals(0, trigger.requiredTier)
        assertEquals("t1", trigger.triggerKey)
    }

    @Test
    fun `APP_FOREGROUND トリガーは Tier2 として扱う`() {
        runBlocking {
            ingestor().ingest(
                dtoEnvelope(entry(code = "Muse.log.info('x');", triggerType = "APP_FOREGROUND")),
                fullSync = false,
            )
        }
        val revision = store.revisions.values.single()
        assertEquals(2, revision.requiredTier)
        assertEquals(ScriptStatus.PENDING_APPROVAL, revision.status)
    }

    @Test
    fun `コードは正規化済みで保存される`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(code = "\uFEFFa\r\nb")), fullSync = false) }
        assertEquals("a\nb", store.revisions.values.single().code)
    }

    @Test
    fun `既存 entry の名前変更を反映する`() {
        runBlocking { ingestor().ingest(dtoEnvelope(entry(name = "旧名", code = "Muse.log.info('x');")), fullSync = false) }
        runBlocking {
            ingestor().ingest(dtoEnvelope(entry(name = "新名", code = "Muse.log.info('y');")), fullSync = false)
        }
        assertEquals("新名", store.entries.getValue(ENTRY).displayName)
    }

    private fun entry(
        code: String,
        name: String = "テスト",
        enabled: Boolean = true,
        minAppVersion: Int = 0,
        triggerType: String = "DAILY_AT",
    ): String = SyncEntry(
        entryId = ENTRY.value,
        name = name,
        enabled = enabled,
        code = code,
        triggerType = triggerType,
        minAppVersion = minAppVersion,
    ).toJson()

    private fun dtoEnvelope(entryJson: String): app.muse.runtime.data.remote.SyncEnvelope =
        SyncDtos.decode("""{"schemaVersion":1,"generatedAt":1,"entries":[$entryJson]}""")

    private class SyncEntry(
        val entryId: String,
        val name: String,
        val enabled: Boolean,
        val code: String,
        val triggerType: String,
        val minAppVersion: Int,
    ) {
        fun toJson(): String {
            val escapedCode = code.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")
            return """{"entryId":"$entryId","name":"$name","enabled":$enabled,"code":"$escapedCode",""" +
                """"triggers":[{"key":"t1","type":"$triggerType","params":{"time":"07:30"},"enabled":true,"priority":0}],""" +
                """"declaredPermissions":["log.info"],"networkAllowlist":[],"minAppVersion":$minAppVersion}"""
        }
    }

    private class RecordingSecurityEvents : SecurityEventLogger {
        val types = mutableListOf<String>()
        val details = mutableListOf<String>()

        override suspend fun log(type: String, entryId: String?, revisionId: Long?, detail: String) {
            types += type
            details += detail
        }
    }

    /** HMAC の代わりに固定バイト列を返す（MAC の検証は IntegrityVerifierTest が担保）。 */
    private class FakeMac : KeystoreMac {
        override fun sign(message: ByteArray): ByteArray = ByteArray(32) { 7 }

        override fun verify(message: ByteArray, mac: ByteArray): Boolean = mac.contentEquals(ByteArray(32) { 7 })
    }

    private companion object {
        val ENTRY: EntryId = EntryId.parse("ns:path")
    }
}
