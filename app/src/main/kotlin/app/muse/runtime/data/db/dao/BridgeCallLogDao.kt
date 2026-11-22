// ASSUMPTION: bridge_call_logs は追記専用（保持期間管理のみ削除）。Tier 1 以上のみ記録する。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.muse.runtime.data.db.entity.BridgeCallLogEntity
import kotlinx.coroutines.flow.Flow

/**
 * ブリッジ呼び出し監査ログ `bridge_call_logs` の DAO（設計書 §2.2）。
 */
@Dao
interface BridgeCallLogDao {

    @Insert
    suspend fun insert(log: BridgeCallLogEntity): Long

    @Query("SELECT * FROM bridge_call_logs WHERE execution_id = :executionId ORDER BY at ASC")
    suspend fun listByExecution(executionId: Long): List<BridgeCallLogEntity>

    @Query("SELECT * FROM bridge_call_logs ORDER BY at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<BridgeCallLogEntity>>

    @Query("DELETE FROM bridge_call_logs WHERE at < :cutoff")
    suspend fun purgeOlderThan(cutoff: Long): Int

    @Query(
        "DELETE FROM bridge_call_logs WHERE id NOT IN " +
            "(SELECT id FROM bridge_call_logs ORDER BY at DESC LIMIT :keep)",
    )
    suspend fun trimToLatest(keep: Int): Int
}
