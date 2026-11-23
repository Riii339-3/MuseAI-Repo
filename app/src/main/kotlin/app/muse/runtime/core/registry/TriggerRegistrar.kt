// ASSUMPTION: 設計書 §0.2 の「@SubscribeEvent = triggers テーブル」と §4.4-5 の
//             「ACTIVE 化と同一トランザクションで TriggerRegistrar.register」を満たす。
//             ここでは OS へのアラーム登録は行わない（P5 の ExactAlarmScheduler が
//             `next_fire_at` を見て「次に近い1件」を登録する設計のため）。P4 の TriggerRegistrar は
//             「DB 上のトリガーの整合（有効化・次回時刻の計算・解除）」だけを担う。
// ASSUMPTION: 時刻系トリガーの `next_fire_at` 計算はここで行う（AT_TIME / DAILY_AT / EVERY）。
//             それ以外のイベント系は next_fire_at = null。計算は端末タイムゾーン（設計書 §2.4 の
//             `time (HH:mm)`）に従う。
// ASSUMPTION: `EVERY` の最短間隔は 15 分（設計書 §2.4）。`DAILY_AT` の days は 1=月曜..7=日曜
//             （ISO-8601）として解釈する。
// ASSUMPTION: 発火済みトリガーの次回時刻を進めるのは [onFired]（EventDispatcher / Scheduler が呼ぶ）。
//             失敗しても例外にせず false を返す（実行は既に完了しているため）。
// INV-7: status は変更しない。トリガー行の enabled / next_fire_at だけを更新する。
package app.muse.runtime.core.registry

import app.muse.runtime.data.db.dao.TriggerDao
import app.muse.runtime.data.db.entity.TriggerEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * トリガー種別（設計書 §2.4）。
 */
object TriggerTypes {
    const val MANUAL = "MANUAL"
    const val ON_BOOT = "ON_BOOT"
    const val ON_SYNC_DONE = "ON_SYNC_DONE"
    const val AT_TIME = "AT_TIME"
    const val DAILY_AT = "DAILY_AT"
    const val EVERY = "EVERY"
    const val BATTERY = "BATTERY"
    const val NETWORK_CHANGED = "NETWORK_CHANGED"
    const val SCREEN = "SCREEN"
    const val CUSTOM_EVENT = "CUSTOM_EVENT"
    const val APP_FOREGROUND = "APP_FOREGROUND"

    /** 時刻系（`next_fire_at` を持つ）。 */
    val SCHEDULED: Set<String> = setOf(AT_TIME, DAILY_AT, EVERY)

    /** 連打防止の最短間隔（EVERY は 15 分: 設計書 §2.4）。 */
    const val MIN_EVERY_INTERVAL_MS = 15L * 60 * 1000
}

/**
 * トリガーの登録（設計書 §0.2 / §4.4-5）。
 */
interface TriggerRegistrar {
    /**
     * リビジョンの承認時に呼ぶ（ApprovalManager のトランザクション内から呼べる契約）。
     *
     * - 現在時刻が未来の `next_fire_at` を再計算する（承認前は null のため）。
     * - シートの enabled=false を維持する（承認と有効化は別。§2.5-4）。
     *
     * @return 登録（有効化）したトリガー数
     */
    suspend fun register(revisionId: Long, now: Long = System.currentTimeMillis()): Int

    /**
     * リビジョンの解除（REVOKED / SUPERSEDED / TOMBSTONED）。全トリガーを無効化する。
     *
     * @return 無効化したトリガー数
     */
    suspend fun unregister(revisionId: Long): Int

