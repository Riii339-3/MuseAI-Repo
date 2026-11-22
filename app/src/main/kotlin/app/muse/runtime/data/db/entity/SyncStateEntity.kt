// ASSUMPTION: 設計書 §2.2 の sync_state は単一行（id=1）。GAS URL と共有シークレットは DB に置かず、
//             Keystore の AES-GCM 鍵で暗号化して DataStore に保存する（設計書どおり）。
//             このテーブルだけは追記専用ではなく、UPSERT を許可する。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 同期カーソルと成否の記録（設計書 §2.2 `sync_state`、単一行）。
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = SINGLETON_ID,

    @ColumnInfo(name = "last_cursor")
    val lastCursor: String?,

    @ColumnInfo(name = "last_etag")
    val lastEtag: String?,

    @ColumnInfo(name = "last_success_at")
    val lastSuccessAt: Long?,

    @ColumnInfo(name = "last_attempt_at")
    val lastAttemptAt: Long?,

    @ColumnInfo(name = "consecutive_failures")
    val consecutiveFailures: Int,

    /** 例外種別と HTTP ステータス程度。本文・URL は入れない（INV-8）。 */
    @ColumnInfo(name = "last_error")
    val lastError: String?,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
