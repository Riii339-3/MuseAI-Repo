// ASSUMPTION: 設計書 §2.5 の同期 JSON をそのまま写す。未知のキーは無視する（前方互換）が、
//             `schemaVersion` が既知でない値なら応答全体を破棄する（§2.5）。
// ASSUMPTION: JSON は kotlinx.serialization の JsonObject で読み、失敗は SyncParseException に統一する
//             （fail-closed。部分適用しない）。
// ASSUMPTION: `sig` の検証対象は「generatedAt と正規化した entries」（§2.5）。正規化はキーソート・
//             空白なしの決定論的 JSON とする（[SyncNormalizer]）。sig が無い場合は受理するが、
//             設定で「署名必須」にできるように [SyncEnvelope.hasSignature] を公開する。
// ASSUMPTION: `minAppVersion` はバージョンコード（整数）。未知は 0 とみなす。
// ASSUMPTION: `networkAllowlist` は manifest にも入るが、承認画面で一覧表示するため DTO でも保持する。
// INV-8: 例外メッセージにコード全文・URL・シークレットを含めない（位置とキー名のみ）。
package app.muse.runtime.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 同期応答の解析失敗（応答全体を破棄する）。
 */
class SyncParseException(
    override val message: String,
) : Exception(message)

/**
 * 1 entry 分の受信内容（設計書 §2.5 `entries[]`）。
 *
 * @property entryId `namespace:path`
 * @property code 受信した生のコード（正規化は Ingestor が 1 回だけ行う）
 * @property triggers トリガー定義（正規化前）
 * @property declaredPermissions シートで宣言された api_id
 * @property networkAllowlist Tier 2 の通信先
 * @property minAppVersion 要求される最小アプリバージョンコード
 */
data class SyncEntryDto(
    val entryId: String,
    val name: String,
    val enabled: Boolean,
    val code: String,
    val triggers: List<SyncTriggerDto>,
    val declaredPermissions: List<String>,
    val networkAllowlist: List<String>,
    val minAppVersion: Int,
)

/**
 * トリガー定義（設計書 §2.4）。
 */
data class SyncTriggerDto(
    val key: String,
    val type: String,
    /** 種別ごとのパラメータ（正規化前）。 */
    val params: Map<String, Any?>,
    /** 既定は Tier の表（§2.4）に従う。null は「表に従う」。 */
    val requiredTier: Int?,
    val enabled: Boolean,
    val priority: Int,
    val misfirePolicy: String?,
    val minIntervalMs: Long?,
)

/**
 * 同期応答全体（設計書 §2.5）。
 */
data class SyncEnvelope(
    val schemaVersion: Int,
    val generatedAt: Long,
    val cursor: String?,
    val entries: List<SyncEntryDto>,
    val tombstones: List<String>,
    /** 署名（base64 か hex のいずれか。検証側が解釈する）。 */
    val sig: String?,
) {
    val hasSignature: Boolean get() = !sig.isNullOrBlank()
}

/**
 * 同期 JSON のデコード（設計書 §2.5）。
 *
 * 未知の `schemaVersion` は受理しない（全体破棄）。
 */
object SyncDtos {

    /** 受理するスキーマバージョン。 */
    const val SUPPORTED_SCHEMA_VERSION = 1

    /** entry の最大件数（設計書に無いため保守値。ASS assumption）。 */
    const val MAX_ENTRIES = 200

    /** code の最大バイト数（設計書 §2.2 と同じ 256KB）。 */
    const val MAX_CODE_BYTES = 256 * 1024

    private val json = Json { ignoreUnknownKeys = true; isLenient = false }

    /**
     * ルート JSON をデコードする。
     *
     * @throws SyncParseException 形式違反（fail-closed）
     */
    fun decode(raw: String): SyncEnvelope {
        val root = try {
            json.parseToJsonElement(raw)
        } catch (e: Exception) {
            throw SyncParseException("response is not valid JSON")
        }
        if (root !is JsonObject) throw SyncParseException("response must be an object")
        val schemaVersion = root.int("schemaVersion")
            ?: throw SyncParseException("schemaVersion is required")
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            throw SyncParseException("unsupported schemaVersion")
        }
        val generatedAt = root.long("generatedAt") ?: throw SyncParseException("generatedAt is required")
        val cursor = root.string("cursor")
        val entriesArray = root["entries"] as? JsonArray ?: throw SyncParseException("entries must be an array")
        if (entriesArray.size > MAX_ENTRIES) throw SyncParseException("too many entries")
        val entries = entriesArray.mapIndexed { index, element ->
            decodeEntry(index, element)
        }
        val tombstones = when (val element = root["tombstones"]) {
            null, JsonNull -> emptyList()
            is JsonArray -> element.mapIndexed { index, item ->
                (item as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: throw SyncParseException("tombstones[$index] must be a string")
            }
            else -> throw SyncParseException("tombstones must be an array")
        }
        val sig = when (val element = root["sig"]) {
            null, JsonNull -> null
            is JsonPrimitive -> element.takeIf { it.isString }?.content
                ?: throw SyncParseException("sig must be a string")
            else -> throw SyncParseException("sig must be a string")
        }
        return SyncEnvelope(
            schemaVersion = schemaVersion,
            generatedAt = generatedAt,
            cursor = cursor,
            entries = entries,
            tombstones = tombstones,
            sig = sig,
        )
    }

