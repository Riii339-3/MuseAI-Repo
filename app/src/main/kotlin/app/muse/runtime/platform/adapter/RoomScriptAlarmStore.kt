// ASSUMPTION: 設計書 §3.4 の `alarm.*` は「自スクリプトの CUSTOM_EVENT を指定時刻に発火する
//             自アプリ内アラーム」であり、専用テーブルは設計書 §2.2 に無い。よって
//             `triggers` テーブルの 1 行（type=CUSTOM_EVENT、trigger_key=alarm ID）として永続化し、
//             その `next_fire_at` を「次の1件」方式のアラームが拾って発火する、という形で実装する。
//             これにより再起動・時刻変更後もアラームが失われない（§0.4 の生存要件）。
// INV-7: このクラスは status を書かない（トリガー行の追加・削除だけ）。
// INV-8: eventName は `[a-z0-9_]` のみ（EventApi と同じ規則）。ペイロード全文はログに出さない。
// ASSUMPTION: 同一 entry の上限は 20 件（設計書 §3.4）。超過は E_QUOTA。
// ASSUMPTION: alarmId は `trigger-<triggerId>` 形式（JS へ返す不透明 ID）。
// ASSUMPTION: 取消は行削除ではなく enabled=false（履歴を残し、同期の deleteByRevision と衝突しない）。
//             `alarm.list` からは外れる（next_fire_at を null にする）。
package app.muse.runtime.platform.adapter

import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.tier1.ScriptAlarmInfo
import app.muse.runtime.bridge.tier1.ScriptAlarmStore
import app.muse.runtime.core.Tier
import app.muse.runtime.data.db.dao.TriggerDao
import app.muse.runtime.data.db.entity.TriggerEntity
import app.muse.runtime.engine.ExecutionContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `alarm.*` の永続化（設計書 §3.4）。
 *
 * @param clock 時刻源（テスト用）
 */
class RoomScriptAlarmStore(
    private val triggerDao: TriggerDao,
) : ScriptAlarmStore {

    private val json = Json { encodeDefaults = true }

    override suspend fun schedule(
        ctx: ExecutionContext,
        atMs: Long,
        eventName: String,
        payload: Map<String, Any?>,
        exact: Boolean,
    ): String {
        val existing = alarmsOf(ctx.revisionId)
        if (existing.size >= MAX_ALARMS_PER_ENTRY) {
            throw MuseError.quota("too many alarms for this entry")
        }
        val trigger = TriggerEntity(
            revisionId = ctx.revisionId,
            triggerKey = newAlarmKey(existing),
            type = TYPE_CUSTOM_EVENT,
            paramsJson = paramsJson(eventName, payload, exact),
            requiredTier = Tier.SAFE.level,
            priority = 0,
            // ASSUMPTION: JS から作ったアラームは「承認済みの実行」なので有効で作る
            enabled = true,
            nextFireAt = atMs,
            misfirePolicy = TriggerEntity.MISFIRE_FIRE_ONCE,
            // 同一アラームの連打防止。1 分未満の間隔は要求されない（§3.4 の用途は時刻指定）。
            minIntervalMs = 0L,
        )
        val ids = triggerDao.insertAll(listOf(trigger))
        val triggerId = ids.firstOrNull() ?: throw MuseError.internalError("alarm insert failed")
        return "$ALARM_ID_PREFIX$triggerId"
    }

    override suspend fun cancel(ctx: ExecutionContext, alarmId: String): Boolean {
        val triggerId = parseAlarmId(alarmId) ?: return false
        val owned = alarmsOf(ctx.revisionId).firstOrNull { it.triggerId == triggerId } ?: return false
        return runCatching {
            triggerDao.setEnabled(owned.triggerId, false)
            triggerDao.setNextFireAt(owned.triggerId, null)
            true
        }.getOrDefault(false)
    }

    override suspend fun list(ctx: ExecutionContext): List<ScriptAlarmInfo> = alarmsOf(ctx.revisionId)
        .mapNotNull { trigger ->
            val atMs = trigger.nextFireAt ?: return@mapNotNull null
            val name = runCatching { eventNameOf(trigger.paramsJson) }.getOrNull() ?: return@mapNotNull null
            ScriptAlarmInfo(alarmId = "$ALARM_ID_PREFIX${trigger.triggerId}", atMs = atMs, eventName = name)
        }
        .sortedBy { it.atMs }

    /** 自 entry のアラーム（CUSTOM_EVENT かつ trigger_key が `alarm:` で始まるもの）。 */
    private suspend fun alarmsOf(revisionId: Long): List<TriggerEntity> =
        triggerDao.listByRevision(revisionId)
            .filter { it.type == TYPE_CUSTOM_EVENT && it.triggerKey.startsWith(ALARM_KEY_PREFIX) }

    /** `alarm:<連番>` を発番する（取消済みを再利用しない）。 */
    private fun newAlarmKey(existing: List<TriggerEntity>): String {
        val maxSeq = existing
            .mapNotNull { it.triggerKey.removePrefix(ALARM_KEY_PREFIX).toIntOrNull() }
            .maxOrNull() ?: 0
        return "$ALARM_KEY_PREFIX${maxSeq + 1}"
    }

    private fun paramsJson(eventName: String, payload: Map<String, Any?>, exact: Boolean): String {
        val payloadObject: JsonObject = buildJsonObject {
            payload.forEach { (key, value) ->
                when (value) {
                    null -> Unit
                    is String -> put(key, value)
                    is Boolean -> put(key, value)
                    is Int -> put(key, value)
                    is Long -> put(key, value)
                    is Double -> put(key, value)
                    else -> put(key, value.toString())
                }
            }
        }
        val root = buildJsonObject {
            put("eventName", JsonPrimitive(eventName))
            put("exact", JsonPrimitive(exact))
            put("payload", payloadObject)
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    private fun eventNameOf(paramsJson: String): String? {
        val element = runCatching { json.parseToJsonElement(paramsJson) }.getOrNull() as? JsonObject ?: return null
        return (element["eventName"] as? JsonPrimitive)?.content
    }

    private fun parseAlarmId(alarmId: String): Long? =
        alarmId.removePrefix(ALARM_ID_PREFIX).toLongOrNull()?.takeIf { alarmId.startsWith(ALARM_ID_PREFIX) }

    private companion object {
        const val MAX_ALARMS_PER_ENTRY = 20
        const val TYPE_CUSTOM_EVENT = "CUSTOM_EVENT"

        /** TriggerEntity.trigger_key の接頭辞（`TriggerRegistrar` の冪等性検査と衝突しない形式）。 */
        const val ALARM_KEY_PREFIX = "alarm:"

        /** JS へ返す ID の接頭辞。 */
        const val ALARM_ID_PREFIX = "trigger-"
    }
}
