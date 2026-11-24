// ASSUMPTION: 設計書 §1 のディレクトリ構成にある `data/repo/ScriptRepository.kt` は、
//             「UI が必要とする読み取りモデル」と「書き込みの入口」をまとめた薄い層とする。
//             書き込みは既存 DAO の CAS / トランザクションをそのまま使い、新しい状態遷移は作らない（INV-7）。
// ASSUMPTION: 承認・拒否・取消は ApprovalManager（P2 実装済み）を必ず経由する。ここでは再実装しない。
// ASSUMPTION: RevisionSnapshot は実行時検証で固定した不変スナップショットであり、UI には
//             `ScriptDetail`（表示用の不変データ）を返す。承認画面が `displayedSha256` を
//             表示して承認する導線（§4.4-2）のため、bundleSha256 は必ず含める。
// ASSUMPTION: Flow は Room の observe をそのまま公開する（UI 側で stateIn する）。
// INV-4: 表示は常に DB の不変リビジョンの内容のみ（受信 DTO を直接表示しない）。
package app.muse.runtime.data.repo

import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.data.db.MuseDatabase
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import app.muse.runtime.security.ApprovalManager
import app.muse.runtime.security.ApprovalResult
import app.muse.runtime.security.AuthResult
import app.muse.runtime.security.JsonArrayCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 一覧の 1 行（設計書 §4.4 の承認一覧）。
 */
data class ScriptSummary(
    val entryId: String,
    /** 一覧が参照しているリビジョン（active 優先、無ければ latest。両方無ければ null）。 */
    val revisionId: Long?,
    val displayName: String,
    val remoteState: String,
    /** active リビジョンの status（無ければ null）。 */
    val status: ScriptStatus?,
    val revisionNo: Int?,
    val requiredTier: Int?,
    val updatedAt: Long,
) {
    val isTombstoned: Boolean get() = remoteState == ScriptEntryEntity.REMOTE_TOMBSTONED
}

/**
 * 詳細（承認画面の表示項目: 設計書 §4.4-2）。コード全文・権限・トリガー・ハッシュを含む。
 */
data class ScriptDetail(
    val revisionId: Long,
    val entryId: String,
    val displayName: String,
    val revisionNo: Int,
    val status: ScriptStatus,
    val statusReason: String?,
    /** 正規化済みコード全文（承認画面で行番号付き表示）。 */
    val code: String,
    val bundleSha256: String,
    val manifestJson: String,
    val triggersJson: String,
    val analysisJson: String,
    val requiredTier: Int,
    val requiredPermissions: List<String>,
    val approvedTier: Int?,
    val approvedPermissions: List<String>,
    val approvedAt: Long?,
    val approvalExpiresAt: Long?,
    val fetchedAt: Long,
) {
    /** 承認画面で使う 4 桁区切りのハッシュ（§4.4-2）。 */
    val displaySha256: String get() = bundleSha256.chunked(4).joinToString(" ")
}

/**
 * スクリプトの読み書き（設計書 §1 `data/repo`）。
 */
interface ScriptRepository {
    /** 一覧（entry と active リビジョンの join）。 */
    fun observeSummaries(): Flow<List<ScriptSummary>>

    /** 承認待ちの一覧。 */
    fun observePendingApprovals(): Flow<List<ScriptSummary>>

    /** 最新リビジョンの詳細（無ければ null）。 */
    suspend fun latestDetail(entryId: EntryId): ScriptDetail?

    suspend fun detail(revisionId: Long): ScriptDetail?

    suspend fun listByStatus(status: ScriptStatus): List<ScriptDetail>

    /**
     * 承認（設計書 §4.4-3）。ApprovalManager に委譲する。
     */
    suspend fun approve(revisionId: Long, displayedSha256: String, auth: AuthResult): ApprovalResult

    /**
     * 拒否（設計書 §4.4-4）。
     */
    suspend fun reject(revisionId: Long): ApprovalResult

    /**
     * 取消（設計書 §2.3 の REVOKED）。戻り値は影響した行数。
     */
    suspend fun revoke(entryId: EntryId): Int
}

