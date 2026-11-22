// ASSUMPTION: INV-6 により INSERT と SELECT のみ。UPDATE / DELETE は定義しない。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.muse.runtime.data.db.entity.ApprovalRecordEntity
import kotlinx.coroutines.flow.Flow

/**
 * 承認監査履歴 `approval_records` の DAO（設計書 §2.2 / INV-6）。**追記専用**。
 */
@Dao
interface ApprovalRecordDao {

    @Insert
    suspend fun insert(record: ApprovalRecordEntity): Long

    @Query("SELECT * FROM approval_records WHERE entry_id = :entryId ORDER BY decided_at DESC")
    fun observeByEntry(entryId: String): Flow<List<ApprovalRecordEntity>>

    @Query("SELECT * FROM approval_records WHERE revision_id = :revisionId ORDER BY decided_at DESC")
    suspend fun listByRevision(revisionId: Long): List<ApprovalRecordEntity>

    @Query("SELECT * FROM approval_records ORDER BY decided_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ApprovalRecordEntity>>

    @Query("SELECT COUNT(*) FROM approval_records WHERE decision = :decision AND decided_at >= :since")
    suspend fun countDecisionSince(decision: String, since: Long): Int
}
