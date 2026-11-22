// ASSUMPTION: 設計書 §3.4 の alarm.* を実装する。
//   schedule: atMs は未来かつ現在+1年以内、同 entry 20 件まで。exact は既定 true。
//             内部実装は自アプリの CUSTOM_EVENT を指定時刻に発火する「自アプリ内アラーム」。
//   cancel / list: 自 entry のアラームのみ。
//   setClock: 標準時計アプリ（ACTION_SET_ALARM + EXTRA_SKIP_UI）。alarmId は取得できない。
// ASSUMPTION: アラームの永続化は [ScriptAlarmStore] に委譲する（P4 の TriggerRegistrar /
//             P5 の ExactAlarmScheduler が実装する）。ここでは登録・解除・一覧の境界だけを定義。
// ASSUMPTION: days は 1=日..7=土（§3.4 の注記。time.info の dayOfWeek とは基準が異なる）。
package app.muse.runtime.bridge.tier1

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.core.Tier
import app.muse.runtime.engine.ExecutionContext

/**
 * 自アプリ内アラームの登録先（P4/P5 が実装）。
 */
interface ScriptAlarmStore {
    /**
     * @return 登録されたアラーム id
     * @throws app.muse.runtime.bridge.MuseException 上限超過・権限不足
     */
    suspend fun schedule(ctx: ExecutionContext, atMs: Long, eventName: String, payload: Map<String, Any?>, exact: Boolean): String

    suspend fun cancel(ctx: ExecutionContext, alarmId: String): Boolean

    suspend fun list(ctx: ExecutionContext): List<ScriptAlarmInfo>
}

/** `alarm.list` の 1 要素。 */
data class ScriptAlarmInfo(
    val alarmId: String,
    val atMs: Long,
    val eventName: String,
)

/**
 * alarm.* （設計書 §3.4、Tier 1）。
 */
object AlarmApi {

    private const val MAX_ALARMS_PER_ENTRY = 20
    private const val ONE_YEAR_MILLIS = 365L * 24 * 60 * 60 * 1000
    private const val MAX_EVENT_NAME = 64