    /**
     * 発火後の次回時刻更新（時刻系のみ）。
     */
    suspend fun onFired(trigger: TriggerEntity, firedAt: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean

    /** 全トリガーを無効化する（キルスイッチ: 設計書 §4.6）。 */
    suspend fun disableAll(): Int
}

/**
 * 標準実装。
 */
class DefaultTriggerRegistrar(
    private val triggerDao: TriggerDao,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : TriggerRegistrar {

    /** 再計算の直列化（同時に sync と承認が走った場合の next_fire_at 競合を防ぐ）。 */
    private val lock = Mutex()

    override suspend fun register(revisionId: Long, now: Long): Int {
        val triggers = triggerDao.listByRevision(revisionId)
        if (triggers.isEmpty()) return 0
        return lock.withLock {
            var registered = 0
            triggers.forEach { trigger ->
                if (!trigger.enabled) {
                    // シートで無効: 承認は維持するが実行しない（§2.5-4）
                    triggerDao.setNextFireAt(trigger.triggerId, null)
                    return@forEach
                }
                if (trigger.type in TriggerTypes.SCHEDULED) {
                    val next = computeNextFireAt(trigger, now, zone())
                    triggerDao.setNextFireAt(trigger.triggerId, next)
                } else if (trigger.nextFireAt != null) {
                    // イベント系は next_fire_at を使わない。既に null 以外が入っていれば
                    // 壊れた行なので明示的に消す（冪等）。
                    triggerDao.setNextFireAt(trigger.triggerId, null)
                }
                registered++
            }
            registered
        }
    }

    override suspend fun unregister(revisionId: Long): Int {
        lock.withLock {
            val triggers = triggerDao.listByRevision(revisionId)
            triggers.forEach { trigger -> triggerDao.setEnabled(trigger.triggerId, false) }
            return triggers.size
        }
    }

    override suspend fun onFired(trigger: TriggerEntity, firedAt: Long, zone: ZoneId): Boolean = runCatching {
        if (trigger.type !in TriggerTypes.SCHEDULED) return true
        val next = when (trigger.type) {
            TriggerTypes.AT_TIME -> null // 1 回だけ
            else -> computeNextFireAt(trigger, firedAt + 1, zone)
        }
        triggerDao.setNextFireAt(trigger.triggerId, next)
        true
    }.getOrDefault(false)

    override suspend fun disableAll(): Int = triggerDao.disableAll()

    /**
     * 次回発火時刻の計算（設計書 §2.4）。
     *
     * @return 計算できない（パラメータ不正）場合は null（無効化はしない。発見は診断画面で行う）
     */
    fun computeNextFireAt(trigger: TriggerEntity, now: Long, zone: ZoneId): Long? {
        val params = ParamsCodec.parse(trigger.paramsJson)
        return when (trigger.type) {
            TriggerTypes.AT_TIME -> {
                val at = params.long("atMs")
                    ?: params.string("atIso")?.let { iso -> runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull() }
                at?.takeIf { it > now }
            }

            TriggerTypes.EVERY -> {
                val interval = params.long("intervalMs") ?: return null
                val effective = maxOf(interval, TriggerTypes.MIN_EVERY_INTERVAL_MS)
                now + effective
            }

            TriggerTypes.DAILY_AT -> {
                val time = params.string("time")?.let { raw ->
                    runCatching { LocalTime.parse(raw) }.getOrNull()
                } ?: return null
                val days = params.longList("days").orEmpty()
                    .mapNotNull { it.toIntOrNull() }
                    .filter { it in 1..7 }
                    .map { DayOfWeek.of(it) }
                    .toSet()
                val start = Instant.ofEpochMilli(now).atZone(zone)
                // 今日を含めて最大 8 日先まで走査する（days が空なら毎日）
                (0..8).forEach { offset ->
                    val date = start.toLocalDate().plusDays(offset.toLong())
                    if (days.isNotEmpty() && date.dayOfWeek !in days) return@forEach
                    val candidate = date.atTime(time).atZone(zone)
                    if (candidate.toInstant().toEpochMilli() > now) return candidate.toInstant().toEpochMilli()
                }
                null
            }

            else -> null
        }
    }

    /**
     * トリガーの params_json（`{ "atMs": ..., "time": "..." }`）の読み出し。
     *
     * 壊れた JSON は空として扱う（fail-safe: 実行しない側に倒す）。
     */
    private object ParamsCodec {
        fun parse(json: String?): Params {
            if (json.isNullOrBlank()) return Params(emptyMap())
            val node = runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(json) as? JsonObject
            }.getOrNull() ?: return Params(emptyMap())
            val map = node.mapValues { (_, value) ->
                when (value) {
                    is JsonPrimitive -> value.longOrNull ?: if (value.isString) value.content else null
                    is JsonArray -> value.mapNotNull { item ->
                        (item as? JsonPrimitive)?.let { primitive ->
                            primitive.longOrNull ?: if (primitive.isString) primitive.content else null
                        }
                    }
                    else -> null
                }
            }
            return Params(map)
        }
    }

    /** 型付きの読み出し（数値と文字列の混在に耐える）。 */
    private class Params(private val values: Map<String, Any?>) {
        fun long(key: String): Long? = when (val v = values[key]) {
            is Long -> v
            is String -> v.toLongOrNull()
            else -> null
        }

        fun string(key: String): String? = values[key] as? String

        fun longList(key: String): List<String>? = (values[key] as? List<*>)?.mapNotNull { it?.toString() }
    }
}
