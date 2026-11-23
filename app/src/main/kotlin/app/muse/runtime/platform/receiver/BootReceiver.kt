// ASSUMPTION: 設計書 §0.4 のとおり BOOT_COMPLETED / MY_PACKAGE_REPLACED / MY_PACKAGE_REPLACED
//             相当（QUICKBOOT_POWERON は OEM 拡張のため受けない）でサービスを起動し、
//             全アラームを再登録する。
// ASSUMPTION: Android 12+ の「バックグラウンドからのフォアグラウンドサービス起動」制限は
//             BOOT_COMPLETED と MY_PACKAGE_REPLACED では免除される（specialUse のため）。
//             それでも SecurityException が起きた場合はアラーム登録だけを行い、
//             次回の手動起動・ウォッチドッグで復帰させる。
// ASSUMPTION: ここではイベント ON_BOOT も投稿する（§2.4 の ON_BOOT トリガー）。
// ASSUMPTION: 受信は goAsync + コルーチン（10 秒以内）。
package app.muse.runtime.platform.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.muse.runtime.core.MuseEvent
import app.muse.runtime.platform.RuntimeBridgeHolder
import app.muse.runtime.platform.service.MuseForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 起動時の復旧（設計書 §0.4）。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            -> Unit
            else -> return
        }
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            try {
                val bridge = RuntimeBridgeHolder.get()
                bridge.onBoot()
                bridge.scheduleNextAlarm()
                bridge.postEvent(
                    MuseEvent(
                        type = MuseEvent.TYPE_ON_BOOT,
                        payload = mapOf("action" to intent.action),
                        firedAt = System.currentTimeMillis(),
                        source = MuseEvent.Source.SYSTEM,
                    ),
                )
                MuseForegroundService.start(context)
            } catch (t: Throwable) {
                Log.w(TAG, "boot handling failed: ${t.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BootReceiver"
    }
}
