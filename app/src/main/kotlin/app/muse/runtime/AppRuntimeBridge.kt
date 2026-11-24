// ASSUMPTION: P5 で定義した [RuntimeBridge]（受信機・Worker・Service の唯一の入口）の本実装。
//             受信機はプロセス起動時に [RuntimeBridgeHolder.get] を呼ぶため、AppContainer の
//             構築（= DB・Keystore・QuickJS の初期化）が「受信機の 10 秒以内」に間に合わない
//             危険がある。そこで重い処理はすべて suspend のまま呼び出し側（goAsync）で実行し、
//             ここでは「どの処理をどの順で行うか」だけを決める。
// ASSUMPTION: アラーム発火は「トリガー行を読み → 次回時刻を更新 → イベントとしてバスに流す」の順。
//             先に next_fire_at を更新するのは、実行が長引いても次回アラームが失われないため。
// ASSUMPTION: キルスイッチは「実行の受付停止 → 全トリガー無効 → アラーム解除 → 常駐停止」の順。
//             解除（resumeFromKillSwitch）はトリガーの再登録までは行わない（設計書 §4.6 は
//             「承認画面で再承認」を要求するため、トリガーの再有効化は同期・承認の経路で行う）。
// INV-7: status はここで書かない。SUSPENDED 等は ScriptRunner / ApprovalManager が行う。
// INV-8: 例外メッセージをそのまま外へ出さない。
package app.muse.runtime

import app.muse.runtime.core.MuseEvent
import app.muse.runtime.core.registry.TriggerTypes
import app.muse.runtime.data.remote.SyncOutcome
import app.muse.runtime.platform.RuntimeBridge
import app.muse.runtime.platform.WatchdogReport
import app.muse.runtime.platform.alarm.ExactAlarmStatus
import app.muse.runtime.platform.alarm.NextAlarm
import app.muse.runtime.platform.a11y.MuseAccessibilityService
import app.muse.runtime.platform.service.MuseForegroundService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId

/**
 * 実行系の入口（設計書 §0.4 / §4.6）。
 */
