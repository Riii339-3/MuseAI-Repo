// ASSUMPTION: 設計書 §2.4 / §0.2 の「一致トリガー検索 → 実行」を具体化する。
//             EventBus は順序付けと受付だけを担い、EventDispatcher は
//             「DB から一致トリガーを引く」「MuseEvent を ExecutionRequest へ変換する」
//             「発火後の next_fire_at 更新」「スクリプト発イベントを子イベントとして再投稿する」
//             を担う。
// ASSUMPTION: スクリプトの `Muse.event.emit`（ScriptEventSink）はここで受ける。子イベントの
//             種別は `CUSTOM_EVENT`、payload は `{ "name": <完全名>, ...payload }` とし、
//             シートの CUSTOM_EVENT トリガーは `params.name` で照合する（§2.4 / §3.3）。
// ASSUMPTION: 連鎖深度は MuseEvent.depth を +1 して再投稿する。上限（3）を超える emit は
//             静かに破棄する（スクリプトには例外を投げない: 実行中の中断を避ける）。
//             `EventApi` は既に同期完了後の emit を許しているため、ここでの破棄が最終防衛線。
// ASSUMPTION: 実行結果（ExecutionResult）は呼び出し側に返さず、ログ（execution_logs）に残す。
//             イベント起点の実行は fire-and-forget（UI が待たない）ため。
// INV-2: Tier の判断は BridgeRegistry（[ExecutionScheduler.containsTierTwo]）のみ。
// INV-3: 実行のゲートは ScriptRunner が承認済み api_id で行う。ここでは granted を渡さない
//        （null = Tier 1 扱い。Tier 2 の直列化は ScriptRunner が承認済み権限から判断する）。
// INV-8: ログに payload を出さない。
package app.muse.runtime.core.bus

import app.muse.runtime.core.MuseEvent
import app.muse.runtime.core.registry.TriggerRegistrar
import app.muse.runtime.core.registry.TriggerTypes
import app.muse.runtime.data.db.dao.TriggerDao
import app.muse.runtime.data.db.entity.TriggerEntity
import app.muse.runtime.engine.ExecutionRequest
import app.muse.runtime.engine.TriggerExecutor

/**
 * イベントに一致するトリガー（実行に必要な最小情報）。
 */
data class MatchedTrigger(
    val triggerId: Long,
    val revisionId: Long,
    val triggerKey: String,
    val type: String,
    val priority: Int,
    /** 元の行（next_fire_at 更新に使う）。 */
    val entity: TriggerEntity,
)

/**
 * ディスパッチ（設計書 §0.2 / §2.4）。
 */
interface EventDispatcher {
    /** 1 トリガーを実行する（EventBus の dispatch から呼ばれる）。 */
    suspend fun dispatch(event: MuseEvent, trigger: MatchedTrigger)

    /** イベント種別に一致する有効トリガー。 */
    suspend fun findTriggers(event: MuseEvent): List<MatchedTrigger>
}

/**
 * 標準実装。
 */
class DefaultEventDispatcher(
    private val triggerDao: TriggerDao,
    private val scheduler: TriggerExecutor,
    private val triggerRegistrar: TriggerRegistrar,
    private val repost: suspend (MuseEvent) -> Int,
    private val clock: () -> Long = System::currentTimeMillis,
) : EventDispatcher {

    override suspend fun findTriggers(event: MuseEvent): List<MatchedTrigger> {
        val all = triggerDao.listEnabledByType(event.type)
        val filtered = when {
            // CUSTOM_EVENT は名前で絞る（ns.name または name）
            event.type == TriggerTypes.CUSTOM_EVENT -> {
                val fullName = event.payload["name"] as? String
                val shortName = fullName?.substringAfter('.', fullName)
                all.filter { trigger ->
                    val wanted = trigger.paramsName()
                    wanted != null && (wanted == fullName || wanted == shortName)
                }
            }
            // APP_FOREGROUND は package で絞る
            event.type == TriggerTypes.APP_FOREGROUND -> {
                val pkg = event.payload["package"] as? String
                all.filter { trigger -> pkg == null || trigger.paramsValue("package") == pkg }
            }
            else -> all
        }
        return filtered.map { entity ->
            MatchedTrigger(
                triggerId = entity.triggerId,
                revisionId = entity.revisionId,
                triggerKey = entity.triggerKey,
                type = entity.type,
                priority = entity.priority,
                entity = entity,
            )
        }
    }

    override suspend fun dispatch(event: MuseEvent, trigger: MatchedTrigger) {
        val request = ExecutionRequest(
            revisionId = trigger.revisionId,
            triggerId = trigger.triggerId,
            triggerKey = trigger.triggerKey,
            triggerType = trigger.type,
            eventType = event.type,
            eventPayload = event.payload,
            firedAt = event.firedAt,
            depth = event.depth,
        )
        scheduler.execute(request)
        runCatching { triggerRegistrar.onFired(trigger.entity, event.firedAt) }
        // 発火を記録（misfire 判定・監視用）
        runCatching { triggerDao.markFired(trigger.triggerId, event.firedAt) }
    }

    /**
     * スクリプト発イベント（`Muse.event.emit`）の受付。
     *
     * 子イベントを作り、深度上限を超える場合は破棄する。
     */
    suspend fun emitFromScript(
        parentDepth: Int,
        fullyQualifiedName: String,
        payload: Map<String, Any?>,
    ): Int {
        if (parentDepth >= MuseEvent.MAX_DEPTH) return 0
        val childPayload = buildMap<String, Any?> {
            put("name", fullyQualifiedName)
            payload.forEach { (key, value) -> put(key, value) }
        }
        val child = MuseEvent(
            type = TriggerTypes.CUSTOM_EVENT,
            payload = childPayload,
            firedAt = clock(),
            depth = parentDepth + 1,
            source = MuseEvent.Source.SCRIPT,
        )
        return repost(child)
    }

    /** `params_json` から name を取り出す（破損は null）。 */
    private fun TriggerEntity.paramsName(): String? = paramsValue("name")

    private fun TriggerEntity.paramsValue(key: String): String? = runCatching {
        val node = kotlinx.serialization.json.Json.parseToJsonElement(paramsJson) as? kotlinx.serialization.json.JsonObject
        (node?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    }.getOrNull()
}
