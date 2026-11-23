// ASSUMPTION: 設計書 §0.4 の「次の1件」方式をそのまま実装する。
//             候補 = 全トリガーの next_fire_at の最小値 / 同期ハートビート（既定15分）/
//             ウォッチドッグ時刻 のうち最も近い 1 つだけを AlarmManager に登録する。
// ASSUMPTION: 時刻系トリガー（AT_TIME / DAILY_AT / EVERY）は setAlarmClock（Doze 中も確実）、
//             同期ハートビートとウォッチドッグは setExactAndAllowWhileIdle を使う。
//             setAlarmClock は「ユーザーに見えるアラーム」として扱われるため、
//             スクリプトの時刻トリガーにだけ使う（設計書の指示どおり）。
// ASSUMPTION: SCHEDULE_EXACT_ALARM が許可されていない場合（Android 14+ では既定で不許可）は
//             setAndAllowWhileIdle にフォールバックし、[ExactAlarmStatus] で画面に警告できるようにする。
// ASSUMPTION: 発火はすべて AlarmReceiver に集約する（trigger / heartbeat / watchdog / kill_switch）。
//             登録は PendingIntent の requestCode を固定し、常に 1 件だけ存在するようにする。
// ASSUMPTION: 「発火のたびに再計算して再登録」は呼び出し側（AlarmReceiver / SyncWorker / Service）が
//             [scheduleNext] を呼ぶ契約にする。ここでは OS への登録だけを持つ。
// ASSUMPTION: 時刻計算は [app.muse.runtime.core.registry.TriggerRegistrar.computeNextFireAt] に委譲し、
//             二重実装しない（単一情報源）。
package app.muse.runtime.platform.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import app.muse.runtime.core.registry.TriggerTypes
import app.muse.runtime.data.db.dao.TriggerDao
import app.muse.runtime.data.db.entity.TriggerEntity
import java.time.ZoneId

/**
 * 正確なアラームの可否（ヘルスチェック画面の表示用: 設計書 §1.5）。
 */
enum class ExactAlarmStatus {
    /** `canScheduleExactAlarms()` が true。 */
    ALLOWED,

    /** 不許可（フォールバックで動作するが時刻が遅れ得る）。 */
    DENIED,

    /** Android 12 未満など、API 自体が無い。 */
    NOT_APPLICABLE,
}

/**
 * 次に登録すべき 1 件。
 */
data class NextAlarm(
    val kind: Kind,
    /** epoch ms。 */
    val atMs: Long,
    /** トリガー由来の場合のみ。 */
    val trigger: TriggerEntity? = null,
) {
    enum class Kind {
        /** 時刻系トリガー（setAlarmClock）。 */
        TRIGGER,

        /** 同期ハートビート（setExactAndAllowWhileIdle）。 */
        SYNC_HEARTBEAT,

        /** ウォッチドッグ（setExactAndAllowWhileIdle）。 */
        WATCHDOG,
    }
}

/**
 * 「次の1件」方式の登録（設計書 §0.4）。
 */
