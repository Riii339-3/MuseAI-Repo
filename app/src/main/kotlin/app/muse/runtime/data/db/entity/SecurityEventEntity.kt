// ASSUMPTION: 追記専用（設計書 §2.2 / INV-6）。承認済みフラグ（acknowledged）の更新は
//             「閲覧済み」の管理に必要なため UPDATE を1つだけ許可する（それ以外の UPDATE/DELETE は作らない）。
//             detail にはコード全文・画面テキスト・HTTP本文を入れない（INV-8）。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * セキュリティ上重要な事象（設計書 §2.2 `security_events`）。**追記専用**。
 */
@Entity(
    tableName = "security_events",
    indices = [
        Index(value = ["type"]),
        Index(value = ["at"]),
        Index(value = ["acknowledged"]),
    ],
)
data class SecurityEventEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    /** [Type] の値。 */
    @ColumnInfo(name = "type")
    val type: String,

    @ColumnInfo(name = "entry_id")
    val entryId: String?,

    @ColumnInfo(name = "revision_id")
    val revisionId: Long?,

    /** サニタイズ済みの詳細（コード全文・画面テキスト・HTTP本文を含めない）。 */
    @ColumnInfo(name = "detail")
    val detail: String,

    @ColumnInfo(name = "at")
    val at: Long,

    /** 画面で確認済みか。 */
    @ColumnInfo(name = "acknowledged")
    val acknowledged: Boolean = false,
) {
    /** 設計書 §2.2 の type 値。 */
    object Type {
        const val STATIC_REJECT = "STATIC_REJECT"
        const val HASH_MISMATCH = "HASH_MISMATCH"
        const val MAC_INVALID = "MAC_INVALID"
        const val PERMISSION_VIOLATION = "PERMISSION_VIOLATION"
        const val STATUS_VIOLATION = "STATUS_VIOLATION"
        const val APPROVAL_TOCTOU = "APPROVAL_TOCTOU"
        const val EXPIRED = "EXPIRED"
        const val SYNC_ANOMALY = "SYNC_ANOMALY"
    }
}