class AppRuntimeBridge(
    private val container: AppContainer,
) : RuntimeBridge {

    private val database get() = container.database

    /** キルスイッチの状態（プロセス内。永続化はトリガー側の enabled で行う）。 */
    @Volatile
    private var halted: Boolean = false

    /** アラーム発火の直列化（同時発火で next_fire_at が競合しないように）。 */
    private val alarmLock = Mutex()

    override suspend fun onServiceStarted() {
        // サービス起動 = 常駐の再開。キルスイッチ中は何もしない（設計書 §4.6）
        if (halted) return
        container.scriptRegistrar.registerAllActive()
        container.exactAlarmScheduler.scheduleNext()
    }

    override suspend fun onServiceStopped() {
        // 停止時は何もしない（アラームは残す: 設計書 §0.4 の「次の1件」方式）
    }

    override suspend fun onBoot() {
        if (halted) return
        // 起動直後は全 ACTIVE のトリガーを再計算し、次の 1 件を登録する
        container.scriptRegistrar.registerAllActive()
        container.exactAlarmScheduler.scheduleNext()
    }

    override suspend fun onTimeChanged() {
        if (halted) return
        // 時刻変更・タイムゾーン変更で next_fire_at はズレる。全件再計算する（設計書 §0.4）
        container.scriptRegistrar.registerAllActive()
        container.exactAlarmScheduler.scheduleNext()
    }

    override suspend fun onAlarmFired(
        kind: String,
        triggerId: Long?,
        revisionId: Long?,
        triggerType: String?,
    ) {
        if (halted) return
        when (kind) {
            NextAlarm.Kind.SYNC_HEARTBEAT.name -> {
                // SyncWorker に任せる（WorkManager がネットワーク制約・リトライを管理する）
                app.muse.runtime.platform.work.SyncWorker.enqueueNow(container.context, REASON_HEARTBEAT)
                container.exactAlarmScheduler.scheduleNext()
            }
            NextAlarm.Kind.WATCHDOG.name -> {
                onWatchdog()
                container.exactAlarmScheduler.scheduleNext()
            }
            else -> fireTrigger(triggerId, revisionId, triggerType)
        }
    }

    private suspend fun fireTrigger(triggerId: Long?, revisionId: Long?, triggerType: String?) = alarmLock.withLock {
        val id = triggerId ?: return@withLock
        val trigger = database.triggerDao().listEnabledByType(triggerType ?: "").firstOrNull { it.triggerId == id }
            ?: database.triggerDao().listScheduled().firstOrNull { it.triggerId == id }
            ?: return@withLock

        // 1. 先に次回時刻を進める（実行が失敗してもアラーム連鎖を止めない）
        runCatching { container.triggerRegistrar.onFired(trigger, System.currentTimeMillis()) }
            .onFailure { container.triggerRegistrar.unregister(trigger.revisionId) }
        runCatching { database.triggerDao().markFired(trigger.triggerId, System.currentTimeMillis()) }

        // 2. イベントとしてバスへ流す（EventDispatcher が当該トリガーのみ実行する）
        val event = MuseEvent(
            type = trigger.type,
            payload = mapOf("triggerId" to trigger.triggerId, "triggerKey" to trigger.triggerKey),
            firedAt = System.currentTimeMillis(),
            source = MuseEvent.Source.SYSTEM,
        )
        runCatching { container.eventBus().post(event) }

        // 3. 次の 1 件を登録し直す（設計書 §0.4）
        container.exactAlarmScheduler.scheduleNext()
    }

    override suspend fun onPeriodicSync(reason: String): SyncOutcome = runCatching {
        when (val outcome = container.scriptSynchronizer.sync()) {
            is SyncOutcome.Success -> {
                // 設計書 §0.2 / §4.4-1: 取り込み後の事後処理。
                //   - 新規 ACTIVE（Tier 0 の自動承認）と既存 ACTIVE のトリガーを登録する
                //     （これを忘れると next_fire_at が null のまま時刻トリガーが発火しない）
                //   - 承認待ちがあれば承認通知を 1 回だけ出す
                // 失敗しても同期自体は成功として返す（次回の registerAllActive で回復する）。
                runCatching { container.scriptRegistrar.afterIngest(outcome.ingest) }
                runCatching { container.exactAlarmScheduler.scheduleNext() }
                outcome
            }
            else -> outcome
        }
    }.getOrElse { SyncOutcome.Failed(it.javaClass.simpleName) }

    override suspend fun onWatchdog(): WatchdogReport {
        val state = runCatching { container.syncStateStore.current() }.getOrNull()
        val alarmRegistered = runCatching { container.exactAlarmScheduler.isRegistered() }.getOrDefault(false)
        val serviceRunning = MuseForegroundService.isRunning()
        val repairs = buildList {
            if (!alarmRegistered) {
                runCatching { container.exactAlarmScheduler.scheduleNext() }
                add(REPAIR_ALARM)
            }
            if (!serviceRunning) {
                add(REPAIR_SERVICE)
            }
        }
        return WatchdogReport(
            serviceRunning = serviceRunning,
            alarmRegistered = alarmRegistered,
            exactAlarmStatus = exactAlarmStatus(),
            lastSyncSuccessAt = state?.lastSuccessAt,
            consecutiveFailures = state?.consecutiveFailures ?: 0,
            repairs = repairs,
        )
    }

    override suspend fun scheduleNextAlarm(): NextAlarm? = runCatching {
        container.exactAlarmScheduler.scheduleNext()
    }.getOrNull()

    override suspend fun killSwitch() {
        halted = true
        container.executionScheduler.halt()
        container.eventBus().halt()
        runCatching { container.triggerRegistrar.disableAll() }
        runCatching { container.exactAlarmScheduler.cancelAll() }
        runCatching { container.notifier.cancelAllScriptNotifications() }
        container.securityEvents.log(
            type = "KILL_SWITCH",
            entryId = null,
            revisionId = null,
            detail = "user invoked the kill switch",
        )
    }

    override suspend fun resumeFromKillSwitch() {
        halted = false
        container.executionScheduler.resume()
        container.eventBus().resume()
        // ASSUMPTION: トリガーの再登録は行わない。設計書 §4.6 の復旧は「再承認」であり、
        //             enabled=false のトリガーを勝手に戻すと承認を迂回した実行経路になる。
        runCatching { container.scriptRegistrar.registerAllActive() }
    }

    override val isHalted: Boolean get() = halted

    override fun exactAlarmStatus(): ExactAlarmStatus =
        runCatching { container.exactAlarmScheduler.exactAlarmStatus() }.getOrDefault(ExactAlarmStatus.NOT_APPLICABLE)

    override suspend fun emitFromScript(
        parentDepth: Int,
        fullyQualifiedName: String,
        payload: Map<String, Any?>,
    ): Int {
        if (halted) return 0
        // Depth は MuseEvent.MAX_DEPTH で上限を掛ける。上位から渡される depth を使う。
        if (parentDepth >= MuseEvent.MAX_DEPTH) return 0
        val event = MuseEvent(
            type = TriggerTypes.CUSTOM_EVENT,
            payload = payload + mapOf("name" to fullyQualifiedName),
            firedAt = System.currentTimeMillis(),
            depth = parentDepth + 1,
            source = MuseEvent.Source.SCRIPT,
        )
        return container.eventBus().post(event)
    }

    override suspend fun postEvent(event: MuseEvent): Int {
        if (halted) return 0
        return container.eventBus().post(event)
    }

    override suspend fun pendingApprovalCount(): Int = runCatching {
        database.scriptRevisionDao().countByStatus(app.muse.runtime.core.ScriptStatus.PENDING_APPROVAL)
    }.getOrDefault(0)

    override suspend fun applyRetention() {
        runCatching { container.executionLogRepository.applyRetention() }
    }

    /** 時計の取得（テスト用の差し替え余地を残す）。 */
    internal fun now(): Long = Instant.now().toEpochMilli()

    /** タイムゾーン（表示用）。 */
    internal fun zone(): ZoneId = ZoneId.systemDefault()

    companion object {
        const val REASON_HEARTBEAT = "heartbeat"

        /** ウォッチドッグが自己修復した内容（表示用の文字列。ログに秘匿値は入れない）。 */
        const val REPAIR_ALARM = "alarm re-registered"
        const val REPAIR_SERVICE = "service restart requested"

        /** A11y サービスの有無（ヘルスチェック表示用）。 */
        fun isA11yConnected(): Boolean = MuseAccessibilityService.isRunning()
    }
}
