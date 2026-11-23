// ASSUMPTION: 設計書 §3.4 の `tts.speak`。Android の TextToSpeech を 1 インスタンスだけ使い、
//             発話完了（UtteranceProgressListener）を待って成功/失敗を返す。
// ASSUMPTION: 初期化に失敗した場合（エンジン不在）は false を返し、E_UNAVAILABLE に落とす
//             （TtsApi 側が false を E_UNAVAILABLE に変換する契約）。
// INV-8: 読み上げ本文をログに出さない。
package app.muse.runtime.platform.adapter

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.muse.runtime.bridge.tier1.TtsEngine
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * `tts.speak` の実装（設計書 §3.4、Tier 1）。
 */
class AndroidTtsEngine(context: Context) : TtsEngine {

    private val appContext = context.applicationContext

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var initialized: Boolean = false

    private val counter = AtomicInteger(0)
    private val pending = ConcurrentHashMap<String, (Boolean) -> Unit>()

    private val initLock = Any()

    override suspend fun speak(text: String, langTag: String?, queue: Boolean): Boolean {
        val engine = ensureEngine() ?: return false
        if (!applyLanguage(engine, langTag)) return false
        val utteranceId = "muse-${counter.incrementAndGet()}-${UUID.randomUUID()}"
        val completed = suspendCancellableCoroutine { continuation ->
            pending[utteranceId] = { ok -> continuation.resume(ok) }
            continuation.invokeOnCancellation { pending.remove(utteranceId) }
            val params = Bundle()
            val mode = if (queue) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
            val result = engine.speak(text, mode, params, utteranceId)
            if (result != TextToSpeech.SUCCESS) {
                pending.remove(utteranceId)?.invoke(false)
            }
        }
        return completed
    }

    /** 使い終わったら呼ぶ（AppContainer の shutdown）。 */
    fun shutdown() {
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        initialized = false
    }

    private fun ensureEngine(): TextToSpeech? {
        if (initialized) return tts
        synchronized(initLock) {
            if (initialized) return tts
            val engine = TextToSpeech(appContext) { status ->
                initialized = status == TextToSpeech.SUCCESS
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { pending.remove(it)?.invoke(true) }
                }

                @Deprecated("deprecated in API 21 but still called by some engines")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { pending.remove(it)?.invoke(false) }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    utteranceId?.let { pending.remove(it)?.invoke(false) }
                }
            })
            tts = engine
            // ASSUMPTION: 初期化コールバック（非同期）を待たずに返す。speak() は初期化完了前でも
            //             QUEUE_FLUSH でキューされ、エンジンが準備でき次第発話される。
            //             言語設定は呼び出しごとに applyLanguage で行う。
            return engine
        }
    }

    /** 言語タグの反映（`tts.speak` の options.lang）。 */
    private fun applyLanguage(engine: TextToSpeech, langTag: String?): Boolean {
        if (langTag == null) return true
        val locale = Locale.forLanguageTag(langTag)
        val available = engine.isLanguageAvailable(locale)
        if (available < TextToSpeech.LANG_AVAILABLE) return false
        return engine.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE
    }
}
