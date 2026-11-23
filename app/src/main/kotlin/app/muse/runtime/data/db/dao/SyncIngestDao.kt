// ASSUMPTION: 取り込み（Ingestor）が必要とする「既存 entry の一覧」「単発取得」「tombstone 適用」を
//             1 つの DAO にまとめる。既存の ScriptEntryDao / ScriptRevisionDao に無い操作だけを足し、
//             状態遷移の CAS は ScriptRevisionDao の既存メソッドをそのまま使う（INV-7）。
// ASSUMPTION: `script_revisions` の UNIQUE(entry_id, bundle_sha256) を「同じ内容なら no-op」の根拠に使う。
//             取得前に find し、競合時は insert の例外ではなく既存行を返す（[@Insert(onConflict = IGNORE)]）。
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.muse.runtime.core.EntryId
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.ScriptRevisionEntity

/**
 * 取り込み専用の問い合わせ（設計書 §2.5）。
 */
@Dao
interface SyncIngestDao {

    @Query("SELECT * FROM script_entries")
    suspend fun listEntries(): List<ScriptEntryEntity>

    @Query("SELECT * FROM script_entries WHERE remote_state = 'PRESENT'")
    suspend fun listPresentEntries(): List<ScriptEntryEntity>

    @Query("SELECT * FROM script_revisions WHERE entry_id = :entryId ORDER BY revision_no DESC LIMIT 1")
    suspend fun latestRevision(entryId: EntryId): ScriptRevisionEntity?

    /** 同一内容（bundle_sha256）の既存リビジョン（no-op 判定用）。 */
    @Query("SELECT * FROM script_revisions WHERE entry_id = :entryId AND bundle_sha256 = :sha256 LIMIT 1")
    suspend fun findRevisionBySha(entryId: EntryId, sha256: String): ScriptRevisionEntity?

    /** UNIQUE 競合時は既存行を尊重して何もしない（同時取り込みの安全策）。 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRevisionIgnoringConflict(revision: ScriptRevisionEntity): Long

    /** 新リビジョン到着時に、同じ entry の PENDING_APPROVAL を置換する（承認疲れ対策）。 */
    @Query(
        "SELECT revision_id FROM script_revisions " +
            "WHERE entry_id = :entryId AND status = 'PENDING_APPROVAL'",
    )
    suspend fun pendingRevisionIds(entryId: EntryId): List<Long>
}
