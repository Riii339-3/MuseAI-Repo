// ASSUMPTION: 設計書 §2.4 の BATTERY / NETWORK_CHANGED / SCREEN は「サービス上の動的レシーバ」で受ける。
//             ここでは 3 種の登録・解除と「発火すべきイベントの組み立て」だけを行い、
//             実際の発火（EventBus）は [onEvent] コールバックに委譲する。
// ASSUMPTION: 判定は設計書 §2.4 のパラメータに従う:
//             - BATTERY: below / above / charging。シートの params_json と現在値の比較は EventBus 側
//               （トリガー params の照合）で行う。ここでは「現在の電池状態」を payload に載せる。
//             - NETWORK_CHANGED: to（wifi / cellular / none）。現在の種別を payload の "to" に載せる。
//             - SCREEN: state（on / off / unlocked）。ACTION_USER_PRESENT は "unlocked"。
// ASSUMPTION: 動的レシーバはフォアグラウンドサービス内でのみ登録する（Android 14 の
//             バックグラウンドでの登録制限を避ける）。登録解除は stop 時に必ず行う。
// ASSUMPTION: 端末内で完結する判定（テスト可能）部分は [app.muse.runtime.platform.SystemEventRules] に
//             切り出し、受信機は「現在値の取得」と「イベント化」だけを行う。
// INV-8: payload に SSID や IP アドレスを含めない（種別のみ）。
package app.muse.runtime.platform.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import app.muse.runtime.core.MuseEvent
import app.muse.runtime.core.registry.TriggerTypes
import app.muse.runtime.platform.BatteryState
import app.muse.runtime.platform.NetworkType
import app.muse.runtime.platform.ScreenState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 動的レシーバの管理（設計書 §2.4 / §0.4）。
 */
class SystemEventReceiver(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onEvent: suspend (MuseEvent) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val appContext = context.applicationContext
    private var registered = false
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val percent = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).takeIf { it > 0 } ?: 100
            val charging = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1) in
                setOf(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL)
            if (percent < 0) return
            val pct = (percent * 100) / scale
            emit(
                MuseEvent(
                    type = TriggerTypes.BATTERY,
                    payload = mapOf(
                        "percent" to pct,
                        "charging" to charging,
                        "state" to BatteryState.of(pct, charging).wireValue,
                    ),
                    firedAt = clock(),
                ),
            )
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val state = ScreenState.ofAction(intent.action) ?: return
            emit(
                MuseEvent(
                    type = TriggerTypes.SCREEN,
                    payload = mapOf("state" to state.value),
                    firedAt = clock(),
                ),
            )
        }
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var connectivity: ConnectivityManager? = null

    /** サービス開始時に呼ぶ。 */
    fun register() {
        if (registered) return
        registered = true
        val batteryFilter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        appContext.registerReceiver(batteryReceiver, batteryFilter, registerFlags())
        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        appContext.registerReceiver(screenReceiver, screenFilter, registerFlags())
        registerNetwork()
    }

    /** サービス停止時に呼ぶ（必ず解除する）。 */
    fun unregister() {
        if (!registered) return
        registered = false
        runCatching { appContext.unregisterReceiver(batteryReceiver) }
        runCatching { appContext.unregisterReceiver(screenReceiver) }
        networkCallback?.let { callback ->
            runCatching { connectivity?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
    }

    private fun registerNetwork() {
        val manager = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        connectivity = manager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = emitNetwork(manager, network)

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                emitNetworkType(capabilities.toNetworkType())
            }

            override fun onLost(network: Network) {
                emitNetworkType(NetworkType.NONE)
            }
        }
        networkCallback = callback
        runCatching { manager.registerDefaultNetworkCallback(callback) }
    }

    private fun emitNetwork(manager: ConnectivityManager, network: Network) {
        val capabilities = manager.getNetworkCapabilities(network)
        emitNetworkType(capabilities.toNetworkType())
    }

    private fun emitNetworkType(type: NetworkType) {
        emit(
            MuseEvent(
                type = TriggerTypes.NETWORK_CHANGED,
                payload = mapOf("to" to type.value),
                firedAt = clock(),
            ),
        )
    }

    private fun emit(event: MuseEvent) {
        scope.launch { runCatching { onEvent(event) } }
    }

    /** 診断用（ヘルスチェック）。 */
    fun isRegistered(): Boolean = registered

    /** Android の capabilities を設計書 §2.4 の `to` へ落とす（受信機内でのみ使う）。 */
    private fun NetworkCapabilities?.toNetworkType(): NetworkType = when {
        this == null -> NetworkType.NONE
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
        hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
        hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkType.WIFI
        else -> NetworkType.NONE
    }

    companion object {
        /** Android 14 以降、registerReceiver は RECEIVER_NOT_EXPORTED を要求する。 */
        fun registerFlags(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Context.RECEIVER_NOT_EXPORTED
        } else {
            0
        }

        /** 画面が点いているか（ヘルスチェック用）。 */
        fun isScreenOn(context: Context): Boolean =
            context.getSystemService(PowerManager::class.java)?.isInteractive ?: false
    }
}
