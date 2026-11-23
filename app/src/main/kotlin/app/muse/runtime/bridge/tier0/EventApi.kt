// ASSUMPTION: 設計書 §3.3 の event.emit。name に自 entry の namespace を自動付与し、
//             連鎖深度 3 以下、payload 8KB 以下。
// ASSUMPTION: イベントの実際の配信は EventBus（P4）。ここでは [ScriptEventSink] に委譲する。
// ASSUMPTION: payload は JSON に正規化したサイズで 8KB を判定する（文字数ではなくバイト数）。
// ASSUMPTION: name は `[a-z][a-z0-9_.]*` の形式に限定し、namespace 重複付与を防ぐ。
package app.muse.runtime.bridge.tier0

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.core.MuseEvent
import app.muse.runtime.core.Tier
import app.muse.runtime.engine.ExecutionContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * スクリプト発イベントの配信先（P4 の EventBus / EventDispatcher が実装する）。
 */
interface ScriptEventSink {
    suspend fun emit(ctx: ExecutionContext, fullyQualifiedName: String, payload: Map<String, Any?>)
}

/**
 * event.emit（設計書 §3.3）。
 */
object EventApi {

    private val NAME_PATTERN = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*$")
    private const val MAX_NAME = 64

    fun descriptor(sink: ScriptEventSink): ApiDescriptor = ApiDescriptor(
        apiId = "event.emit",
        tier = Tier.SAFE,
        isAsync = true,
        argSchema = ArgSchema(
            listOf(
                ArgSpec("name", ArgType.STRING, maxChars = MAX_NAME),
                ArgSpec("payload", ArgType.OBJECT, required = false),
            ),
        ),
        rateLimit = null,
        androidPermissions = emptySet(),
        handler = { ctx, args ->
            val reader = JsArgs.Reader(args)
            val name = reader.string(0, "name", maxChars = MAX_NAME) ?: ""
            if (!NAME_PATTERN.matches(name)) throw MuseError.invalidArg("invalid event name")
            val payload = reader.objectMap(1, "payload", required = false) ?: emptyMap()
            val size = jsonSize(payload)
            if (size > MuseEvent.MAX_PAYLOAD_SERIALIZED_BYTES) {
                throw MuseError.invalidArg("payload exceeds ${MuseEvent.MAX_PAYLOAD_SERIALIZED_BYTES} bytes")
            }
            if (ctx.isTimedOut()) throw MuseError.timeout()
            val namespace = ctx.entryId.substringBefore(':')
            sink.emit(ctx, "$namespace.$name", payload)
            null
        },
    )

    /** JSON にしたときの UTF-8 バイト数。 */
    private fun jsonSize(payload: Map<String, Any?>): Int =
        toJson(payload).toString().toByteArray(Charsets.UTF_8).size

    /** JS の値を JSON へ正規化する（対応外の型は E_INVALID_ARG）。 */
    fun toJson(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        // JsonElement（JsonObject は Map、JsonArray は List を実装する）はそのまま返す。
        // これを先に判定しないと JsonArray が List 分岐に入り、要素で E_INVALID_ARG になる。
        is JsonElement -> value
        is Boolean -> JsonPrimitive(value)
        is Int -> JsonPrimitive(value)
        is Long -> JsonPrimitive(value)
        is Double -> {
            if (!value.isFinite()) throw MuseError.invalidArg("non-finite number")
            JsonPrimitive(value)
        }
        is String -> JsonPrimitive(value)
        is List<*> -> JsonArray(value.map { toJson(it) })
        is Map<*, *> -> buildJsonObject {
            value.forEach { (k, v) ->
                val key = k as? String ?: throw MuseError.invalidArg("object keys must be strings")
                put(key, toJson(v))
            }
        }
        else -> throw MuseError.invalidArg("unsupported value type")
    }
}
