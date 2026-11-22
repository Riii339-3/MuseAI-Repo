// ASSUMPTION: KV は値の上書き・削除を許可する（コードとして解釈しない非信頼データ）。
//             クォータの判定に必要な集計クエリを用意する。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import app.muse.runtime.data.db.entity.ScriptKvEntity

/**
 * entry 単位の KV ストア `script_kv` の DAO（設計書 §2.2 / §3.3 kv.*）。
 */
@Dao
interface ScriptKvDao {

    @Upsert
    suspend fun put(entry: ScriptKvEntity)

    @Query("SELECT * FROM script_kv WHERE entry_id = :entryId AND key = :key")
    suspend fun get(entryId: String, key: String): ScriptKvEntity?

    @Query("DELETE FROM script_kv WHERE entry_id = :entryId AND key = :key")
    suspend fun delete(entryId: String, key: String): Int

    @Query("SELECT key FROM script_kv WHERE entry_id = :entryId AND key LIKE :prefix || '%' ORDER BY key ASC LIMIT :limit")
    suspend fun keysWithPrefix(entryId: String, prefix: String, limit: Int): List<String>

    @Query("SELECT key FROM script_kv WHERE entry_id = :entryId ORDER BY key ASC LIMIT :limit")
    suspend fun keys(entryId: String, limit: Int): List<String>

    @Query("SELECT COALESCE(SUM(size_bytes), 0) FROM script_kv WHERE entry_id = :entryId")
    suspend fun totalBytes(entryId: String): Long

    @Query("SELECT COUNT(*) FROM script_kv WHERE entry_id = :entryId")
    suspend fun count(entryId: String): Int
}
