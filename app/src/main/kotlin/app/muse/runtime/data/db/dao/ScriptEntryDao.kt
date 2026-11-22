// ASSUMPTION: 登録簿の更新は「行が存在すれば更新」の UPSERT を許可する（追記専用ではない）。
// ASSUMPTION: active_revision_id の更新は ScriptRevisionDao.activateRevision と同一トランザクションで行う。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import app.muse.runtime.core.EntryId
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import kotlinx.coroutines.flow.Flow

/**
 * 登録簿 `script_entries` の DAO（設計書 §2.2）。
 */
@Dao
interface ScriptEntryDao {

    @Upsert
    suspend fun upsert(entry: ScriptEntryEntity)

    @Query("SELECT * FROM script_entries WHERE entry_id = :entryId")
    suspend fun get(entryId: EntryId): ScriptEntryEntity?

    @Query("SELECT * FROM script_entries ORDER BY display_name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<ScriptEntryEntity>>

    @Query("SELECT * FROM script_entries WHERE remote_state = :state ORDER BY display_name COLLATE NOCASE ASC")
    suspend fun listByRemoteState(state: String): List<ScriptEntryEntity>

    @Query("UPDATE script_entries SET latest_revision_id = :revisionId, updated_at = :now WHERE entry_id = :entryId")
    suspend fun setLatestRevision(entryId: EntryId, revisionId: Long, now: Long)

    @Query(
        "UPDATE script_entries SET active_revision_id = :revisionId, updated_at = :now " +
            "WHERE entry_id = :entryId AND (active_revision_id IS NULL OR active_revision_id != :revisionId)",
    )
    suspend fun setActiveRevision(entryId: EntryId, revisionId: Long, now: Long): Int

    @Query("UPDATE script_entries SET active_revision_id = NULL, updated_at = :now WHERE entry_id = :entryId")
    suspend fun clearActiveRevision(entryId: EntryId, now: Long)

    @Query("UPDATE script_entries SET remote_state = :state, updated_at = :now WHERE entry_id = :entryId")
    suspend fun setRemoteState(entryId: EntryId, state: String, now: Long)

    /** 表示名のみ変更（コード不変なら新リビジョンを作らない）。 */
    @Transaction
    @Query("UPDATE script_entries SET display_name = :name, updated_at = :now WHERE entry_id = :entryId")
    suspend fun rename(entryId: EntryId, name: String, now: Long)
}
