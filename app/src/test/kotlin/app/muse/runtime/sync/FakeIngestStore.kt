// ASSUMPTION: Ingestor の規則 1〜5 を JVM で検証するためのインメモリ実装。
//             本番の CAS セマンティクス（WHERE status = :expected）を再現する。
//             DB 制約（UNIQUE(entry_id, bundle_sha256)）も再現し、同時挿入は 0 を返す。
package app.muse.runtime.sync

import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.data.db.entity.ApprovalRecordEntity
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import app.muse.runtime.data.db.entity.TriggerEntity
import app.muse.runtime.data.remote.IngestStore

/**
 * インメモリの IngestStore。
 */
class FakeIngestStore : IngestStore {

    val entries = linkedMapOf<EntryId, ScriptEntryEntity>()
    val revisions = linkedMapOf<Long, ScriptRevisionEntity>()
    val triggers = mutableListOf<TriggerEntity>()
    val approvalRecords = mutableListOf<ApprovalRecordEntity>()
    private var nextRevisionId = 1L
    private var nextTriggerId = 1L

    override suspend fun <T> transaction(block: suspend () -> T): T = block()

    override suspend fun entry(entryId: EntryId): ScriptEntryEntity? = entries[entryId]

    override suspend fun listPresentEntryIds(): List<EntryId> =
        entries.values.filter { it.remoteState == ScriptEntryEntity.REMOTE_PRESENT }.map { it.entryId }

    override suspend fun upsertEntry(entry: ScriptEntryEntity) {
        entries[entry.entryId] = entry
    }

    override suspend fun renameEntry(entryId: EntryId, displayName: String, now: Long) {
        entries[entryId] = entries.getValue(entryId).copy(displayName = displayName, updatedAt = now)
    }

    override suspend fun setRemoteState(entryId: EntryId, state: String, now: Long) {
        entries[entryId] = entries.getValue(entryId).copy(remoteState = state, updatedAt = now)
    }

    override suspend fun setLatestRevision(entryId: EntryId, revisionId: Long, now: Long) {
        entries[entryId] = entries.getValue(entryId).copy(latestRevisionId = revisionId, updatedAt = now)
    }

    override suspend fun setActiveRevision(entryId: EntryId, revisionId: Long, now: Long): Int {
        val current = entries[entryId] ?: return 0
        entries[entryId] = current.copy(activeRevisionId = revisionId, updatedAt = now)
        return 1
    }

    override suspend fun clearActiveRevision(entryId: EntryId, now: Long) {
        entries[entryId] = entries.getValue(entryId).copy(activeRevisionId = null, updatedAt = now)
    }

    override suspend fun findRevisionBySha(entryId: EntryId, sha256: String): ScriptRevisionEntity? =
        revisions.values.firstOrNull { it.entryId == entryId && it.bundleSha256 == sha256 }

    override suspend fun latestRevision(entryId: EntryId): ScriptRevisionEntity? =
        revisions.values.filter { it.entryId == entryId }.maxByOrNull { it.revisionNo }

    override suspend fun insertRevisionIgnoringConflict(revision: ScriptRevisionEntity): Long {
        val duplicateNo = revisions.values.any { it.entryId == revision.entryId && it.revisionNo == revision.revisionNo }
        val duplicateSha = revisions.values.any { it.entryId == revision.entryId && it.bundleSha256 == revision.bundleSha256 }
        if (duplicateNo || duplicateSha) return 0L
        val id = nextRevisionId++
        revisions[id] = revision.copy(revisionId = id)
        return id
    }

    override suspend fun insertTriggers(triggers: List<TriggerEntity>): List<Long> =
        triggers.map { trigger ->
            val id = nextTriggerId++
            this.triggers += trigger.copy(triggerId = id)
            id
        }

    override suspend fun setTriggersEnabled(revisionId: Long, enabled: Boolean) {
        triggers.replaceAll { if (it.revisionId == revisionId) it.copy(enabled = enabled) else it }
    }

    override suspend fun pendingRevisionIds(entryId: EntryId): List<Long> =
        revisions.values
            .filter { it.entryId == entryId && it.status == ScriptStatus.PENDING_APPROVAL }
            .map { it.revisionId }

    override suspend fun updateStatus(
        revisionId: Long,
        expectedStatus: ScriptStatus,
        newStatus: ScriptStatus,
        reason: String?,
    ): Int {
        val current = revisions[revisionId] ?: return 0
        if (current.status != expectedStatus) return 0
        revisions[revisionId] = current.copy(status = newStatus, statusReason = reason)
        return 1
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
    ): Int {
        val current = revisions[revisionId] ?: return 0
        if (current.status != expectedStatus) return 0
        revisions[revisionId] = current.copy(
            status = ScriptStatus.ACTIVE,
            statusReason = null,
            approvalKind = approvalKind,
            approvedTier = approvedTier,
            approvedPermissionsJson = approvedPermissionsJson,
            approvedBundleSha256 = approvedBundleSha256,
            approvedMac = approvedMac,
            approvedAt = approvedAt,
            approvalExpiresAt = approvalExpiresAt,
        )
        return 1
    }

    override suspend fun supersedeOtherActive(entryId: EntryId, keepRevisionId: Long, reason: String): Int {
        var changed = 0
        revisions.forEach { (id, revision) ->
            if (id != keepRevisionId && revision.entryId == entryId && revision.status == ScriptStatus.ACTIVE) {
                revisions[id] = revision.copy(status = ScriptStatus.SUPERSEDED, statusReason = reason)
                changed++
            }
        }
        return changed
    }

    override suspend fun revokeEntry(entryId: EntryId, reason: String): Int {
        var changed = 0
        val revocable = setOf(
            ScriptStatus.ACTIVE,
            ScriptStatus.PENDING_APPROVAL,
            ScriptStatus.SUSPENDED,
            ScriptStatus.EXPIRED,
        )
        revisions.forEach { (id, revision) ->
            if (revision.entryId == entryId && revision.status in revocable) {
                revisions[id] = revision.copy(status = ScriptStatus.REVOKED, statusReason = reason)
                changed++
            }
        }
        return changed
    }

    override suspend fun insertApprovalRecord(record: ApprovalRecordEntity): Long {
        val id = (approvalRecords.size + 1).toLong()
        approvalRecords += record.copy(id = id)
        return id
    }

    fun statusOf(revisionId: Long): ScriptStatus? = revisions[revisionId]?.status

    fun activeRevisionOf(entryId: EntryId): ScriptRevisionEntity? {
        val id = entries[entryId]?.activeRevisionId ?: return null
        return revisions[id]
    }
}
