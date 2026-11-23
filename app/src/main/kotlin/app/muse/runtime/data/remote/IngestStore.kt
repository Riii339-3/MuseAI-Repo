// ASSUMPTION: Ingestor（§2.5）の DB 依存を 1 つのポート [IngestStore] に閉じる。理由:
//             ユニットテスト（JVM）で Room を起動できない（Robolectric 非依存）ため、
//             取り込み規則 1〜5 をインメモリ実装で検証できるようにする。
//             本番実装 [RoomIngestStore] は既存 DAO のメソッドをそのまま呼び、状態遷移の CAS は
//             ScriptRevisionDao の既存メソッド（INV-7）を使う。
// ASSUMPTION: [transaction] は「ブロック全体を 1 トランザクションで実行する」。本番は Room の
//             withTransaction。テスト実装は直接実行する（ロールバック検証は対象外）。
package app.muse.runtime.data.remote

import androidx.room.withTransaction
import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.data.db.MuseDatabase
import app.muse.runtime.data.db.entity.ApprovalRecordEntity
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import app.muse.runtime.data.db.entity.TriggerEntity

/**
 * 取り込みに必要な永続化操作（設計書 §2.5）。
 */
interface IngestStore {
    suspend fun <T> transaction(block: suspend () -> T): T

    suspend fun entry(entryId: EntryId): ScriptEntryEntity?

    suspend fun listPresentEntryIds(): List<EntryId>

    suspend fun upsertEntry(entry: ScriptEntryEntity)

    suspend fun renameEntry(entryId: EntryId, displayName: String, now: Long)

    suspend fun setRemoteState(entryId: EntryId, state: String, now: Long)

    suspend fun setLatestRevision(entryId: EntryId, revisionId: Long, now: Long)

    suspend fun setActiveRevision(entryId: EntryId, revisionId: Long, now: Long): Int

    suspend fun clearActiveRevision(entryId: EntryId, now: Long)

    suspend fun findRevisionBySha(entryId: EntryId, sha256: String): ScriptRevisionEntity?

    suspend fun latestRevision(entryId: EntryId): ScriptRevisionEntity?

    suspend fun insertRevisionIgnoringConflict(revision: ScriptRevisionEntity): Long

    suspend fun insertTriggers(triggers: List<TriggerEntity>): List<Long>

    suspend fun setTriggersEnabled(revisionId: Long, enabled: Boolean)

    suspend fun pendingRevisionIds(entryId: EntryId): List<Long>

    suspend fun updateStatus(
        revisionId: Long,
        expectedStatus: ScriptStatus,
        newStatus: ScriptStatus,
        reason: String?,
    ): Int

    suspend fun activateRevision(
        revisionId: Long,
        expectedStatus: ScriptStatus,
        approvalKind: String,
        approvedTier: Int,
        approvedPermissionsJson: String,
        approvedBundleSha256: String,
        approvedMac: String,
        approvedAt: Long,
        approvalExpiresAt: Long?,
    ): Int

    suspend fun supersedeOtherActive(entryId: EntryId, keepRevisionId: Long, reason: String): Int

    suspend fun revokeEntry(entryId: EntryId, reason: String): Int

    suspend fun insertApprovalRecord(record: ApprovalRecordEntity): Long
}

/**
 * Room 実装（既存 DAO の薄い委譲）。
 */
class RoomIngestStore(
    private val database: MuseDatabase,
) : IngestStore {

    override suspend fun <T> transaction(block: suspend () -> T): T = database.withTransaction { block() }

    override suspend fun entry(entryId: EntryId): ScriptEntryEntity? = database.scriptEntryDao().get(entryId)

    override suspend fun listPresentEntryIds(): List<EntryId> =
        database.syncIngestDao().listPresentEntries().map { it.entryId }

    override suspend fun upsertEntry(entry: ScriptEntryEntity) = database.scriptEntryDao().upsert(entry)

    override suspend fun renameEntry(entryId: EntryId, displayName: String, now: Long) =
        database.scriptEntryDao().rename(entryId, displayName, now)

    override suspend fun setRemoteState(entryId: EntryId, state: String, now: Long) =
        database.scriptEntryDao().setRemoteState(entryId, state, now)

    override suspend fun setLatestRevision(entryId: EntryId, revisionId: Long, now: Long) =
        database.scriptEntryDao().setLatestRevision(entryId, revisionId, now)

    override suspend fun setActiveRevision(entryId: EntryId, revisionId: Long, now: Long): Int =
        database.scriptEntryDao().setActiveRevision(entryId, revisionId, now)

    override suspend fun clearActiveRevision(entryId: EntryId, now: Long) =
        database.scriptEntryDao().clearActiveRevision(entryId, now)

    override suspend fun findRevisionBySha(entryId: EntryId, sha256: String): ScriptRevisionEntity? =
        database.syncIngestDao().findRevisionBySha(entryId, sha256)

    override suspend fun latestRevision(entryId: EntryId): ScriptRevisionEntity? =
        database.syncIngestDao().latestRevision(entryId)

    override suspend fun insertRevisionIgnoringConflict(revision: ScriptRevisionEntity): Long =
        database.syncIngestDao().insertRevisionIgnoringConflict(revision)

    override suspend fun insertTriggers(triggers: List<TriggerEntity>): List<Long> =
        database.triggerDao().insertAll(triggers)

    override suspend fun setTriggersEnabled(revisionId: Long, enabled: Boolean) =
        database.triggerDao().setEnabledForRevision(revisionId, enabled)

    override suspend fun pendingRevisionIds(entryId: EntryId): List<Long> =
        database.syncIngestDao().pendingRevisionIds(entryId)

    override suspend fun updateStatus(
        revisionId: Long,
        expectedStatus: ScriptStatus,
        newStatus: ScriptStatus,
        reason: String?,
    ): Int = database.scriptRevisionDao().updateStatus(revisionId, expectedStatus, newStatus, reason)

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
    ): Int = database.scriptRevisionDao().activateRevision(
        revisionId = revisionId,
        expectedStatus = expectedStatus,
        approvalKind = approvalKind,
        approvedTier = approvedTier,
        approvedPermissionsJson = approvedPermissionsJson,
        approvedBundleSha256 = approvedBundleSha256,
        approvedMac = approvedMac,
        approvedAt = approvedAt,
        approvalExpiresAt = approvalExpiresAt,
    )

    override suspend fun supersedeOtherActive(entryId: EntryId, keepRevisionId: Long, reason: String): Int =
        database.scriptRevisionDao().supersedeOtherActive(entryId, keepRevisionId, reason)

    override suspend fun revokeEntry(entryId: EntryId, reason: String): Int =
        database.scriptRevisionDao().revokeEntry(entryId, reason)

    override suspend fun insertApprovalRecord(record: ApprovalRecordEntity): Long =
        database.approvalRecordDao().insert(record)
}
