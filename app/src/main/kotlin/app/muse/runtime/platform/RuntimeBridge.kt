// ASSUMPTION: Service / Receiver / Worker が「アプリの実行系」に触るための唯一の入口を
//             [RuntimeBridge] として定義する。AppContainer（P6）が本物を実装し、
//             [RuntimeBridgeHolder] に登録する。P5 の受信機はこのインタフェース越しに動くため、
//             UI も DI フレームワークも持たない。
// ASSUMPTION: 受信機はプロセス起動時に AppContainer を組み立てる必要がある。
//             その組み立て関数を [RuntimeBridgeFactory] として 1 つだけ持ち、MuseApp が差し込む
//             （P5 単体では [UninitializedRuntime] が返り、何もしない fail-closed 動作になる）。
// ASSUMPTION: GoAsync（BroadcastReceiver）の制約に合わせ、公開メソッドはすべて suspend。
// INV-7: 状態遷移は呼び出し側（Ingestor / ApprovalManager / RuntimeGuard）だけが行う。
package app.muse.runtime.platform

import app.muse.runtime.core.MuseEvent
import app.muse.runtime.data.remote.SyncOutcome
import app.muse.runtime.platform.alarm.ExactAlarmStatus
import app.muse.runtime.platform.alarm.NextAlarm

/**
 * 実行系への入口（P6 の AppContainer が実装する）。
 */
interface RuntimeBridge {
    /** サービスが開始された。 */
    suspend fun onServiceStarted()

    /** サービスが停止する。 */
    suspend fun onServiceStopped()

    /** 起動系イベント（BOOT_COMPLETED / MY_PACKAGE_REPLACED）。 */
    suspend fun onBoot()

    /** 時刻・タイムゾーン・正確なアラーム許可の変化。 */
    suspend fun onTimeChanged()

    /** アラーム発火。 */
    suspend fun onAlarmFired(kind: String, triggerId: Long?, revisionId: Long?, triggerType: String?)

    /** 周期ジョブ（WatchdogWorker / 同期）。 */
    suspend fun onPeriodicSync(reason: String): SyncOutcome

    suspend fun onWatchdog(): WatchdogReport

    /** 次回アラームの再計算と登録。 */
    suspend fun scheduleNextAlarm(): NextAlarm?

    /** キルスイッチ（全停止）。 */
    suspend fun killSwitch()

    /** キルスイッチの解除（設定画面からの明示操作）。 */
    suspend fun resumeFromKillSwitch()

    val isHalted: Boolean

    /** 正確なアラームの可否（ヘルスチェック表示用）。 */
    fun exactAlarmStatus(): ExactAlarmStatus

    /**
     * スクリプト発イベントの投稿（`Muse.event.emit` の受信側）。
     */
    suspend fun emitFromScript(parentDepth: Int, fullyQualifiedName: String, payload: Map<String, Any?>): Int

    /** 汎用イベント投稿（受信機・サービスから）。 */
    suspend fun postEvent(event: MuseEvent): Int

    /** 承認待ち件数（常駐通知）。 */
    suspend fun pendingApprovalCount(): Int

    /** 保持期間の適用（設計書 §2.2）。 */
    suspend fun applyRetention()
}

/**
 * ウォッチドッグの検査結果（設計書 §0.4）。
 */
data class WatchdogReport(
    val serviceRunning: Boolean,
    val alarmRegistered: Boolean,
    val exactAlarmStatus: ExactAlarmStatus,
    /** 直近同期の最終成功時刻（epoch ms、未同期は null）。 */
    val lastSyncSuccessAt: Long?,
    val consecutiveFailures: Int,
    /** 自己修復として実施した内容（表示用）。 */
    val repairs: List<String>,
)

/**
 * AppContainer の組み立て（P6 が実装）。
 */
fun interface RuntimeBridgeFactory {
    /** プロセス内で 1 度だけ呼ばれる想定（アプリケーションスコープ）。 */
    suspend fun create(): RuntimeBridge
}

/**
 * プロセス全体で共有する入口。
 *
 * ASSUMPTION: 受信機は Application より先に呼ばれることがあるため、[RuntimeBridgeFactory] が
 *             未設定なら [UninitializedRuntime] を返す（NPE でプロセスを落とさない）。
 */
object RuntimeBridgeHolder {

    @Volatile
    private var factory: RuntimeBridgeFactory? = null

    @Volatile
    private var bridge: RuntimeBridge? = null

    fun install(factory: RuntimeBridgeFactory) {
        synchronized(this) {
            this.factory = factory
            this.bridge = null
        }
    }

    /** 現在の入口（未初期化なら何もしない実装）。 */
    suspend fun get(): RuntimeBridge {
        bridge?.let { return it }
        // ASSUMPTION: create() は suspend のため synchronized ブロックの外で実行する。
        //             同時に複数から呼ばれた場合に二重生成し得るが、生成はアプリケーションスコープの
        //             初期化 1 回だけであり、生成結果は最後に書いたものが勝つ（冪等）。
        val created = factory?.create() ?: UninitializedRuntime
        bridge = created
        return created
    }

    /** テスト用。 */
    fun reset() {
        synchronized(this) {
            factory = null
            bridge = null
        }
    }
}

/**
 * 未初期化時の実装（fail-closed: 何もしない）。
 */
object UninitializedRuntime : RuntimeBridge {
    override suspend fun onServiceStarted() = Unit
    override suspend fun onServiceStopped() = Unit
    override suspend fun onBoot() = Unit
    override suspend fun onTimeChanged() = Unit
    override suspend fun onAlarmFired(kind: String, triggerId: Long?, revisionId: Long?, triggerType: String?) = Unit
    override suspend fun onPeriodicSync(reason: String): SyncOutcome = SyncOutcome.Skipped("runtime not initialized")
    override suspend fun onWatchdog(): WatchdogReport = WatchdogReport(
        serviceRunning = false,
        alarmRegistered = false,
        exactAlarmStatus = ExactAlarmStatus.NOT_APPLICABLE,
        lastSyncSuccessAt = null,
        consecutiveFailures = 0,
        repairs = emptyList(),
    )
    override suspend fun scheduleNextAlarm(): NextAlarm? = null
    override suspend fun killSwitch() = Unit
    override suspend fun resumeFromKillSwitch() = Unit
    override val isHalted: Boolean get() = true
    override fun exactAlarmStatus(): ExactAlarmStatus = ExactAlarmStatus.NOT_APPLICABLE
    override suspend fun emitFromScript(parentDepth: Int, fullyQualifiedName: String, payload: Map<String, Any?>): Int = 0
    override suspend fun postEvent(event: MuseEvent): Int = 0
    override suspend fun pendingApprovalCount(): Int = 0
    override suspend fun applyRetention() = Unit
}
