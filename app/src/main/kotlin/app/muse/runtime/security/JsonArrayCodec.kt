// ASSUMPTION: 設計書 §2.2 の *_json 列（permissions 配列等）は「昇順の文字列 JSON 配列」で保存する。
//             読み出し時に壊れた JSON を検出したら空配列へ丸めず例外（fail-closed: 承認範囲を広げない）。
// ASSUMPTION: 承認で使う配列は「重複除去・昇順」で正規化し、承認 MAC の入力と一致させる（§4.2）。
package app.muse.runtime.security

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull

/**
 * 文字列配列の JSON 変換（設計書 §2.2 の `*_permissions_json` 等）。
 */
object JsonArrayCodec {

    private val json = Json { ignoreUnknownKeys = true }

    /** 昇順・重複なしへ正規化する。 */
    fun normalize(values: Collection<String>): List<String> = values.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

    /** 1 行 JSON 配列文字列にする（キー順・空白なし・決定論的）。 */
    fun encode(values: Collection<String>): String =
        buildJsonArray { normalize(values).forEach { add(it) } }.toString()

    /**
     * 復元する。
     *
     * @throws IllegalArgumentException 形式不正・要素に文字列以外を含む場合
     */
    fun decodeStringList(raw: String): List<String> {
        val element = json.parseToJsonElement(raw)
        require(element is JsonArray) { "expected JSON array" }
        return element.map { item ->
            require(item is JsonPrimitive) { "expected JSON string" }
            require(item.isString) { "expected JSON string" }
            item.contentOrNull ?: throw IllegalArgumentException("null string")
        }
    }

    /** 復元できる場合のみ返す（表示用途）。 */
    fun decodeStringListOrNull(raw: String?): List<String>? =
        raw?.let { runCatching { decodeStringList(it) }.getOrNull() }
}
