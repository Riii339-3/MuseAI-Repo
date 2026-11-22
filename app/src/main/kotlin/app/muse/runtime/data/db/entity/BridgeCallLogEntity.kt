// ASSUMPTION: 設計書 §2.2 の bridge_call_logs をそのまま実装。Tier 1 以上の呼び出しのみ記録する
//             （Tier 0 は execution_logs.bridge_call_count の集計のみ）。
// ASSUMPTION: args_digest は正規化引数 JSON の SHA-256 hex、args_summary はサニタイズ済み 200 文字。
//             パスワード類・HTTP本文・画面テキストは保存しない（INV-8）。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * ブリッジ呼び出しの監査ログ（設計書 §2.2 `bridge_call_logs`）。
 */
@Entity(
    tableName = "bridge_call_logs",
    foreignKeys = [
        ForeignKey(
            entity = ExecutionLogEntity::class,
            parentColumns = ["execution_id"],
            childColumns = ["execution_id"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["execution_id"]),
        Index(value = ["api_id"]),
        Index(value = ["at"]),
    ],
)
data class BridgeCallLogEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    @ColumnInfo(name = "execution_id")
    val executionId: Long,

    /** INV-2: api_id は BridgeRegistry 由来の値のみ。 */
    @ColumnInfo(name = "api_id")
    val apiId: String,

    @ColumnInfo(name = "tier")
    val tier: Int,

    /** 正規化引数の SHA-256（hex）。 */
    @ColumnInfo(name = "args_digest")
    val argsDigest: String,

    /** サニタイズ済み 200 文字。 */
    @ColumnInfo(name = "args_summary")
    val argsSummary: String,

    /** `OK` `DENIED` `ERROR` `RATE_LIMITED`。 */
    @ColumnInfo(name = "result")
    val result: String,

    @ColumnInfo(name = "at")
    val at: Long,
) {
    companion object {
        const val RESULT_OK = "OK"
        const val RESULT_DENIED = "DENIED"
        const val RESULT_ERROR = "ERROR"
        const val RESULT_RATE_LIMITED = "RATE_LIMITED"

        const val MAX_SUMMARY_CHARS = 200

        /** 保持は直近 5000 件（設計書 §2.2）。 */
        const val MAX_ROWS = 5000
    }
}
