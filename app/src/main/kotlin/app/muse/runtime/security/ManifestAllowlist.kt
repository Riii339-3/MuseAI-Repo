// ASSUMPTION: 設計書 §3.5 の `networkAllowlist` は manifest（= CanonicalBundle の一部 =
//             承認ハッシュの対象）に含まれる。よって実行時は「検証で 1 回だけ読んだ
//             manifest_json」から取り出すのが INV-1 に適合する唯一の経路であり、
//             実行時にもう一度 DB を読む実装（TOCTOU の余地を残す）は採らない。
// ASSUMPTION: 解析に失敗した manifest は「空 allowlist」を返す（fail-closed:
//             すべての http.* が E_PERMISSION_DENIED になる）。
// INV-10: この関数が http の allowlist の単一情報源。スクリプト側から広げる経路は無い。
// INV-8: manifest の内容をログに出さない。
package app.muse.runtime.security

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * manifest_json から `networkAllowlist` を取り出す（設計書 §3.5）。
 */
object ManifestAllowlist {

    /** manifest の総バイト上限（設計書 §2.2。破損時の暴走防止）。 */
    const val MAX_MANIFEST_CHARS = 64 * 1024

    private val json = Json { ignoreUnknownKeys = true; isLenient = false }

    /** 正規化済みの allowlist（小文字・trim・重複除去・昇順）。 */
    fun parse(manifestJson: String?): Set<String> {
        if (manifestJson.isNullOrBlank() || manifestJson.length > MAX_MANIFEST_CHARS) return emptySet()
        return runCatching {
            val root = json.parseToJsonElement(manifestJson) as? JsonObject ?: return emptySet()
            val array = root["networkAllowlist"] as? JsonArray ?: return emptySet()
            array.asSequence()
                .mapNotNull { element -> (element as? JsonPrimitive)?.takeIf { it.isString }?.content }
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() && it.length <= MAX_PATTERN_CHARS }
                .toSortedSet()
        }.getOrDefault(sortedSetOf())
    }

    private const val MAX_PATTERN_CHARS = 253
}
