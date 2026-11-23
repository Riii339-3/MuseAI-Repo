// ASSUMPTION: 受信機・ワーカー・サービスが共通で必要とする「起動時の整備」を 1 か所にまとめる。
//             具体的には次の順で実行する（設計書 §0.4 の生存アーキテクチャ）:
//               1. 動的レシーバ・常駐通知はサービスが持つ（サービス起動で足りる）
//               2. 次回アラームの登録（[RuntimeBridge.scheduleNextAlarm]）
//               3. 周期ジョブの登録（SyncWorker / WatchdogWorker、既存は KEEP）
// ASSUMPTION: 受信機・ワーカーから呼ぶので、失敗しても例外を投げない（OS からプロセスを落とさない）。
// ASSUMPTION: この関数は冪等（何度呼んでも同じ状態になる）。WorkManager の KEEP と
//             「次の1件」方式のアラーム登録の上書きで実現する。
// INV-8: ここからログに秘匿値を出さない。
package app.muse.runtime.platform

import android.content.Context
import android.util.Log
import app.muse.runtime.platform.service.MuseForegroundService
import app.muse.runtime.platform.work.SyncWorker
import app.muse.runtime.platform.work.WatchdogWorker

/**
 * 起動時の整備（設計書 §0.4）。
 */
object RuntimeLifecycle {

    private const val TAG = "MuseLifecycle"

    /**
     * 常駐の整備。冪等。
     *
     * @param startService サービスも起動するか（受信機・初回起動では true）
     */
    suspend fun ensureRunning(context: Context, startService: Boolean = true) {
        val bridge = runCatching { RuntimeBridgeHolder.get() }.getOrNull()
        if (bridge == null || bridge === UninitializedRuntime) {
            Log.i(TAG, "runtime is not initialized; skipping ensureRunning")
            return
        }
        if (startService) {
            MuseForegroundService.start(context)
        }
        runCatching { bridge.scheduleNextAlarm() }
            .onFailure { Log.w(TAG, "scheduleNextAlarm failed: ${it.javaClass.simpleName}") }
        runCatching { SyncWorker.enqueuePeriodic(context.applicationContext) }
            .onFailure { Log.w(TAG, "enqueuePeriodic(sync) failed: ${it.javaClass.simpleName}") }
        runCatching { WatchdogWorker.enqueuePeriodic(context.applicationContext) }
            .onFailure { Log.w(TAG, "enqueuePeriodic(watchdog) failed: ${it.javaClass.simpleName}") }
    }

    /**
     * すべて止める（設計書 §4.6 のキルスイッチ）。
     *
     * - 実行系の受付停止・トリガー解除・アラーム取消・常駐サービス停止。
     * - 同期の周期ジョブも止める（止めたままにしないため、解除時は [ensureRunning] を呼ぶ）。
     */
    suspend fun haltAll(context: Context, scheduledAlarmCanceller: (() -> Unit)? = null) {
        val bridge = runCatching { RuntimeBridgeHolder.get() }.getOrNull()
        runCatching { bridge?.killSwitch() }
        runCatching { scheduledAlarmCanceller?.invoke() }
        runCatching { SyncWorker.cancel(context.applicationContext) }
        runCatching { WatchdogWorker.cancel(context.applicationContext) }
        MuseForegroundService.stop(context)
    }

    /**
     * 解除（設定画面・承認画面からの明示操作）。設計書 §4.6 の「復旧」。
     */
    suspend fun resume(context: Context) {
        val bridge = RuntimeBridgeHolder.get()
        runCatching { bridge.resumeFromKillSwitch() }
        ensureRunning(context, startService = true)
    }
}
