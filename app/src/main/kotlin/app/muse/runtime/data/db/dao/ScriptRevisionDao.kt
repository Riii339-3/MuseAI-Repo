// ASSUMPTION: 状態遷移の書き込みはすべて「期待する現在状態」を受け取る CAS 更新にし、
//             StatusMachine の検証と組み合わせて INV-7 を満たす。
// ASSUMPTION: activateRevision は approved_* がすべて非NULLのときだけ書き込む
//             （設計書 §2.2「status=ACTIVE なら approved_* がすべて非NULL」）。
// ASSUMPTION: コード列の UPDATE は提供しない（不変リビジョン。設計書 §0.1-4）。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import kotlinx.coroutines.flow.Flow

/**
 * 不変リビジョン `script_revisions` の DAO（設計書 §2.2）。
 *
 * INV-7: ACTIVE への遷移を実行できるのは [activateRevision] だけで、呼び出しは
 * ApprovalManager（Tier 0 は Ingestor）に限る。
 */
@Dao
interface ScriptRevisionDao {

    @Insert
    suspend fun insert(revision: ScriptRevisionEntity): Long

    @Query("SELECT * FROM script_revisions WHERE revision_id = :revisionId")
    suspend fun getById(revisionId: Long): ScriptRevisionEntity?

    @Query("SELECT * FROM script_revisions WHERE revision_id = :revisionId")
    fun observeById(revisionId: Long): Flow<ScriptRevisionEntity?>

    @Query("SELECT * FROM script_revisions WHERE entry_id = :entryId AND revision_no = :revisionNo")
    suspend fun getByEntryAndNo(entryId: EntryId, revisionNo: Int): ScriptRevisionEntity?

    @Query("SELECT * FROM script_revisions WHERE entry_id = :entryId AND bundle_sha256 = :sha256")
    suspend fun findByBundleSha(entryId: EntryId, sha256: String): ScriptRevisionEntity?

    @Query("SELECT COALESCE(MAX(revision_no), 0) FROM script_revisions WHERE entry_id = :entryId")
    suspend fun maxRevisionNo(entryId: EntryId): Int

    @Query("SELECT * FROM script_revisions WHERE entry_id = :entryId ORDER BY revision_no DESC")
    suspend fun listByEntry(entryId: EntryId): List<ScriptRevisionEntity>

    @Query("SELECT * FROM script_revisions WHERE status = :status ORDER BY fetched_at DESC")
    fun observeByStatus(status: ScriptStatus): Flow<List<ScriptRevisionEntity>>

    @Query("SELECT * FROM script_revisions WHERE status = :status ORDER BY fetched_at DESC")
    suspend fun listByStatus(status: ScriptStatus): List<ScriptRevisionEntity>

    @Query("SELECT COUNT(*) FROM script_revisions WHERE status = :status")
    suspend fun countByStatus(status: ScriptStatus): Int

    /**
     * 承認前の状態を期待しながら、承認より前段の状態（FETCHED / PENDING_APPROVAL）だけを書き換える。
     * ACTIVE へは [activateRevision] 以外で到達できない。
     */
    @Query(
        "UPDATE script_revisions SET status = :newStatus, status_reason = :reason " +
            "WHERE revision_id = :revisionId AND status = :expectedStatus",
    )
    suspend fun updateStatus(
        revisionId: Long,
        expectedStatus: ScriptStatus,
        newStatus: ScriptStatus,
        reason: String?,
    ): Int

    /** 実行時検証の失敗・期限切れなど、ACTIVE からの停止（status_reason 付き）。 */
    @Query(
        "UPDATE script_revisions SET status = :newStatus, status_reason = :reason " +
            "WHERE revision_id = :revisionId AND status = :expectedStatus",
    )
    suspend fun suspendFrom(
        revisionId: Long,
        expectedStatus: ScriptStatus,
        newStatus: ScriptStatus,
        reason: String,
    ): Int

    /**
     * 承認の反映（設計書 §4.4-5）。単一トランザクションで approved_* と status=ACTIVE を同時に書く。
     *
     * @return 更新行数（0 は CAS 失敗 = 状態が変わっていた）
     */
    @Transaction
    @Query(
        """
        UPDATE script_revisions SET
            approval_kind = :approvalKind,
            approved_tier = :approvedTier,
            approved_permissions_json = :approvedPermissionsJson,
            approved_bundle_sha256 = :approvedBundleSha256,
            approved_mac = :approvedMac,
            approved_at = :approvedAt,
            approval_expires_at = :approvalExpiresAt,
            status = 'ACTIVE',
            status_reason = NULL
        WHERE revision_id = :revisionId
          AND status = :expectedStatus
        """,
    )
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

    /** 旧 ACTIVE を SUPERSEDED にする（新リビジョンの ACTIVE 化と同一トランザクションで呼ぶ）。 */
    @Query(
        "UPDATE script_revisions SET status = 'SUPERSEDED', status_reason = :reason " +
            "WHERE entry_id = :entryId AND revision_id != :keepRevisionId AND status = 'ACTIVE'",
    )
    suspend fun supersedeOtherActive(entryId: EntryId, keepRevisionId: Long, reason: String): Int

    /** 同一 entry の他の PENDING_APPROVAL を SUPERSEDED にする（承認疲れ対策・設計書 §4.1）。 */
    @Query(
        "UPDATE script_revisions SET status = 'SUPERSEDED', status_reason = :reason " +
            "WHERE entry_id = :entryId AND revision_id != :keepRevisionId AND status = 'PENDING_APPROVAL'",
    )
    suspend fun supersedeOtherPending(entryId: EntryId, keepRevisionId: Long, reason: String): Int

    /** リモート削除・ユーザー取消。 */
    @Query(
        "UPDATE script_revisions SET status = 'REVOKED', status_reason = :reason " +
            "WHERE entry_id = :entryId AND status IN ('ACTIVE', 'PENDING_APPROVAL', 'SUSPENDED', 'EXPIRED')",
    )
    suspend fun revokeEntry(entryId: EntryId, reason: String): Int

    /** RuleSet 更新時の全件再解析（設計書 §4.6）で、違反のみ停止する。 */
    @Query(
        "UPDATE script_revisions SET status = 'SUSPENDED', status_reason = :reason " +
            "WHERE revision_id IN (:revisionIds) AND status = 'ACTIVE'",
    )
    suspend fun suspendMany(revisionIds: List<Long>, reason: String): Int
}
