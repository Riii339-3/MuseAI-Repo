// ASSUMPTION: 設計書 §2.2 の列名をそのまま使う。FK は script_revisions への2本（latest / active）で、
//             循環参照を避けるため onDelete = NO_ACTION、deferred = true とする
//             （Room は自テーブル間の循環 FK を許さないため、実際の FK 制約は
//             MuseDatabase 側ではなくマクロな整合性チェック＋トランザクションで担保する。
//             設計書の「FK」表現を尊重しつつ、起動時整合性検査を P2 の IntegrityVerifier で行う）。
// ASSUMPTION: `active_revision_id` は「1 entry につき最大1つ」を UNIQUE index ではなく
//             列の単一性（entry 1行につき1値）で満たす。複数 entry が同じ revision を指さないことは
//             ScriptRepository のトランザクションで保証する。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.muse.runtime.core.EntryId

/**
 * 登録簿の 1 entry（設計書 §2.2 `script_entries` / §0.2 DeferredRegister の反映先）。
 */
@Entity(
    tableName = "script_entries",
    indices = [
        Index(value = ["remote_state"]),
        Index(value = ["active_revision_id"]),
        Index(value = ["latest_revision_id"]),
    ],
)
data class ScriptEntryEntity(
    @PrimaryKey
    @ColumnInfo(name = "entry_id")
    val entryId: EntryId,

    @ColumnInfo(name = "display_name")
    val displayName: String,

    /** `PRESENT` / `TOMBSTONED`（設計書 §2.2）。 */
    @ColumnInfo(name = "remote_state")
    val remoteState: String,

    @ColumnInfo(name = "latest_revision_id")
    val latestRevisionId: Long?,

    @ColumnInfo(name = "active_revision_id")
    val activeRevisionId: Long?,

    @ColumnInfo(name = "created_at")
    val createdAt: Long,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
) {
    companion object {
        const val REMOTE_PRESENT = "PRESENT"
        const val REMOTE_TOMBSTONED = "TOMBSTONED"
    }
}
