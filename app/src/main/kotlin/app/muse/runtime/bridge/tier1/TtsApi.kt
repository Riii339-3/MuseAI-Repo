// ASSUMPTION: 設計書 §3.4 の tts.speak。text 500 文字以下、10 回/時。
//   options.lang は BCP-47。options.queue は QUEUE_ADD（true）/ QUEUE_FLUSH（false、既定）。
// ASSUMPTION: TextToSpeech は初期化に時間がかかるため、[TtsEngine] として注入し、P5/AppContainer が
//             アプリ全体で 1 インスタンスを保持する。初期化失敗は E_UNAVAILABLE。
// ASSUMPTION: 発話完了を待たずに resolve する（設計書は Promise<void> で完了を要求していない）。
package app.muse.runtime.bridge.tier1

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.RateLimit
import app.muse.runtime.core.Tier
import java.util.Locale

/**
 * 音声合成エンジンの境界（P5/AppContainer が実装）。
 */
interface TtsEngine {
    /** 言語を設定して発話する。失敗時は false。 */
    suspend fun speak(text: String, langTag: String?, queue: Boolean): Boolean
}

/**
 * tts.speak（設計書 §3.4、Tier 1）。
 */
object TtsApi {

    private const val MAX_TEXT = 500
    private val LANG_PATTERN = Regex("^[a-zA-Z]{2,8}(-[a-zA-Z0-9]{1,8})*$")

    fun descriptor(engine: TtsEngine): ApiDescriptor = ApiDescriptor(
        apiId = "tts.speak",
        tier = Tier.ELEVATED,
        isAsync = true,
        argSchema = ArgSchema(
            listOf(
                ArgSpec("text", ArgType.STRING, maxChars = MAX_TEXT),
                ArgSpec("options", ArgType.OBJECT, required = false),
            ),
        ),
        rateLimit = RateLimit.perHour(10),
        androidPermissions = emptySet(),
        handler = { _, args ->
            val reader = JsArgs.Reader(args)
            val text = reader.string(0, "text", maxChars = MAX_TEXT) ?: ""
            if (text.isBlank()) throw MuseError.invalidArg("text is empty")
            val options = reader.objectMap(1, "options", required = false).orEmpty()
            val lang = when (val raw = options["lang"]) {
                null -> null
                is String -> {
                    if (!LANG_PATTERN.matches(raw)) throw MuseError.invalidArg("invalid lang")
                    // 存在しないロケールは E_INVALID_ARG（保守的: 既定言語へのフォールバックをしない）
                    if (Locale.forLanguageTag(raw).language.isEmpty()) throw MuseError.invalidArg("invalid lang")
                    raw
                }
                else -> throw MuseError.invalidArg("lang must be a string")
            }
            val queue = when (val raw = options["queue"]) {
                null -> false
                is Boolean -> raw
                else -> throw MuseError.invalidArg("queue must be a boolean")
            }
            if (!engine.speak(text, lang, queue)) {
                throw MuseError.unavailable("tts engine is unavailable")
            }
            null
        },
    )
}
