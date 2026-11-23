// ASSUMPTION: 設計書 §0.4 の同期は「アラーム（主役）＋ WorkManager（保険）」の二系統。
//             SyncWorker は WorkManager による周期実行と、「今すぐ同期」の手動実行の両方を受ける。
//             - 周期: 15 分（最小許可値）。ユーザー設定の同期間隔はアプリ内で間引く
//               （[shouldRunNow] で判定）。WorkManager の最小周期は 15 分のため。
//             - 制約: ネットワーク接続あり。バッテリー制約は付けない（同期は軽量で、
//               電池切れ間近でも承認待ち通知は届くべき）。
// ASSUMPTION: リトライは WorkManager の Result.retry() に任せ、指数バックオフを設定する。
//             ただし永続的な破棄（署名不一致等）は再試行しない（同期の意味がないため）。
// ASSUMPTION: 同期後に必ず「次回アラームの再登録」と「保持期間の適用」を行う。
// ASSUMPTION: UniqueWork 名は 1 つだけ（多重実行防止）。既存を KEEP する。
// INV-8: 失敗時の出力に URL・本文を出さない（SyncOutcome の kind のみ）。
package app.muse.runtime.platform.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.muse.runtime.data.remote.SyncOutcome
import app.muse.runtime.platform.RuntimeBridgeHolder
import java.util.concurrent.TimeUnit

/**
 * 同期の実行（設計書 §0.4 / §2.5）。
 */
class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val bridge = RuntimeBridgeHolder.get()
        val reason = inputData.getString(KEY_REASON) ?: REASON_PERIODIC
        return when (val outcome = bridge.onPeriodicSync(reason)) {
            is SyncOutcome.Success -> {
                runCatching { bridge.scheduleNextAlarm() }
                runCatching { bridge.applyRetention() }
                Result.success(workDataOf(OUTPUT_ADDED to outcome.ingest.added))
            }
            is SyncOutcome.Skipped -> Result.success(workDataOf(OUTPUT_SKIPPED to outcome.reason))
            is SyncOutcome.Failed -> {
                // 通信・サーバ側の一時障害はリトライ（指数バックオフ）
                if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
            }
            is SyncOutcome.Discarded -> {
                // 署名不一致・JSON 不正は再試行しても同じ結果になる（同期の中止）
                Result.failure(workDataOf(OUTPUT_DISCARDED to outcome.reason))
            }
        }
    }

    companion object {
        const val UNIQUE_PERIODIC_NAME = "muse-sync-periodic"
        const val UNIQUE_MANUAL_NAME = "muse-sync-manual"
        const val KEY_REASON = "reason"
        const val OUTPUT_ADDED = "added"
        const val OUTPUT_SKIPPED = "skipped"
        const val OUTPUT_DISCARDED = "discarded"

        const val REASON_PERIODIC = "periodic"
        const val REASON_MANUAL = "manual"
        const val REASON_ALARM = "alarm"

        const val PERIOD_MINUTES = 15L
        const val MAX_RETRIES = 3

        /** 周期実行を登録する（既存は置き換えない）。 */
        fun enqueuePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIOD_MINUTES, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_REASON to REASON_PERIODIC))
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        /** 手動・アラーム起点の即時同期。 */
        fun enqueueNow(context: Context, reason: String = REASON_MANUAL) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_REASON to reason))
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_MANUAL_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

        /** キルスイッチ用（設計書 §4.6）。周期・即時の両方を取り消す。 */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).apply {
                cancelUniqueWork(UNIQUE_PERIODIC_NAME)
                cancelUniqueWork(UNIQUE_MANUAL_NAME)
            }
        }

        const val TAG = "muse-sync"
    }
}