    private fun decodeEntry(index: Int, element: JsonElement): SyncEntryDto {
        val node = element as? JsonObject ?: throw SyncParseException("entries[$index] must be an object")
        val entryId = node.string("entryId") ?: throw SyncParseException("entries[$index].entryId is required")
        val name = node.string("name") ?: entryId
        val enabled = node.boolean("enabled") ?: true
        val code = node.string("code") ?: throw SyncParseException("entries[$index].code is required")
        if (code.toByteArray(Charsets.UTF_8).size > MAX_CODE_BYTES) {
            throw SyncParseException("entries[$index].code is too large")
        }
        val triggers = when (val value = node["triggers"]) {
            null, JsonNull -> emptyList()
            is JsonArray -> value.mapIndexed { triggerIndex, item -> decodeTrigger(index, triggerIndex, item) }
            else -> throw SyncParseException("entries[$index].triggers must be an array")
        }
        val declared = node.stringArray("declaredPermissions", "entries[$index].declaredPermissions")
        val allowlist = node.stringArray("networkAllowlist", "entries[$index].networkAllowlist")
        val minAppVersion = node.int("minAppVersion") ?: 0
        return SyncEntryDto(
            entryId = entryId,
            name = name,
            enabled = enabled,
            code = code,
            triggers = triggers,
            declaredPermissions = declared,
            networkAllowlist = allowlist,
            minAppVersion = minAppVersion,
        )
    }

    private fun decodeTrigger(entryIndex: Int, triggerIndex: Int, element: JsonElement): SyncTriggerDto {
        val path = "entries[$entryIndex].triggers[$triggerIndex]"
        val node = element as? JsonObject ?: throw SyncParseException("$path must be an object")
        val key = node.string("key") ?: throw SyncParseException("$path.key is required")
        val type = node.string("type") ?: throw SyncParseException("$path.type is required")
        val params = when (val value = node["params"]) {
            null, JsonNull -> emptyMap()
            is JsonObject -> value.mapValues { (_, v) -> toPlainValue(v) }
            else -> throw SyncParseException("$path.params must be an object")
        }
        val requiredTier = node.int("requiredTier")
        if (requiredTier != null && requiredTier !in 0..2) {
            throw SyncParseException("$path.requiredTier is out of range")
        }
        return SyncTriggerDto(
            key = key,
            type = type,
            params = params,
            requiredTier = requiredTier,
            enabled = node.boolean("enabled") ?: true,
            priority = node.int("priority") ?: 0,
            misfirePolicy = node.string("misfirePolicy"),
            minIntervalMs = node.long("minIntervalMs"),
        )
    }

    /** JSON のプリミティブを素の値にする（ネストは Map/List のまま保持する）。 */
    private fun toPlainValue(element: JsonElement): Any? = when (element) {
        JsonNull -> null
        is JsonPrimitive -> when {
            element.booleanOrNull != null -> element.booleanOrNull
            element.intOrNull != null -> element.intOrNull
            element.longOrNull != null -> element.longOrNull
            else -> element.content
        }
        is JsonArray -> element.map { toPlainValue(it) }
        is JsonObject -> element.mapValues { (_, v) -> toPlainValue(v) }
    }

    private fun JsonObject.int(key: String): Int? = when (val element = this[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> element.intOrNull
        else -> null
    }

    private fun JsonObject.long(key: String): Long? = when (val element = this[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> element.longOrNull
        else -> null
    }

    private fun JsonObject.boolean(key: String): Boolean? = when (val element = this[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> element.booleanOrNull
        else -> null
    }

    private fun JsonObject.string(key: String): String? = when (val element = this[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> element.takeIf { it.isString }?.content
        else -> null
    }

    private fun JsonObject.stringArray(key: String, path: String): List<String> = when (val element = this[key]) {
        null, JsonNull -> emptyList()
        is JsonArray -> element.mapIndexed { index, item ->
            (item as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw SyncParseException("$path[$index] must be a string")
        }
        else -> throw SyncParseException("$path must be an array")
    }
}
