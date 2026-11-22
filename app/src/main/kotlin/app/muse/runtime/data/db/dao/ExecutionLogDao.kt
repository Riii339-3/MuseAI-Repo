// ASSUMPTION: execution_logs は「取得（開始）→ 結果確定」の2段階で書く。開始時点で outcome は
//             INTERNAL_ERROR（未確定）としておき、確定時に上書きする。行の削除は保持期間管理のみ。
// ASSUMPTION: 設計書 §2.2 の保持「30日かつ直近5000件」は [purgeOlderThan] と [trimToLatest] で実現する。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.muse.runtime.data.db.entity.ExecutionLogEntity
import kotlinx.coroutines.flow.Flow

/**
 * 実行ログ `execution_logs` の DAO（設計書 §2.2）。
 */
@Dao
interface ExecutionLogDao {

    @Insert
    suspend fun insert(log: ExecutionLogEntity): Long

    @Query("SELECT * FROM execution_logs WHERE execution_id = :executionId")
    suspend fun get(executionId: Long): ExecutionLogEntity?

    @Query(
        "UPDATE execution_logs SET finished_at = :finishedAt, outcome = :outcome, " +
            "error_code = :errorCode, message = :message, bridge_call_count = :bridgeCallCount " +
            "WHERE execution_id = :executionId",
    )
    suspend fun finish(
        executionId: Long,
        finishedAt: Long,
        outcome: String,
        errorCode: String?,
        message: String?,
        bridgeCallCount: Int,
    )

    @Query("SELECT * FROM execution_logs ORDER BY started_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ExecutionLogEntity>>

    @Query("SELECT * FROM execution_logs WHERE revision_id = :revisionId ORDER BY started_at DESC LIMIT :limit")
    suspend fun listByRevision(revisionId: Long, limit: Int): List<ExecutionLogEntity>

    @Query("SELECT COUNT(*) FROM execution_logs WHERE outcome = :outcome AND started_at >= :since")
    suspend fun countOutcomeSince(outcome: String, since: Long): Int

    /** 保持期間の管理（設計書 §2 冒頭: ログの保持期間管理としての削除のみ許可）。 */
    @Query("DELETE FROM execution_logs WHERE started_at < :cutoff")
    suspend fun purgeOlderThan(cutoff: Long): Int

    /** 直近 [keep] 件より古い行を削除する。 */
    @Query(
        "DELETE FROM execution_logs WHERE execution_id NOT IN " +
            "(SELECT execution_id FROM execution_logs ORDER BY started_at DESC LIMIT :keep)",
    )
    suspend fun trimToLatest(keep: Int): Int
}
