// ASSUMPTION: 単一行テーブルのため UPSERT で運用する（設計書 §2.2）。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import app.muse.runtime.data.db.entity.SyncStateEntity
import kotlinx.coroutines.flow.Flow

/**
 * 同期状態 `sync_state` の DAO（設計書 §2.2、単一行）。
 */
@Dao
interface SyncStateDao {

    @Upsert
    suspend fun upsert(state: SyncStateEntity)

    @Query("SELECT * FROM sync_state WHERE id = 1")
    suspend fun get(): SyncStateEntity?

    @Query("SELECT * FROM sync_state WHERE id = 1")
    fun observe(): Flow<SyncStateEntity?>

    @Query(
        "UPDATE sync_state SET last_attempt_at = :attemptedAt, consecutive_failures = consecutive_failures + 1, " +
            "last_error = :error WHERE id = 1",
    )
    suspend fun recordFailure(attemptedAt: Long, error: String)

    @Query(
        "UPDATE sync_state SET last_attempt_at = :attemptedAt, last_success_at = :attemptedAt, " +
            "last_cursor = :cursor, last_etag = :etag, consecutive_failures = 0, last_error = NULL WHERE id = 1",
    )
    suspend fun recordSuccess(attemptedAt: Long, cursor: String?, etag: String?)
}
