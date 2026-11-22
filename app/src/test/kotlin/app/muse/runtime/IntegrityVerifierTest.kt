// ASSUMPTION: 設計書 §4.7 IntegrityVerifierTest。DB の code を 1 文字変更 → BLOCKED_HASH、
//             MAC 差し替え → BLOCKED_MAC、期限切れ → EXPIRED を検証する。
//             Room は Android 依存のため、DAO の代わりにインメモリのフェイクを使う。
// ASSUMPTION: Keystore は Android 専用のため、テストでは HMAC-SHA256 のソフトウェア実装
//             （テスト用の固定鍵）を使う。本番は AndroidKeystoreMac。
package app.muse.runtime

import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.data.db.dao.ScriptEntryDao
import app.muse.runtime.data.db.dao.ScriptRevisionDao
import app.muse.runtime.data.db.entity.ExecutionLogEntity.Outcome
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.security.ApprovalMacPayload
import app.muse.runtime.security.CanonicalBundle
import app.muse.runtime.security.DefaultIntegrityVerifier
import app.muse.runtime.security.HashService
import app.muse.runtime.security.KeystoreMac
import app.muse.runtime.security.RevisionSnapshot
import app.muse.runtime.security.SecurityEventLogger
import app.muse.runtime.security.StaticAnalysisGate
import app.muse.runtime.security.VerifyResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class IntegrityVerifierTest {

    private val entryId = EntryId.parse("demo:hello")
    private val code = "Muse.log.info(\"ok\");\n"
    private val manifest = "{\"declaredPermissions\":[],\"minAppVersion\":1}"
    private val triggers = "[{\"key\":\"t1\",\"type\":\"MANUAL\"}]"

    private fun mac(): KeystoreMac = object : KeystoreMac {
        private val key = SecretKeySpec("test-key-0123456789".toByteArray(), "HmacSHA256")
        override fun sign(message: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(message)
        override fun verify(message: ByteArray, mac: ByteArray): Boolean =
            java.security.MessageDigest.isEqual(sign(message), mac)
    }

    private fun bundle(codeText: String = code) = CanonicalBundle(entryId, codeText, manifest, triggers)

    /** 承認済みリビジョン（正常状態）を作る。 */
    private fun approvedRevision(
        codeText: String = code,
        expiresAt: Long? = null,
        macOverride: String? = null,
        approvedHashOverride: String? = null,
        status: ScriptStatus = ScriptStatus.ACTIVE,
        clock: () -> Long = { 1_000L },
    ): Pair<ScriptRevisionEntity, ScriptEntryEntity> {
        val hash = HashService.bundleSha256Hex(bundle(codeText))
        val approvedAt = 500L
        val payload = ApprovalMacPayload.build(
            entryId = entryId,
            revisionId = 1L,
            approvedBundleSha256Hex = HashService.bundleSha256Hex(bundle()),
            approvedTier = 1,
            approvedPermissions = listOf("log.info"),
            approvedAt = approvedAt,
            approvalExpiresAt = expiresAt,
        )
        val macBase64 = macOverride ?: Base64.getEncoder().encodeToString(mac().sign(payload))
        val revision = ScriptRevisionEntity(
            revisionId = 1L,
            entryId = entryId,
            revisionNo = 1,
            code = codeText,
            manifestJson = manifest,
            triggersJson = triggers,
            bundleSha256 = hash,
            analysisJson = "{}",
            requiredTier = 1,
            requiredPermissionsJson = "[\"log.info\"]",
            status = status,
            statusReason = null,
            approvalKind = ScriptRevisionEntity.APPROVAL_KIND_USER_BIOMETRIC,
            approvedTier = 1,
            approvedPermissionsJson = "[\"log.info\"]",
            approvedBundleSha256 = approvedHashOverride ?: HashService.bundleSha256Hex(bundle()),
            approvedMac = macBase64,
            approvedAt = approvedAt,
            approvalExpiresAt = expiresAt,
            fetchedAt = 100L,
        )
        val entry = ScriptEntryEntity(
            entryId = entryId,
            displayName = "hello",
            remoteState = ScriptEntryEntity.REMOTE_PRESENT,
            latestRevisionId = 1L,
            activeRevisionId = 1L,
            createdAt = 100L,
            updatedAt = 200L,
        )
        return revision to entry
    }

    private fun verifier(
        revision: ScriptRevisionEntity,
        entry: ScriptEntryEntity,
        gate: StaticAnalysisGate? = StaticAnalysisGate { null },
        clock: () -> Long = { 1_000L },
    ): Triple<DefaultIntegrityVerifier, RecordingEvents, InMemoryRevisionDao> {
        val events = RecordingEvents()
        val dao = InMemoryRevisionDao(revision)
        val v = DefaultIntegrityVerifier(
            revisionDao = dao,
            entryDao = InMemoryEntryDao(entry),
            mac = mac(),
            securityEvents = events,
            analysisGate = gate,
            clock = clock,
        )
        return Triple(v, events, dao)
    }

    @Test
    fun `正常な承認済みリビジョンはOk`() = runBlocking {
        val (revision, entry) = approvedRevision()
        val (v, _, _) = verifier(revision, entry)
        val result = v.verify(1L)
        assertTrue("expected Ok but was $result", result is VerifyResult.Ok)
        val ok = result as VerifyResult.Ok
        assertArrayEquals(code.toByteArray(Charsets.UTF_8), ok.codeUtf8)
        assertEquals(setOf("log.info"), ok.granted)
    }

    @Test
    fun `DBのcodeを1文字変更するとBLOCKED_HASH`() = runBlocking {
        val (revision, entry) = approvedRevision(codeText = "Muse.log.info(\"ok\");X")
        val (v, events, dao) = verifier(revision, entry)
        val result = v.verify(1L)
        assertTrue(result is VerifyResult.Blocked)
        assertEquals(Outcome.BLOCKED_HASH, (result as VerifyResult.Blocked).outcome)
        assertEquals(ScriptStatus.SUSPENDED, dao.currentStatus())
        assertEquals(SecurityEventEntity.Type.HASH_MISMATCH, events.types.single())
    }

    @Test
    fun `MACを差し替えるとBLOCKED_MAC`() = runBlocking {
        val (revision, entry) = approvedRevision(macOverride = Base64.getEncoder().encodeToString(ByteArray(32) { 7 }))
        val (v, events, dao) = verifier(revision, entry)
        val result = v.verify(1L)
        assertTrue(result is VerifyResult.Blocked)
        assertEquals(Outcome.BLOCKED_MAC, (result as VerifyResult.Blocked).outcome)
        assertEquals(ScriptStatus.SUSPENDED, dao.currentStatus())
        assertEquals(SecurityEventEntity.Type.MAC_INVALID, events.types.single())
    }

    @Test
    fun `承認ハッシュを差し替えてもBLOCKED_HASH`() = runBlocking {
        val (revision, entry) = approvedRevision(approvedHashOverride = "0".repeat(64))
        val (v, _, _) = verifier(revision, entry)
        val result = v.verify(1L)
        assertEquals(Outcome.BLOCKED_HASH, (result as VerifyResult.Blocked).outcome)
    }

    @Test
    fun `期限切れはBLOCKED_EXPIREDでEXPIRED状態`() = runBlocking {
        val (revision, entry) = approvedRevision(expiresAt = 900L)
        val (v, events, dao) = verifier(revision, entry, clock = { 1_000L })
        val result = v.verify(1L)
        assertEquals(Outcome.BLOCKED_EXPIRED, (result as VerifyResult.Blocked).outcome)
        assertEquals(ScriptStatus.EXPIRED, dao.currentStatus())
        assertEquals(SecurityEventEntity.Type.EXPIRED, events.types.single())
    }

    @Test
    fun `ACTIVE以外はBLOCKED_STATUS`() = runBlocking {
        val (revision, entry) = approvedRevision(status = ScriptStatus.PENDING_APPROVAL)
        val (v, _, _) = verifier(revision, entry)
        assertEquals(Outcome.BLOCKED_STATUS, (v.verify(1L) as VerifyResult.Blocked).outcome)
    }

    @Test
    fun `active_revision_idが一致しないとBLOCKED_STATUS`() = runBlocking {
        val (revision, entry) = approvedRevision()
        val (v, _, _) = verifier(revision, entry.copy(activeRevisionId = 99L))
        assertEquals(Outcome.BLOCKED_STATUS, (v.verify(1L) as VerifyResult.Blocked).outcome)
    }

    @Test
    fun `静的解析ゲートの拒否はSUSPENDED`() = runBlocking {
        val (revision, entry) = approvedRevision()
        val (v, events, dao) = verifier(revision, entry, gate = StaticAnalysisGate { "unknown api: http.get" })
        val result = v.verify(1L)
        assertTrue(result is VerifyResult.Blocked)
        assertEquals(ScriptStatus.SUSPENDED, dao.currentStatus())
        assertEquals(SecurityEventEntity.Type.STATIC_REJECT, events.types.single())
    }

    @Test
    fun `静的解析ゲート未設定はINTERNAL_ERRORで実行しない`() = runBlocking {
        val (revision, entry) = approvedRevision()
        val (v, events, dao) = verifier(revision, entry, gate = null)
        assertEquals(Outcome.INTERNAL_ERROR, (v.verify(1L) as VerifyResult.Blocked).outcome)
        assertEquals(SecurityEventEntity.Type.STATIC_REJECT, events.types.single())
    }

    @Test
    fun `スナップショットはDB実体から復元される`() {
        val (revision, _) = approvedRevision()
        val snapshot = RevisionSnapshot.from(revision)
        assertEquals("demo:hello", snapshot.entryId)
        assertEquals(listOf("log.info"), snapshot.approvedPermissions)
        assertEquals(listOf("log.info"), snapshot.requiredPermissions)
    }

    private class RecordingEvents : SecurityEventLogger {
        val types = mutableListOf<String>()
        override suspend fun log(type: String, entryId: String?, revisionId: Long?, detail: String) {
            types += type
        }
    }

    /** 状態遷移だけを再現するフェイク DAO（Suspend 実装のみ提供）。 */
    private class InMemoryRevisionDao(
        private var revision: ScriptRevisionEntity,
    ) : ScriptRevisionDao {

        fun currentStatus(): ScriptStatus = revision.status

        override suspend fun insert(revision: ScriptRevisionEntity): Long = throw UnsupportedOperationException()

        override suspend fun getById(revisionId: Long): ScriptRevisionEntity? =
            if (revisionId == revision.revisionId) revision else null

        override fun observeById(revisionId: Long) = throw UnsupportedOperationException()

        override suspend fun getByEntryAndNo(entryId: EntryId, revisionNo: Int): ScriptRevisionEntity? =
            throw UnsupportedOperationException()

        override suspend fun findByBundleSha(entryId: EntryId, sha256: String): ScriptRevisionEntity? =
            throw UnsupportedOperationException()

        override suspend fun maxRevisionNo(entryId: EntryId): Int = throw UnsupportedOperationException()

        override suspend fun listByEntry(entryId: EntryId): List<ScriptRevisionEntity> = throw UnsupportedOperationException()

        override fun observeByStatus(status: ScriptStatus) = throw UnsupportedOperationException()

        override suspend fun listByStatus(status: ScriptStatus): List<ScriptRevisionEntity> =
            throw UnsupportedOperationException()

        override suspend fun countByStatus(status: ScriptStatus): Int = throw UnsupportedOperationException()

        override suspend fun updateStatus(
            revisionId: Long,
            expectedStatus: ScriptStatus,
            newStatus: ScriptStatus,
            reason: String?,
        ): Int = throw UnsupportedOperationException()

        override suspend fun suspendFrom(
            revisionId: Long,
            expectedStatus: ScriptStatus,
            newStatus: ScriptStatus,
            reason: String,
        ): Int {
            if (revision.status == expectedStatus) {
                revision = revision.copy(status = newStatus, statusReason = reason)
                return 1
            }
            return 0
        }

        override suspend fun activateRevision(
            revisionId: Long,
            expectedStatus: ScriptStatus,
            approvalKind: String,
            approvedTier: Int,
            approvedPermissionsJson: String,
            approvedBundleSha256: String,
            approvedMac: String,
            approvedAt: Long,
            approvalExpiresAt: Long?,
        ): Int = throw UnsupportedOperationException()

        override suspend fun supersedeOtherActive(entryId: EntryId, keepRevisionId: Long, reason: String): Int =
            throw UnsupportedOperationException()

        override suspend fun supersedeOtherPending(entryId: EntryId, keepRevisionId: Long, reason: String): Int =
            throw UnsupportedOperationException()

        override suspend fun revokeEntry(entryId: EntryId, reason: String): Int = throw UnsupportedOperationException()

        override suspend fun suspendMany(revisionIds: List<Long>, reason: String): Int =
            throw UnsupportedOperationException()
    }

    private class InMemoryEntryDao(private val entry: ScriptEntryEntity) : ScriptEntryDao {
        override suspend fun upsert(entry: ScriptEntryEntity) = throw UnsupportedOperationException()
        override suspend fun get(entryId: EntryId): ScriptEntryEntity? = if (entryId == entry.entryId) entry else null
        override fun observeAll() = throw UnsupportedOperationException()
        override suspend fun listByRemoteState(state: String) = throw UnsupportedOperationException()
        override suspend fun setLatestRevision(entryId: EntryId, revisionId: Long, now: Long) =
            throw UnsupportedOperationException()
        override suspend fun setActiveRevision(entryId: EntryId, revisionId: Long, now: Long): Int =
            throw UnsupportedOperationException()
        override suspend fun clearActiveRevision(entryId: EntryId, now: Long) = throw UnsupportedOperationException()
        override suspend fun setRemoteState(entryId: EntryId, state: String, now: Long) =
            throw UnsupportedOperationException()
        override suspend fun rename(entryId: EntryId, name: String, now: Long) = throw UnsupportedOperationException()
    }
}
