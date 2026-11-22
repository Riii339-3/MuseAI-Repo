// ASSUMPTION: 設計書 §3.3 の audio.getVolume（読取のみ、Tier 0）。
// ASSUMPTION: stream は 'music' | 'ring' | 'alarm' | 'notification'。
// ASSUMPTION: AudioManager の getStreamMaxVolume が 0 のストリームは E_UNAVAILABLE。
package app.muse.runtime.bridge.tier0

import android.content.Context
import android.media.AudioManager
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.core.Tier

/**
 * audio.getVolume（設計書 §3.3、同期）。
 */
object AudioReadApi {

    fun descriptor(context: Context): ApiDescriptor {
        val app = context.applicationContext
        return ApiDescriptor(
            apiId = "audio.getVolume",
            tier = Tier.SAFE,
            isAsync = false,
            argSchema = ArgSchema(listOf(ArgSpec("stream", ArgType.STRING))),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { _, args ->
                val stream = JsArgs.Reader(args).string(0, "stream") ?: ""
                val audio = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    ?: throw MuseError.unavailable("audio service unavailable")
                val streamId = streamId(stream) ?: throw MuseError.invalidArg("unknown stream")
                val max = audio.getStreamMaxVolume(streamId)
                if (max <= 0) throw MuseError.unavailable("stream unavailable")
                mapOf("level" to audio.getStreamVolume(streamId), "max" to max)
            },
        )
    }

    /** 設計書 §3.3 の stream 名を AudioManager の定数へ。 */
    fun streamId(name: String): Int? = when (name) {
        "music" -> AudioManager.STREAM_MUSIC
        "ring" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "notification" -> AudioManager.STREAM_NOTIFICATION
        else -> null
    }
}
