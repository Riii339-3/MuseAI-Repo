// ASSUMPTION: INV-6 により DELETE は定義しない。UPDATE は「閲覧済み」フラグの1つのみ。
//             detail は書き込み時にサニタイズ済みであることを呼び出し側が保証する（INV-8）。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.muse.runtime.data.db.entity.SecurityEventEntity
import kotlinx.coroutines.flow.Flow

/**
 * セキュリティ事象 `security_events` の DAO（設計書 §2.2 / INV-6）。**追記専用**。
 */
@Dao
interface SecurityEventDao {

    @Insert
    suspend fun insert(event: SecurityEventEntity): Long

    @Query("SELECT * FROM security_events ORDER BY at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SecurityEventEntity>>

    @Query("SELECT * FROM security_events WHERE acknowledged = 0 ORDER BY at DESC")
    fun observeUnacknowledged(): Flow<List<SecurityEventEntity>>

    @Query("SELECT COUNT(*) FROM security_events WHERE acknowledged = 0")
    fun observeUnacknowledgedCount(): Flow<Int>

    @Query("SELECT * FROM security_events WHERE entry_id = :entryId ORDER BY at DESC LIMIT :limit")
    suspend fun listByEntry(entryId: String, limit: Int): List<SecurityEventEntity>

    @Query("SELECT COUNT(*) FROM security_events WHERE type = :type AND at >= :since")
    suspend fun countTypeSince(type: String, since: Long): Int

    /** 閲覧済みフラグのみ（それ以外の UPDATE を作らない）。 */
    @Query("UPDATE security_events SET acknowledged = 1 WHERE id IN (:ids)")
    suspend fun markAcknowledged(ids: List<Long>): Int
}