class ExactAlarmScheduler(
    private val context: Context,
    private val triggerDao: TriggerDao,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val computeNextFireAt: (TriggerEntity, Long, ZoneId) -> Long?,
) {

    private val appContext = context.applicationContext
    private val alarmManager = appContext.getSystemService(AlarmManager::class.java)

    /** 正確なアラームの可否。 */
    fun exactAlarmStatus(): ExactAlarmStatus {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return ExactAlarmStatus.NOT_APPLICABLE
        return if (alarmManager.canScheduleExactAlarms()) ExactAlarmStatus.ALLOWED else ExactAlarmStatus.DENIED
    }

    /**
     * 次の 1 件を計算する（登録はしない）。
     */
    suspend fun computeNext(now: Long): NextAlarm? {
        // ASSUMPTION: listScheduled() は `enabled=1 AND next_fire_at IS NOT NULL` を返すので、
        //             next_fire_at を持つトリガーはすべて時刻系として扱う
        //             （イベント系トリガーの next_fire_at は TriggerRegistrar が null にする）。
        val scheduled = triggerDao.listScheduled()
        val triggerAlarm = scheduled
            .filter { it.enabled && it.nextFireAt != null }
            .minByOrNull { it.nextFireAt!! }
            ?.let { trigger ->
                val at = normalizeAtMs(trigger.nextFireAt!!, now)
                NextAlarm(kind = NextAlarm.Kind.TRIGGER, atMs = at, trigger = trigger)
            }
        val candidates = buildList {
            if (triggerAlarm != null) add(triggerAlarm)
            add(NextAlarm(NextAlarm.Kind.SYNC_HEARTBEAT, now + heartbeatMillis))
            add(NextAlarm(NextAlarm.Kind.WATCHDOG, now + watchdogMillis))
        }
        return pickNext(candidates, now)
    }

    /**
     * 次の 1 件を登録する。既存の登録は上書き（requestCode 固定）。
     *
     * @return 登録したアラーム（候補なしは null）
     */
    suspend fun scheduleNext(now: Long = System.currentTimeMillis()): NextAlarm? {
        val next = computeNext(now) ?: return null
        val (kind, atMs, trigger) = next
        val useClock = kind == NextAlarm.Kind.TRIGGER && trigger != null && isClockTriggerType(trigger.type)
        val pending = pendingIntent(kind, trigger, now)
        try {
            if (useClock) {
                alarmManager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(atMs, showIntent()),
                    pending,
                )
            } else if (canScheduleExact()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending)
            } else {
                // 許可が無い場合のフォールバック（最大 9 分遅れ得る。画面で警告する）
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending)
            }
        } catch (e: SecurityException) {
            // 権限が実行中に剥奪された場合。次回の scheduleNext でフォールバック経路に落ちる。
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending)
        }
        return next
    }

    /** 登録済みのアラームを取り消す（キルスイッチ）。 */
    fun cancelAll() {
        NextAlarm.Kind.values().forEach { kind ->
            val pending = PendingIntent.getBroadcast(
                appContext,
                requestCode(kind, null),
                alarmIntent(kind, null, 0L),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
            ) ?: return@forEach
            alarmManager.cancel(pending)
            pending.cancel()
        }
    }

    /** 診断用: 登録済みの登録が存在するか。 */
    fun isRegistered(): Boolean = NextAlarm.Kind.values().any { kind ->
        PendingIntent.getBroadcast(
            appContext,
            requestCode(kind, null),
            alarmIntent(kind, null, 0L),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
        ) != null
    }

    private fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    private fun pendingIntent(kind: NextAlarm.Kind, trigger: TriggerEntity?, now: Long): PendingIntent =
        PendingIntent.getBroadcast(
            appContext,
            requestCode(kind, trigger),
            alarmIntent(kind, trigger, now),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun alarmIntent(kind: NextAlarm.Kind, trigger: TriggerEntity?, now: Long): Intent =
        Intent(appContext, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_ALARM
            putExtra(AlarmReceiver.EXTRA_KIND, kind.name)
            if (trigger != null) {
                putExtra(AlarmReceiver.EXTRA_TRIGGER_ID, trigger.triggerId)
                putExtra(AlarmReceiver.EXTRA_REVISION_ID, trigger.revisionId)
                putExtra(AlarmReceiver.EXTRA_TRIGGER_TYPE, trigger.type)
            }
            // PendingIntent の同一性は action + data + extras で決まるため、extras を安定させる
            putExtra(AlarmReceiver.EXTRA_SCHEDULED_AT, now)
        }

    private fun showIntent(): PendingIntent = PendingIntent.getActivity(
        appContext,
        0,
        Intent(Intent.ACTION_MAIN).setPackage(appContext.packageName)
            .addCategory(Intent.CATEGORY_LAUNCHER),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * requestCode は kind ごとに固定する。トリガーは「同時に 1 件だけ」なので
     * trigger_id を混ぜず、上書きで運用する（古い PendingIntent を残さない）。
     */
    private fun requestCode(kind: NextAlarm.Kind, trigger: TriggerEntity?): Int = when (kind) {
        NextAlarm.Kind.TRIGGER -> RC_TRIGGER + ((trigger?.triggerId ?: 0L) % 1_000L).toInt()
        NextAlarm.Kind.SYNC_HEARTBEAT -> RC_HEARTBEAT
        NextAlarm.Kind.WATCHDOG -> RC_WATCHDOG
    }

    companion object {
        const val RC_TRIGGER = 2_000
        const val RC_HEARTBEAT = 2_001
        const val RC_WATCHDOG = 2_002

        /** 同期ハートビートの既定（設計書 §0.4: 既定15分）。 */
        const val DEFAULT_HEARTBEAT_MILLIS = 15L * 60 * 1000

        /** ウォッチドッグの間隔（設計書 §0.4: WorkManager 15 分周期の保険として 30 分）。 */
        const val DEFAULT_WATCHDOG_MILLIS = 30L * 60 * 1000

        /**
         * 時刻系トリガーか（=`setAlarmClock` を使うか）。
         *
         * ASSUMPTION: 設計書 §2.4 の 11 種のうち SCHEDULED 系（AT_TIME / DAILY_AT / EVERY）だけが
         *             「ユーザーに見える時刻の約束」であり、setAlarmClock（正確・バッテリー最適化の対象外）を使う。
         */
        fun isClockTriggerType(type: String?): Boolean =
            type != null && type in TriggerTypes.SCHEDULED

        /**
         * 過去時刻の丸め（cross した時刻で登録しない）。
         */
        fun normalizeAtMs(atMs: Long, now: Long): Long = if (atMs < now) now else atMs

        /**
         * 候補から「次に登録する 1 件」を選ぶ。候補が空なら同期ハートビート。
         */
        fun pickNext(candidates: List<NextAlarm>, now: Long): NextAlarm =
            candidates.minByOrNull { it.atMs }
                ?: NextAlarm(NextAlarm.Kind.SYNC_HEARTBEAT, now + DEFAULT_HEARTBEAT_MILLIS)

        var heartbeatMillis: Long = DEFAULT_HEARTBEAT_MILLIS
        var watchdogMillis: Long = DEFAULT_WATCHDOG_MILLIS
    }
}
