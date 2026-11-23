// ASSUMPTION: 設計書 §0.4 のとおり foregroundServiceType=specialUse の常駐サービス。
//             - 常駐通知は IMPORTANCE_LOW（Notifier）。
//             - EventBus と動的レシーバ（画面 ON/OFF・電池・ネットワーク）を保持する。
//             - スクリプト実行中のみ PARTIAL_WAKE_LOCK（最長 60 秒）。
// ASSUMPTION: 「実行中のみ WakeLock」はこのサービスが [acquireExecutionWakeLock] /
//             [releaseExecutionWakeLock] を提供し、実行系（P6 の AppContainer / ExecutionScheduler の
//             呼び出し側）が囲む契約にする。サービス自身は実行を開始しない。
// ASSUMPTION: 通知の「全停止」アクションは AlarmReceiver.ACTION_KILL_SWITCH に飛ぶ（設計書 §4.6）。
// ASSUMPTION: Service の再生成（START_STICKY）では RuntimeBridgeHolder から AppContainer を引き直す。
//             onCreate で動的レシーバを登録し、onDestroy で必ず解除する。
// ASSUMPTION: Android 14+ では specialUse の manifest 宣言に PROPERTY_SPECIAL_USE_FGS_SUBTYPE が必須。
// ASSUMPTION: POST_NOTIFICATIONS が不許可でも startForeground は例外にならない（通知は出ない）。
//             通知が出ないことはヘルスチェック画面で警告する（P6）。
// INV-8: 常駐通知にコード・URL・画面テキストを出さない。
package app.muse.runtime.platform.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import app.muse.runtime.platform.RuntimeBridgeHolder
import app.muse.runtime.platform.notification.Notifier
import app.muse.runtime.platform.receiver.SystemEventReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 常駐サービス（設計書 §0.4）。
 */
class MuseForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val wakeLockHeld = AtomicBoolean(false)

    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var notifier: Notifier
    private var systemEvents: SystemEventReceiver? = null

    override fun onCreate() {
        super.onCreate()
        alive = true
        notifier = Notifier(this)
        startForegroundInternal()
        systemEvents = SystemEventReceiver(
            context = this,
            scope = scope,
            onEvent = { event -> RuntimeBridgeHolder.get().postEvent(event) },
        ).also { it.register() }
        scope.launch {
            runCatching { RuntimeBridgeHolder.get().onServiceStarted() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                // 常駐通知を更新（実行状態は P6 の AppContainer が updateExecutionState で知らせる）
                updateNotification(running = false)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        alive = false
        systemEvents?.unregister()
        systemEvents = null
        releaseExecutionWakeLock()
        scope.launch { runCatching { RuntimeBridgeHolder.get().onServiceStopped() } }
        scope.cancel()
        super.onDestroy()
    }

    /** 常駐通知の更新（実行中フラグ・承認待ち件数）。 */
    fun updateNotification(running: Boolean, pendingApprovals: Int = 0) {
        notifier.updateResident(running = running, pendingApprovals = pendingApprovals)
    }

    /**
     * スクリプト実行中の WakeLock を取得する（最長 60 秒で自動解放される）。
     */
    fun acquireExecutionWakeLock(): Boolean {
        if (wakeLockHeld.compareAndSet(false, true)) {
            val power = getSystemService(PowerManager::class.java)
            val lock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            if (lock == null) {
                wakeLockHeld.set(false)
                return false
            }
            lock.setReferenceCounted(false)
            return try {
                lock.acquire(WAKE_LOCK_TIMEOUT_MILLIS)
                wakeLock = lock
                true
            } catch (e: SecurityException) {
                wakeLockHeld.set(false)
                false
            }
        }
        return true
    }

    /** WakeLock を解放する（実行終了時）。 */
    fun releaseExecutionWakeLock() {
        if (wakeLockHeld.compareAndSet(true, false)) {
            runCatching { wakeLock?.release() }
            wakeLock = null
        }
    }

    private fun startForegroundInternal() {
        val notification = notifier.residentNotification(running = false, pendingApprovals = 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Notifier.ID_RESIDENT,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(Notifier.ID_RESIDENT, notification)
        }
    }

    companion object {
        private const val TAG = "MuseService"

        /** サービス生存のプロセス内フラグ（ヘルスチェック・ウォッチドッグ用）。 */
        @Volatile
        private var alive: Boolean = false
        const val ACTION_START = "app.muse.runtime.action.START_SERVICE"
        const val ACTION_STOP = "app.muse.runtime.action.STOP_SERVICE"
        const val WAKE_LOCK_TAG = "muse:execution"
        const val WAKE_LOCK_TIMEOUT_MILLIS = 60_000L

        /** サービスの生存（プロセス内フラグ。プロセスが死ねば false）。 */
        fun isRunning(): Boolean = alive

        /** サービスを起動する（冪等）。 */
        fun start(context: Context) {
            val intent = Intent(context, MuseForegroundService::class.java).setAction(ACTION_START)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: IllegalStateException) {
                Log.w(TAG, "foreground service start rejected by OS")
            } catch (e: SecurityException) {
                Log.w(TAG, "foreground service start not allowed")
            }
        }

        /** サービスを停止する。 */
        fun stop(context: Context) {
            context.stopService(Intent(context, MuseForegroundService::class.java))
        }
    }
}
