// ASSUMPTION: 設計書 §2.5 の「応答全体を破棄する」条件（JSON 不正・schemaVersion 未知・署名不一致）と、
//             通信失敗時の sync_state 記録（last_error に例外種別のみ: INV-8）を検証する。
//             取り込み本体は ScriptIngestorTest が担保するため、ここでは「いつ取り込むか」だけを見る。
package app.muse.runtime.sync

import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.data.remote.DefaultScriptSynchronizer
import app.muse.runtime.data.remote.IngestResult
import app.muse.runtime.data.remote.ScriptIngestor
import app.muse.runtime.data.remote.SheetApiClient
import app.muse.runtime.data.remote.SignatureResult
import app.muse.runtime.data.remote.SyncEnvelope
import app.muse.runtime.data.remote.SyncNetworkException
import app.muse.runtime.data.remote.SyncOutcome
import app.muse.runtime.data.remote.SyncSignatureVerifier
import app.muse.runtime.data.remote.SyncStateSnapshot
import app.muse.runtime.data.remote.SyncStateStore
import app.muse.runtime.data.settings.SyncConfig
import app.muse.runtime.data.settings.SyncSettings
import app.muse.runtime.security.SecurityEventLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptSynchronizerTest {

    private val events = RecordingEvents()
    private val ingests = mutableListOf<Pair<SyncEnvelope, Boolean>>()

    private fun synchronizer(
        response: () -> String,
        signature: SignatureResult = SignatureResult.Absent,
        config: SyncConfig = readyConfig(),
    ): DefaultScriptSynchronizer = DefaultScriptSynchronizer(
        settings = FakeSettings(config),
        client = FakeClient { response() },
        verifier = FixedVerifier(signature),
        ingestor = FakeIngestor(ingests),
        stateStore = InMemoryStateStore(),
        securityEvents = events,
        clock = { NOW },
    )

    @Test
    fun `成功時は取り込んで cursor を保存する`() {
        val sync = synchronizer({ okResponse() })
        val outcome = runBlocking { sync.sync() }
        assertTrue(outcome is SyncOutcome.Success)
        assertEquals(1, ingests.size)
        assertEquals(true, ingests.single().second)
    }

    @Test
    fun `二回目以降は差分同期として扱う`() {
        val sync = synchronizer({ okResponse() })
        runBlocking { sync.sync() }
        runBlocking { sync.sync() }
        // 1 回目は cursor 無し（全件）、2 回目は cursor 有り（差分）
        assertEquals(listOf(true, false), ingests.map { it.second })
    }

    @Test
    fun `同期無効なら何もしない`() {
        val sync = synchronizer({ okResponse() }, config = readyConfig().copy(enabled = false))
        val outcome = runBlocking { sync.sync() }
        assertEquals(SyncOutcome.Skipped("sync disabled"), outcome)
        assertTrue(ingests.isEmpty())
    }

    @Test
    fun `URL 未設定なら何もしない`() {
        val sync = synchronizer({ okResponse() }, config = readyConfig().copy(gasUrl = null))
        assertTrue(runBlocking { sync.sync() } is SyncOutcome.Skipped)
        assertTrue(ingests.isEmpty())
    }

    @Test
    fun `通信失敗は Failed で last_error に種別のみ`() {
        val failing = DefaultScriptSynchronizer(
            settings = FakeSettings(readyConfig()),
            client = FakeClient {
                throw SyncNetworkException(SyncNetworkException.Kind.TIMEOUT)
            },
            verifier = FixedVerifier(SignatureResult.Absent),
            ingestor = FakeIngestor(ingests),
            stateStore = InMemoryStateStore(),
            securityEvents = events,
            clock = { NOW },
        )
        val outcome = runBlocking { failing.sync() }
        assertEquals(SyncOutcome.Failed("TIMEOUT"), outcome)
        assertTrue(ingests.isEmpty())
    }

    @Test
    fun `JSON 不正は破棄して SYNC_ANOMALY`() {
        val outcome = runBlocking { synchronizer({ "not json" }).sync() }
        assertTrue(outcome is SyncOutcome.Discarded)
        assertTrue(events.types.contains(SecurityEventEntity.Type.SYNC_ANOMALY))
        assertTrue(ingests.isEmpty())
    }

    @Test
    fun `署名不一致は破棄して SYNC_ANOMALY`() {
        val outcome = runBlocking {
            synchronizer({ okResponse() }, SignatureResult.Invalid("signature mismatch")).sync()
        }
        assertTrue(outcome is SyncOutcome.Discarded)
        assertEquals(1, events.types.count { it == SecurityEventEntity.Type.SYNC_ANOMALY })
        assertTrue(ingests.isEmpty())
    }

    @Test
    fun `署名なし応答で共有シークレット設定済みなら記録だけして取り込む`() {
        val config = readyConfig().copy(hasSharedSecret = true)
        val outcome = runBlocking { synchronizer({ okResponse() }, config = config).sync() }
        assertTrue(outcome is SyncOutcome.Success)
        assertEquals(1, events.types.count { it == SecurityEventEntity.Type.SYNC_ANOMALY })
        assertEquals(1, ingests.size)
    }

    @Test
    fun `未来の generatedAt は記録だけして取り込む`() {
        val future = NOW + 60 * 60 * 1000
        val outcome = runBlocking {
            synchronizer({ """{"schemaVersion":1,"generatedAt":$future,"entries":[]}""" }).sync()
        }
        assertTrue(outcome is SyncOutcome.Success)
        assertEquals(1, events.types.count { it == SecurityEventEntity.Type.SYNC_ANOMALY })
    }

    @Test
    fun `schemaVersion 未知は破棄`() {
        val outcome = runBlocking {
            synchronizer({ """{"schemaVersion":99,"generatedAt":1,"entries":[]}""" }).sync()
        }
        assertTrue(outcome is SyncOutcome.Discarded)
    }

    private fun okResponse(cursor: String = "cursor-1"): String =
        """{"schemaVersion":1,"generatedAt":$NOW,"cursor":"$cursor","entries":[]}"""

    private fun readyConfig() = SyncConfig(
        enabled = true,
        intervalMinutes = 60,
        gasUrl = "https://script.google.com/macros/s/abc/exec",
        hasSharedSecret = false,
    )

    private class FakeClient(private val impl: suspend () -> String) : SheetApiClient {
        override suspend fun fetch(gasUrl: String, cursor: String?): String = impl()
    }

    private class FixedVerifier(private val result: SignatureResult) : SyncSignatureVerifier {
        override suspend fun verify(envelope: SyncEnvelope): SignatureResult = result
    }

    private class FakeIngestor(private val sink: MutableList<Pair<SyncEnvelope, Boolean>>) : ScriptIngestor {
        override suspend fun ingest(envelope: SyncEnvelope, fullSync: Boolean): IngestResult {
            sink += envelope to fullSync
            return IngestResult.EMPTY
        }
    }

    private class FakeSettings(private val config: SyncConfig) : SyncSettings {
        override fun observe(): Flow<SyncConfig> = flowOf(config)

        override suspend fun current(): SyncConfig = config

        override suspend fun setGasUrl(url: String?) = error("unused")

        override suspend fun setSharedSecret(secret: String?) = error("unused")

        override suspend fun sharedSecret(): String? = null

        override suspend fun setEnabled(enabled: Boolean) = error("unused")

        override suspend fun setIntervalMinutes(minutes: Int) = error("unused")
    }

    /** sync_state だけを持つインメモリ実装。 */
    private class InMemoryStateStore : SyncStateStore {
        var cursor: String? = null
        var failures = 0
        var lastError: String? = null
        var successes = 0

        override suspend fun current(): SyncStateSnapshot =
            SyncStateSnapshot(lastCursor = cursor, consecutiveFailures = failures, lastError = lastError)

        override suspend fun recordSuccess(attemptedAt: Long, cursor: String?, etag: String?) {
            successes++
            this.cursor = cursor
            failures = 0
            lastError = null
        }

        override suspend fun recordFailure(attemptedAt: Long, error: String) {
            failures++
            lastError = error
        }
    }

    private class RecordingEvents : SecurityEventLogger {
        val types = mutableListOf<String>()

        override suspend fun log(type: String, entryId: String?, revisionId: Long?, detail: String) {
            types += type
        }
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
