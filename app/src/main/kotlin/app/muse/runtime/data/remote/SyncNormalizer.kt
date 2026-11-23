// ASSUMPTION: 設計書 §2.5-5「正規化（改行をLF、BOM除去、キーソート）は取り込み時に1回だけ行い、
//             以降は正規化済みバイト列を唯一の真実とする」を実装する。
//             正規化は冪等（normalize(normalize(x)) == normalize(x)）でなければならない。
// ASSUMPTION: 改行正規化の順序は「BOM 除去 → CRLF を LF → 単独 CR を LF」。逆順だと CRLF が
//             二重変換されないため、この順序を固定する。
// ASSUMPTION: JSON のキーソートは「オブジェクトのキーを UTF-16 コード単位で昇順」に並べ、
//             空白を入れない 1 行 JSON にする（kotlinx.serialization の JsonObject は
//             挿入順を保つため、明示的に並べ替える）。
// ASSUMPTION: `sig` の対象は `generatedAt`（10 進文字列）と正規化 entries の
//             決定論的 JSON を `\n` で結合した UTF-8 バイト列とする（§2.5 の「generatedAt と
//             正規化した entries」を最小限に解釈したもの。GAS 側の実装と一致させる必要がある）。
// ASSUMPTION: `triggers_json` は「トリガー配列をキーソートした JSON」で、`triggers` テーブルの
//             元データとして正規化済みのまま保存する（承認対象に含めるため）。
// INV-1: 正規化は 1 回だけ。以降のハッシュ計算・実行はこの結果のみを使う。
package app.muse.runtime.data.remote

import app.muse.runtime.bridge.tier0.EventApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 取り込み時の正規化（設計書 §2.5-5）。
 */
object SyncNormalizer {

    /** BOM（U+FEFF）。 */
    private const val BOM = '\uFEFF'

    /**
     * コードの正規化: BOM 除去 → CRLF→LF → CR→LF。
     */
    fun normalizeCode(raw: String): String {
        var code = raw.removePrefix(BOM.toString())
        code = code.replace("\r\n", "\n")
        code = code.replace('\r', '\n')
        return code
    }

    /**
     * トリガー定義の正規化（`triggers_json`）。
     *
     * @return キーソート・空白なしの JSON 配列文字列
     */
    fun normalizeTriggers(triggers: List<SyncTriggerDto>): String {
        val array = buildJsonArray {
            triggers.forEach { trigger ->
                add(sortKeys(triggerToJson(trigger)))
            }
        }
        return sortKeys(array).toString()
    }

    /**
     * manifest の正規化（`manifest_json`）。
     *
     * 設計書 §2.2: declaredPermissions、networkAllowlist、minAppVersion、description。
     */
    fun normalizeManifest(entry: SyncEntryDto): String {
        val manifest = buildJsonObject {
            put("declaredPermissions", sortKeys(EventApi.toJson(entry.declaredPermissions)))
            put("networkAllowlist", sortKeys(EventApi.toJson(entry.networkAllowlist.sorted())))
            put("minAppVersion", JsonPrimitive(entry.minAppVersion))
            put("description", JsonPrimitive(""))
        }
        return sortKeys(manifest).toString()
    }

    /**
     * `sig` の検証対象バイト列（設計書 §2.5）。
     */
    fun signaturePayload(envelope: SyncEnvelope): ByteArray {
        val entriesJson = buildJsonArray {
            envelope.entries.forEach { entry -> add(sortKeys(entryToJson(entry))) }
        }
        val normalized = sortKeys(entriesJson).toString()
        return "${envelope.generatedAt}\n$normalized".toByteArray(Charsets.UTF_8)
    }

    /** entry 1 件の決定論的 JSON（署名対象）。 */
    private fun entryToJson(entry: SyncEntryDto): JsonObject = buildJsonObject {
        put("entryId", JsonPrimitive(entry.entryId))
        put("name", JsonPrimitive(entry.name))
        put("enabled", JsonPrimitive(entry.enabled))
        put("code", JsonPrimitive(normalizeCode(entry.code)))
        put("declaredPermissions", sortKeys(EventApi.toJson(entry.declaredPermissions)))
        put("networkAllowlist", sortKeys(EventApi.toJson(entry.networkAllowlist.sorted())))
        put("minAppVersion", JsonPrimitive(entry.minAppVersion))
        put(
            "triggers",
            buildJsonArray { entry.triggers.forEach { trigger -> add(sortKeys(triggerToJson(trigger))) } },
        )
    }

    private fun triggerToJson(trigger: SyncTriggerDto): JsonObject = buildJsonObject {
        put("key", JsonPrimitive(trigger.key))
        put("type", JsonPrimitive(trigger.type))
        put("params", sortKeys(EventApi.toJson(trigger.params)))
        trigger.requiredTier?.let { put("requiredTier", JsonPrimitive(it)) }
        put("enabled", JsonPrimitive(trigger.enabled))
        put("priority", JsonPrimitive(trigger.priority))
        trigger.misfirePolicy?.let { put("misfirePolicy", JsonPrimitive(it)) }
        trigger.minIntervalMs?.let { put("minIntervalMs", JsonPrimitive(it)) }
    }

    /**
     * オブジェクトのキーを昇順に並べ替える（再帰）。
     *
     * 配列の順序は意味を持つ（トリガーの優先順など）ため保存する。
     */
    fun sortKeys(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            element.keys.sorted().forEach { key -> put(key, sortKeys(element.getValue(key))) }
        }
        is JsonArray -> buildJsonArray { element.forEach { add(sortKeys(it)) } }
        else -> element
    }
}
