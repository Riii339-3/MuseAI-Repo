// ASSUMPTION: 設計書 §3.3 の device.* を実装する。
//   battery: BatteryManager の現在値（level 0-100 / charging）
//   network: ConnectivityManager の現在の既定ネットワーク種別
//   screen: PowerManager.isInteractive + KeyguardManager.isKeyguardLocked
//   vibrate: 1000ms 以下、10 回/時（スクリプトあたり）。VibratorManager（API 31+）を使う。
// ASSUMPTION: 権限不足・サービス不在は E_UNAVAILABLE を返す（fail-closed）。
// ASSUMPTION: vibrate は VIBRATE 権限を要する（設計書 §1.4 通常権限）。
package app.muse.runtime.bridge.tier0

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.RateLimit
import app.muse.runtime.core.Tier

/**
 * device.* （設計書 §3.3）。
 */
object DeviceApi {

    private const val MAX_VIBRATE_MS = 1_000L

    fun descriptors(context: Context): List<ApiDescriptor> {
        val app = context.applicationContext
        return listOf(
            ApiDescriptor(
                apiId = "device.battery",
                tier = Tier.SAFE,
                isAsync = false,
                argSchema = ArgSchema(),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { _, _ -> battery(app) },
            ),
            ApiDescriptor(
                apiId = "device.network",
                tier = Tier.SAFE,
                isAsync = false,
                argSchema = ArgSchema(),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { _, _ -> network(app) },
            ),
            ApiDescriptor(
                apiId = "device.screen",
                tier = Tier.SAFE,
                isAsync = false,
                argSchema = ArgSchema(),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { _, _ -> screen(app) },
            ),
            ApiDescriptor(
                apiId = "device.vibrate",
                tier = Tier.SAFE,
                isAsync = true,
                argSchema = ArgSchema(listOf(ArgSpec("ms", ArgType.INT, range = 1L..MAX_VIBRATE_MS))),
                rateLimit = RateLimit.perHour(10),
                androidPermissions = setOf(android.Manifest.permission.VIBRATE),
                handler = { _, args ->
                    val ms = JsArgs.Reader(args).long(0, "ms", range = 1L..MAX_VIBRATE_MS) ?: 1L
                    vibrate(app, ms)
                    null
                },
            ),
        )
    }

    private fun battery(context: Context): Map<String, Any?> {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            ?: throw MuseError.unavailable("battery service unavailable")
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        val charging = manager.isCharging
        return mapOf("level" to level, "charging" to charging)
    }

    private fun network(context: Context): Map<String, Any?> {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: throw MuseError.unavailable("connectivity service unavailable")
        val active = manager.activeNetwork
        if (active == null) return mapOf("connected" to false, "type" to "none")
        val caps = manager.getNetworkCapabilities(active)
        val type = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "cellular"
            else -> "none"
        }
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true && type != "none"
        return mapOf("connected" to connected, "type" to type)
    }

    private fun screen(context: Context): Map<String, Any?> {
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: throw MuseError.unavailable("power service unavailable")
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return mapOf(
            "interactive" to power.isInteractive,
            "locked" to (keyguard?.isKeyguardLocked ?: false),
        )
    }

    /**
     * 振動を実行する。
     *
     * VIBRATE 権限の確認は直下で行っている。lint の `MissingPermission` は
     * 呼び出し元メソッド（ブリッジのラムダ）から権限の保証を追跡できないため、
     * 「実行直前に確認している」事実を [SuppressLint] で明示する（設計書 §1.4 の通常権限）。
     */
    @SuppressLint("MissingPermission")
    private fun vibrate(context: Context, ms: Long) {
        // 設計書 §1.4 の VIBRATE は通常権限。未付与なら E_OS_RESTRICTED（fail-closed）
        if (context.checkSelfPermission(android.Manifest.permission.VIBRATE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            throw MuseError.osRestricted("VIBRATE permission is not granted")
        }
        val vibrator = if (android.os.Build.VERSION.SDK_INT >= 31) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: throw MuseError.unavailable("vibrator unavailable")
        if (!vibrator.hasVibrator()) throw MuseError.unavailable("no vibrator")
        vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
