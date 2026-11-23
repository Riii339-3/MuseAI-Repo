// ASSUMPTION: 設計書 §0.4 のアラーム発火と §4.6 のキルスイッチを 1 つの受信機で受ける。
//             - ACTION_ALARM : ExactAlarmScheduler が登録した「次の1件」
//             - ACTION_KILL_SWITCH : 常駐通知の「全停止」アクション
// ASSUMPTION: 受信は goAsync + コルーチンで行い、10 秒以内に完了させる（BroadcastReceiver の制限）。
//             実行（ScriptRunner）は ExecutionScheduler 側で別コルーチンに逃がすため、
//             ここでは「イベント投稿と次回アラームの再登録」だけを待つ。
// ASSUMPTION: 発火後に必ず [RuntimeBridge.scheduleNextAlarm] を呼ぶ（再計算して再登録する契約）。
// ASSUMPTION: Boot 直後など Process が作り直された場合は RuntimeBridgeHolder が AppContainer を
//             組み立てる（P6）。未初期化なら何もせず終了する（fail-closed）。
// INV-8: ログにトリガーのパラメータ・ペイロードを出さない。
package app.muse.runtime.platform.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.muse.runtime.core.MuseEvent
import app.muse.runtime.platform.RuntimeBridgeHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * アラーム発火の受信（設計書 §0.4）。
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                when (action) {
                    ACTION_ALARM -> handleAlarm(intent)
                    ACTION_KILL_SWITCH -> handleKillSwitch()
                    else -> Unit
                }
            } catch (t: Throwable) {
                // 受信機から例外を投げるとプロセスが落ちる。記録だけして終了する。
                Log.w(TAG, "alarm handling failed: ${t.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handleAlarm(intent: Intent) {
        val bridge = RuntimeBridgeHolder.get()
        val kind = intent.getStringExtra(EXTRA_KIND) ?: NextAlarm.Kind.TRIGGER.name
        val triggerId = intent.getLongExtra(EXTRA_TRIGGER_ID, -1L).takeIf { it >= 0 }
        val revisionId = intent.getLongExtra(EXTRA_REVISION_ID, -1L).takeIf { it >= 0 }
        val triggerType = intent.getStringExtra(EXTRA_TRIGGER_TYPE)
        bridge.onAlarmFired(kind, triggerId, revisionId, triggerType)
        if (kind == NextAlarm.Kind.TRIGGER.name && triggerType != null) {
            bridge.postEvent(
                MuseEvent(
                    type = triggerType,
                    payload = buildMap {
                        put("firedAt", System.currentTimeMillis())
                        if (triggerId != null) put("triggerId", triggerId)
                    },
                    firedAt = System.currentTimeMillis(),
                    source = MuseEvent.Source.SYSTEM,
                ),
            )
        }
        // 設計書 §0.4: 発火のたびに再計算して再登録する
        bridge.scheduleNextAlarm()
    }

    private suspend fun handleKillSwitch() {
        RuntimeBridgeHolder.get().killSwitch()
    }

    companion object {
        private const val TAG = "AlarmReceiver"

        const val ACTION_ALARM = "app.muse.runtime.action.ALARM"
        const val ACTION_KILL_SWITCH = "app.muse.runtime.action.KILL_SWITCH"

        const val EXTRA_KIND = "kind"
        const val EXTRA_TRIGGER_ID = "triggerId"
        const val EXTRA_REVISION_ID = "revisionId"
        const val EXTRA_TRIGGER_TYPE = "triggerType"
        const val EXTRA_SCHEDULED_AT = "scheduledAt"
    }
}
