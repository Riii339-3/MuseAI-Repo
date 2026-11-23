// ASSUMPTION: 設計書 §0.4 のとおり TIME_SET / TIMEZONE_CHANGED /
//             ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED で全 next_fire_at を再計算し、
//             次回アラームを再登録する。
// ASSUMPTION: 正確なアラームの許可状態が変化した場合（許可→不許可、不許可→許可）は
//             登録方式が変わるため、必ず再登録する。
// ASSUMPTION: 受信は goAsync + コルーチン（10 秒以内）。
package app.muse.runtime.platform.receiver

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import app.muse.runtime.platform.RuntimeBridgeHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 時刻変更への追従（設計書 §0.4）。
 */
class TimeChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val handled = action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
        if (!handled) return
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                val bridge = RuntimeBridgeHolder.get()
                bridge.onTimeChanged()
                bridge.scheduleNextAlarm()
            } catch (t: Throwable) {
                Log.w(TAG, "time change handling failed: ${t.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "TimeChangeReceiver"
    }
}
