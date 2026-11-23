// ASSUMPTION: 設計書 §0.4 のウォッチドッグ。WorkManager 15 分周期で
//             (1) サービス生存 (2) アラーム登録有無 (3) 直近同期の成否 を検査し自己修復する。
//             主役はアラームで、WorkManager は保険（Doze 中は遅延し得る）。
// ASSUMPTION: 自己修復は「サービス起動」「次回アラーム再登録」「同期の再要求」の 3 つだけで、
//             状態遷移（status）には触れない（INV-7）。
// ASSUMPTION: 修復した内容は [WatchdogReport.repairs] に積み、セキュリティ通知は出さない
//             （静かな自己修復。異常が続く場合のみ P6 のヘルスチェック画面で見せる）。
// INV-8: ログに URL・本文・シークレットを出さない。
package app.muse.runtime.platform.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.muse.runtime.platform.alarm.ExactAlarmStatus
import app.muse.runtime.platform.RuntimeBridgeHolder
import app.muse.runtime.platform.service.MuseForegroundService
import java.util.concurrent.TimeUnit

/**
 * 生存監視と自己修復（設計書 §0.4）。
 */
class WatchdogWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val bridge = RuntimeBridgeHolder.get()
        val report = runCatching { bridge.onWatchdog() }.getOrNull() ?: return Result.success()

        if (!report.serviceRunning) {
            MuseForegroundService.start(applicationContext)
        }
        if (!report.alarmRegistered) {
            bridge.scheduleNextAlarm()
        }
        if (report.consecutiveFailures >= STALE_SYNC_FAILURES &&
            report.exactAlarmStatus != ExactAlarmStatus.NOT_APPLICABLE
        ) {
            // 同期が連続で失敗している場合は、早めに再試行する（アラームの次回時刻を待たない）
            SyncWorker.enqueueNow(applicationContext, reason = "watchdog")
        }
        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "muse-watchdog"
        const val PERIOD_MINUTES = 15L
        const val STALE_SYNC_FAILURES = 3

        fun enqueuePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<WatchdogWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                .setConstraints(Constraints.NONE)
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        /** キルスイッチ用（設計書 §4.6）。 */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME)
        }

        const val TAG = "muse-watchdog"
    }
}
