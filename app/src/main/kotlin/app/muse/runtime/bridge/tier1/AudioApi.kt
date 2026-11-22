// ASSUMPTION: 設計書 §3.4 の audio.setVolume / audio.setRingerMode を実装する。
//   setVolume: 範囲外は E_INVALID_ARG（クランプしない）、10 回/分。DND 中の ring は E_OS_RESTRICTED。
//   setRingerMode: silent は DND ポリシーアクセスが必要（NotificationManager.isNotificationPolicyAccessGranted）。
// ASSUMPTION: DND 中判定は NotificationManager.getCurrentInterruptionFilter() != INTERRUPTION_FILTER_ALL を使う。
package app.muse.runtime.bridge.tier1

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.RateLimit
import app.muse.runtime.bridge.tier0.AudioReadApi
import app.muse.runtime.core.Tier

/**
 * audio.setVolume / audio.setRingerMode（設計書 §3.4、Tier 1）。
 */
object AudioApi {

    fun descriptors(context: Context): List<ApiDescriptor> {
        val app = context.applicationContext
        return listOf(
            ApiDescriptor(
                apiId = "audio.setVolume",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(
                    listOf(
                        ArgSpec("stream", ArgType.STRING),
                        ArgSpec("level", ArgType.INT, range = 0L..Int.MAX_VALUE.toLong()),
                    ),
                ),
                rateLimit = RateLimit.perMinute(10),
                androidPermissions = emptySet(),
                handler = { _, args ->
                    val reader = JsArgs.Reader(args)
                    val stream = reader.string(0, "stream") ?: ""
                    val level = reader.int(1, "level", range = 0..Int.MAX_VALUE) ?: 0
                    val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                        ?: throw MuseError.unavailable("audio service unavailable")
                    val streamId = AudioReadApi.streamId(stream) ?: throw MuseError.invalidArg("unknown stream")
                    val max = audio.getStreamMaxVolume(streamId)
                    if (max <= 0) throw MuseError.unavailable("stream unavailable")
                    if (level > max) throw MuseError.invalidArg("level is out of range")
                    if (streamId == AudioManager.STREAM_RING && isDndActive(app)) {
                        throw MuseError.osRestricted("do not disturb is active for ring")
                    }
                    // 変更には DND ポリシーアクセスが必要な場合がある
                    runCatching { audio.setStreamVolume(streamId, level, 0) }
                        .onFailure { throw MuseError.osRestricted("volume change is restricted") }
                    mapOf("level" to audio.getStreamVolume(streamId))
                },
            ),
            ApiDescriptor(
                apiId = "audio.setRingerMode",
                tier = Tier.ELEVATED,
                isAsync = true,
                argSchema = ArgSchema(listOf(ArgSpec("mode", ArgType.STRING))),
                rateLimit = RateLimit.perMinute(10),
                androidPermissions = emptySet(),
                handler = { _, args ->
                    val mode = JsArgs.Reader(args).string(0, "mode") ?: ""
                    val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                        ?: throw MuseError.unavailable("audio service unavailable")
                    val target = when (mode) {
                        "normal" -> AudioManager.RINGER_MODE_NORMAL
                        "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                        "silent" -> AudioManager.RINGER_MODE_SILENT
                        else -> throw MuseError.invalidArg("unknown ringer mode")
                    }
                    if (target == AudioManager.RINGER_MODE_SILENT && !hasDndPolicyAccess(app)) {
                        throw MuseError.osRestricted("do not disturb access is required for silent")
                    }
                    runCatching { audio.ringerMode = target }
                        .onFailure { throw MuseError.osRestricted("ringer mode change is restricted") }
                    mapOf("mode" to ringerModeName(audio.ringerMode))
                },
            ),
        )
    }

    private fun isDndActive(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    }

    private fun hasDndPolicyAccess(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    private fun ringerModeName(mode: Int): String = when (mode) {
        AudioManager.RINGER_MODE_SILENT -> "silent"
        AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
        else -> "normal"
    }
}
