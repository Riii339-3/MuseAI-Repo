// ASSUMPTION: 設計書 §2.2 の列をそのまま実装。`misfire_policy` は文字列定数で保持する
//             （列挙型は P4 の TriggerRegistrar で導入し、DB には name を保存する）。
// ASSUMPTION: `next_fire_at` は時刻系トリガーのみ非NULL。ExactAlarmScheduler が最小値を選ぶ。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * イベント種別と条件に対するリスナ登録（設計書 §2.2 `triggers` / §0.2 @SubscribeEvent 相当）。
 */
@Entity(
    tableName = "triggers",
    foreignKeys = [
        ForeignKey(
            entity = ScriptRevisionEntity::class,
            parentColumns = ["revision_id"],
            childColumns = ["revision_id"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["revision_id", "trigger_key"], unique = true),
        Index(value = ["type", "enabled"]),
        Index(value = ["next_fire_at"]),
    ],
)
data class TriggerEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "trigger_id")
    val triggerId: Long = 0L,

    @ColumnInfo(name = "revision_id")
    val revisionId: Long,

    /** リビジョン内で一意。 */
    @ColumnInfo(name = "trigger_key")
    val triggerKey: String,

    /** 設計書 §2.4 の種別名（`AT_TIME` 等）。 */
    @ColumnInfo(name = "type")
    val type: String,

    @ColumnInfo(name = "params_json")
    val paramsJson: String,

    @ColumnInfo(name = "required_tier")
    val requiredTier: Int,

    /** 大きいほど先に実行。 */
    @ColumnInfo(name = "priority")
    val priority: Int = 0,

    /** シートの enabled 列を反映（承認は維持）。Room には Boolean で持たせ 0/1 に変換する。 */
    @ColumnInfo(name = "enabled")
    val enabled: Boolean = true,

    @ColumnInfo(name = "next_fire_at")
    val nextFireAt: Long? = null,

    @ColumnInfo(name = "last_fired_at")
    val lastFiredAt: Long? = null,

    /** `SKIP` / `FIRE_ONCE`。 */
    @ColumnInfo(name = "misfire_policy")
    val misfirePolicy: String = MISFIRE_FIRE_ONCE,

    /** 連打防止。 */
    @ColumnInfo(name = "min_interval_ms")
    val minIntervalMs: Long = 60_000L,
) {
    companion object {
        const val MISFIRE_SKIP = "SKIP"
        const val MISFIRE_FIRE_ONCE = "FIRE_ONCE"
    }
}