/**
 * Room 実装。
 */
class DefaultScriptRepository(
    private val database: MuseDatabase,
    private val approvalManager: ApprovalManager,
    /** 承認結果に応じたトリガー整合（§4.4-5）。既定は何もしない（テスト・UI 専用構築用）。 */
    private val hooks: ApprovalTriggerHooks = ApprovalTriggerHooks(),
) : ScriptRepository {

    override fun observeSummaries(): Flow<List<ScriptSummary>> =
        database.scriptEntryDao().observeAll().map { entries -> entries.map { toSummary(it) } }

    override fun observePendingApprovals(): Flow<List<ScriptSummary>> =
        observeSummaries().map { list -> list.filter { it.status == ScriptStatus.PENDING_APPROVAL } }

    override suspend fun latestDetail(entryId: EntryId): ScriptDetail? {
        val entry = database.scriptEntryDao().get(entryId) ?: return null
        val revisionId = entry.activeRevisionId ?: entry.latestRevisionId ?: return null
        return detail(revisionId)
    }

    override suspend fun detail(revisionId: Long): ScriptDetail? {
        val revision = database.scriptRevisionDao().getById(revisionId) ?: return null
        val entry = database.scriptEntryDao().get(revision.entryId)
        return revision.toDetail(entry?.displayName ?: revision.entryId.value)
    }

    override suspend fun listByStatus(status: ScriptStatus): List<ScriptDetail> =
        database.scriptRevisionDao().listByStatus(status).map { revision ->
            val entry = database.scriptEntryDao().get(revision.entryId)
            revision.toDetail(entry?.displayName ?: revision.entryId.value)
        }

    override suspend fun approve(revisionId: Long, displayedSha256: String, auth: AuthResult): ApprovalResult =
        approvalManager.approve(revisionId, displayedSha256, auth).also { result ->
            hooks.afterApprove(revisionId, result)
        }

    override suspend fun reject(revisionId: Long): ApprovalResult =
        approvalManager.reject(revisionId).also { result ->
            hooks.afterReject(revisionId, result)
        }

    override suspend fun revoke(entryId: EntryId): Int {
        // 取消前に ACTIVE な revision を控える（取消後は active_revision_id が消えるため）
        val activeRevisionId = database.scriptEntryDao().get(entryId)?.activeRevisionId
        val rows = approvalManager.revoke(entryId)
        hooks.afterRevoke(activeRevisionId, rows)
        return rows
    }

    private suspend fun toSummary(entry: ScriptEntryEntity): ScriptSummary {
        val revisionId = entry.activeRevisionId ?: entry.latestRevisionId
        val revision = revisionId?.let { database.scriptRevisionDao().getById(it) }
        return ScriptSummary(
            entryId = entry.entryId.value,
            revisionId = revision?.revisionId,
            displayName = entry.displayName,
            remoteState = entry.remoteState,
            status = revision?.status,
            revisionNo = revision?.revisionNo,
            requiredTier = revision?.requiredTier,
            updatedAt = entry.updatedAt,
        )
    }

    private fun ScriptRevisionEntity.toDetail(displayName: String): ScriptDetail = ScriptDetail(
        revisionId = revisionId,
        entryId = entryId.value,
        displayName = displayName,
        revisionNo = revisionNo,
        status = status,
        statusReason = statusReason,
        code = code,
        bundleSha256 = bundleSha256,
        manifestJson = manifestJson,
        triggersJson = triggersJson,
        analysisJson = analysisJson,
        requiredTier = requiredTier,
        requiredPermissions = JsonArrayCodec.decodeStringListOrNull(requiredPermissionsJson) ?: emptyList(),
        approvedTier = approvedTier,
        approvedPermissions = JsonArrayCodec.decodeStringListOrNull(approvedPermissionsJson) ?: emptyList(),
        approvedAt = approvedAt,
        approvalExpiresAt = approvalExpiresAt,
        fetchedAt = fetchedAt,
    )
}

