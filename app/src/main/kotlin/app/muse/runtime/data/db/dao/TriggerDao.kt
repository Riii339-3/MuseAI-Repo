// ASSUMPTION: トリガーの状態（next_fire_at / last_fired_at / enabled）は更新可能。
//             ただし「登録の実体」である type / params_json / required_tier は
//             承認対象（triggers_json）に含まれるため、リビジョン作成後に変更しない。
//             （変更が必要な場合は新リビジョン = 再承認）
package app.muse.runtime.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.muse.runtime.data.db.entity.TriggerEntity
import kotlinx.coroutines.flow.Flow

/**
 * トリガー `triggers` の DAO（設計書 §2.2 / §0.2 @SubscribeEvent 相当）。
 */
@Dao
interface TriggerDao {

    @Insert
    suspend fun insertAll(triggers: List<TriggerEntity>): List<Long>

    @Query("DELETE FROM triggers WHERE revision_id = :revisionId")
    suspend fun deleteByRevision(revisionId: Long)

    @Query("SELECT * FROM triggers WHERE revision_id = :revisionId ORDER BY priority DESC, trigger_id ASC")
    suspend fun listByRevision(revisionId: Long): List<TriggerEntity>

    @Query("SELECT * FROM triggers WHERE revision_id = :revisionId ORDER BY priority DESC, trigger_id ASC")
    fun observeByRevision(revisionId: Long): Flow<List<TriggerEntity>>

    /** 有効・無効の切替（シートの enabled 列。承認は維持: 設計書 §2.5-4）。 */
    @Query("UPDATE triggers SET enabled = :enabled WHERE revision_id = :revisionId")
    suspend fun setEnabledForRevision(revisionId: Long, enabled: Boolean)

    @Query("UPDATE triggers SET enabled = :enabled WHERE trigger_id = :triggerId")
    suspend fun setEnabled(triggerId: Long, enabled: Boolean)

    /** イベント種別に一致する有効トリガー（実行キュー投入の起点）。 */
    @Query(
        "SELECT * FROM triggers WHERE type = :type AND enabled = 1 " +
            "ORDER BY priority DESC, trigger_id ASC",
    )
    suspend fun listEnabledByType(type: String): List<TriggerEntity>

    /** 次に発火する時刻系トリガー（ExactAlarmScheduler の「次の1件」方式）。 */
    @Query(
        "SELECT * FROM triggers WHERE enabled = 1 AND next_fire_at IS NOT NULL " +
            "ORDER BY next_fire_at ASC LIMIT 1",
    )
    suspend fun nextScheduled(): TriggerEntity?

    @Query("SELECT * FROM triggers WHERE enabled = 1 AND next_fire_at IS NOT NULL ORDER BY next_fire_at ASC")
    suspend fun listScheduled(): List<TriggerEntity>

    @Query("SELECT MIN(next_fire_at) FROM triggers WHERE enabled = 1 AND next_fire_at IS NOT NULL")
    suspend fun minNextFireAt(): Long?

    @Query("UPDATE triggers SET next_fire_at = :nextFireAt WHERE trigger_id = :triggerId")
    suspend fun setNextFireAt(triggerId: Long, nextFireAt: Long?)

    @Query("UPDATE triggers SET last_fired_at = :firedAt WHERE trigger_id = :triggerId")
    suspend fun markFired(triggerId: Long, firedAt: Long)

    /** 全トリガー解除（キルスイッチ・設計書 §4.6）。 */
    @Query("UPDATE triggers SET enabled = 0, next_fire_at = NULL")
    suspend fun disableAll(): Int
}
