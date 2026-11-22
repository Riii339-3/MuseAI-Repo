// ASSUMPTION: 設計書 §2.2 の execution_logs をそのまま実装。revision/trigger への FK は張らず、
//             ログ保持期間管理（30日）で物理削除できるようにする（設計書 §2 冒頭の注記に従う）。
// ASSUMPTION: message は 1KB 以下（DB 書き込み側で切り詰める）。コード全文・HTTP本文は入れない（INV-8）。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 1 回の実行の結果（設計書 §2.2 `execution_logs`）。
 */
@Entity(
    tableName = "execution_logs",
    indices = [
        Index(value = ["revision_id"]),
        Index(value = ["started_at"]),
        Index(value = ["outcome"]),
    ],
)
data class ExecutionLogEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "execution_id")
    val executionId: Long = 0L,

    @ColumnInfo(name = "revision_id")
    val revisionId: Long,

    @ColumnInfo(name = "trigger_id")
    val triggerId: Long?,

    @ColumnInfo(name = "event_type")
    val eventType: String,

    @ColumnInfo(name = "started_at")
    val startedAt: Long,

    @ColumnInfo(name = "finished_at")
    val finishedAt: Long?,

    /** 設計書 §2.2 の outcome 定数（[Outcome] 参照）。 */
    @ColumnInfo(name = "outcome")
    val outcome: String,

    @ColumnInfo(name = "error_code")
    val errorCode: String?,

    /** 1KB 以下のサマリ。秘匿値を含めない（INV-8）。 */
    @ColumnInfo(name = "message")
    val message: String?,

    @ColumnInfo(name = "bridge_call_count")
    val bridgeCallCount: Int,
) {
    /** 設計書 §2.2 の outcome 値。 */
    object Outcome {
        const val SUCCESS = "SUCCESS"
        const val SCRIPT_ERROR = "SCRIPT_ERROR"
        const val TIMEOUT = "TIMEOUT"
        const val MEMORY_LIMIT = "MEMORY_LIMIT"
        const val BLOCKED_STATUS = "BLOCKED_STATUS"
        const val BLOCKED_HASH = "BLOCKED_HASH"
        const val BLOCKED_MAC = "BLOCKED_MAC"
        const val BLOCKED_EXPIRED = "BLOCKED_EXPIRED"
        const val BLOCKED_PERMISSION = "BLOCKED_PERMISSION"
        const val INTERNAL_ERROR = "INTERNAL_ERROR"

        /** 実行前検証で止まったか（SUSPENDED 対象の判定補助）。 */
        fun isBlocked(value: String): Boolean = value.startsWith("BLOCKED_")
    }

    companion object {
        /** 設計書 §2.2: message は 1KB 以下。 */
        const val MAX_MESSAGE_BYTES = 1024

        /** 保持期間（設計書 §2.2: 30日）。 */
        const val RETENTION_DAYS = 30
    }
}