    fun descriptors(
        context: Context,
        store: ScriptAlarmStore,
        clock: () -> Long = System::currentTimeMillis,
    ): List<ApiDescriptor> {
        val app = context.applicationContext
        return listOf(
            ApiDescriptor(
                apiId = "alarm.schedule",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(
                    listOf(
                        ArgSpec("options", ArgType.OBJECT),
                    ),
                ),
                rateLimit = null,
                androidPermissions = setOf(android.Manifest.permission.SCHEDULE_EXACT_ALARM),
                handler = { ctx, args ->
                    val options = JsArgs.Reader(args).objectMap(0, "options")
                        ?: throw MuseError.invalidArg("options is required")
                    val atMs = JsArgs.toLongOrNull(options["atMs"])
                        ?: throw MuseError.invalidArg("atMs is required and must be an integer")
                    val now = clock()
                    if (atMs <= now || atMs > now + ONE_YEAR_MILLIS) {
                        throw MuseError.invalidArg("atMs must be in the future and within one year")
                    }
                    val eventName = (options["eventName"] as? String)
                        ?: throw MuseError.invalidArg("eventName is required")
                    if (eventName.length > MAX_EVENT_NAME) throw MuseError.invalidArg("eventName is too long")
                    if (!eventName.matches(Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*$"))) {
                        throw MuseError.invalidArg("invalid eventName")
                    }
                    val payload = when (val raw = options["payload"]) {
                        null -> emptyMap()
                        is Map<*, *> -> @Suppress("UNCHECKED_CAST") (raw as Map<String, Any?>)
                        else -> throw MuseError.invalidArg("payload must be an object")
                    }
                    val exact = when (val raw = options["exact"]) {
                        null -> true
                        is Boolean -> raw
                        else -> throw MuseError.invalidArg("exact must be a boolean")
                    }
                    if (exact && !canScheduleExact(app)) {
                        throw MuseError.osRestricted("exact alarms are not permitted")
                    }
                    val id = store.schedule(ctx, atMs, eventName, payload, exact)
                    mapOf("alarmId" to id)
                },
            ),
            ApiDescriptor(
                apiId = "alarm.cancel",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(listOf(ArgSpec("alarmId", ArgType.STRING, maxChars = 128))),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { ctx, args ->
                    val id = JsArgs.Reader(args).string(0, "alarmId", maxChars = 128) ?: ""
                    if (id.isEmpty()) throw MuseError.invalidArg("alarmId is required")
                    store.cancel(ctx, id)
                },
            ),
            ApiDescriptor(
                apiId = "alarm.list",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { ctx, _ ->
                    store.list(ctx)
                        .take(MAX_ALARMS_PER_ENTRY)
                        .map { mapOf("alarmId" to it.alarmId, "atMs" to it.atMs, "eventName" to it.eventName) }
                },
            ),
            ApiDescriptor(
                apiId = "alarm.setClock",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(
                    listOf(
                        ArgSpec("options", ArgType.OBJECT),
                    ),
                ),
                rateLimit = null,
                androidPermissions = setOf(android.Manifest.permission.SET_ALARM),
                handler = { _, args ->
                    val options = JsArgs.Reader(args).objectMap(0, "options")
                        ?: throw MuseError.invalidArg("options is required")
                    val hour = JsArgs.toIntOrNull(options["hour"])
                        ?: throw MuseError.invalidArg("hour is required")
                    val minute = JsArgs.toIntOrNull(options["minute"])
                        ?: throw MuseError.invalidArg("minute is required")
                    if (hour !in 0..23) throw MuseError.invalidArg("hour is out of range")
                    if (minute !in 0..59) throw MuseError.invalidArg("minute is out of range")
                    val label = when (val raw = options["label"]) {
                        null -> null
                        is String -> raw.also { if (it.length > 64) throw MuseError.invalidArg("label is too long") }
                        else -> throw MuseError.invalidArg("label must be a string")
                    }
                    val days = when (val raw = options["days"]) {
                        null -> emptyList()
                        is List<*> -> raw.map { item ->
                            val day = JsArgs.toIntOrNull(item) ?: throw MuseError.invalidArg("days must be integers")
                            if (day !in 1..7) throw MuseError.invalidArg("days must be 1..7 (1=Sunday)")
                            day
                        }
                        else -> throw MuseError.invalidArg("days must be an array")
                    }
                    setClock(app, hour, minute, label, days)
                    mapOf("requested" to true)
                },
            ),
        )
    }

    /** 正確なアラームの可否（SCHEDULE_EXACT_ALARM はユーザー許可制）。 */
    fun canScheduleExact(context: Context): Boolean {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return manager.canScheduleExactAlarms()
    }

    /** 標準時計アプリへのアラーム設定。 */
    private fun setClock(context: Context, hour: Int, minute: Int, label: String?, days: List<Int>) {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (label != null) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            if (days.isNotEmpty()) {
                // ACTION_SET_ALARM の EXTRA_DAYS は曜日ごとの繰り返し指定（1=日曜）
                putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
            }
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pending = PendingIntent.getActivity(
            context,
            intent.hashCode() and 0x7FFF,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // ACTION_SET_ALARM はアクティビティ起動が正しい経路（時刻計アプリ実装依存）。
        // バックグラウンドからの起動制限に掛かる場合は E_OS_RESTRICTED として扱う（設計書 §3.4）。
        runCatching {
            context.startActivity(intent)
        }.onFailure { t ->
            val pendingResult = runCatching { pending.send() }
            if (pendingResult.isFailure) {
                throw if (t is android.content.ActivityNotFoundException) {
                    MuseError.unavailable("clock app is not available")
                } else {
                    MuseError.osRestricted("activity start restricted")
                }
            }
        }
    }

    /** `alarm.schedule` の上限（テスト・表示用）。 */
    const val ALARM_LIMIT = MAX_ALARMS_PER_ENTRY
}
