// ASSUMPTION: 設計書 §2.2 の script_kv。PK は複合 (entry_id, key)。entry への FK は張らない
//             （entry 削除時も KV を残すかは設計書に無いが、保留は保守的: 削除しない）。
// ASSUMPTION: クォータ（key 128文字 / value 1キー64KB / entry 合計1MB）は KvApi（Tier0）で強制する。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * entry 単位の KV ストア（設計書 §2.2 `script_kv`）。値はコードとして解釈しない非信頼データ。
 */
@Entity(
    tableName = "script_kv",
    primaryKeys = ["entry_id", "key"],
    indices = [Index(value = ["entry_id"])],
)
data class ScriptKvEntity(
    @ColumnInfo(name = "entry_id")
    val entryId: String,

    @ColumnInfo(name = "key")
    val key: String,

    @ColumnInfo(name = "value")
    val value: String,

    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Int,

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
) {
    companion object {
        /** 設計書 §2.2 のクォータ。 */
        const val MAX_KEY_LEN = 128
        val KEY_PATTERN = Regex("^[A-Za-z0-9_.:-]+$")
        const val MAX_VALUE_BYTES = 64 * 1024
        const val MAX_ENTRY_BYTES = 1024 * 1024
    }
}
