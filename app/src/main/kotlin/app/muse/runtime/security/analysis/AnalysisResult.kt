// ASSUMPTION: 設計書 §4.3 の RuleSet 判定（R001/R010/R011/R012/R020/R021/R022/R023/R040）を
//             そのまま値として表現する。R050（停止性）は解析しないため枠を持たない。
// ASSUMPTION: `required_permissions` は「検出した api_id の集合」で、宣言は含めない（§4.3 Tier判定）。
//             トリガー由来の擬似権限 `trigger:<TYPE>` は同時に保持する。
// ASSUMPTION: `analysis_json` の直列化は kotlinx.serialization でキー順を明示して行う
//             （承認画面と DB で同一文字列を使うため決定論的である必要がある）。
// ASSUMPTION: 拒否理由は最大 1KB。コード全文・画面テキストは含めない（INV-8）。
package app.muse.runtime.security.analysis

import app.muse.runtime.core.Tier
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * 静的解析の結果（設計書 §4.3）。
 */
data class AnalysisResult(
    /** REJECT に至ったルール ID（空なら拒否されていない）。 */
    val rejectedBy: List<String>,
    /** REJECT の理由（最大 1KB。コード全文を含めない: INV-8）。 */
    val rejectReason: String?,
    /** 検出した api_id（昇順・重複なし）。 */
    val detectedApis: List<String>,
    /** 宣言されたが未使用（R040 OVER_DECLARED）。 */
    val overDeclared: List<String>,
    /** 使用されたが宣言に無い（R040 UNDECLARED_USE。赤表示）。 */
    val undeclaredUse: List<String>,
    /** 検出した擬似権限 `trigger:<TYPE>`（昇順）。 */
    val triggerPermissions: List<String>,
    /** 承認画面に表示する警告。 */
    val warnings: List<Warning>,
    /** この結果を出した RuleSet のバージョン。 */
    val ruleSetVersion: Int,
) {

    /** 実行可能候補か（静的に拒否されていない）。 */
    val isAccepted: Boolean get() = rejectedBy.isEmpty()

    /** 承認対象の権限（api_id + trigger: 擬似権限、昇順）。 */
    val requiredPermissions: List<String>
        get() = (detectedApis + triggerPermissions).sorted()

    /**
     * リビジョンの required_tier（設計書 §4.3）。
     *
     * @param tierOf INV-2: BridgeRegistry に問い合わせる関数を外から渡す（ここで Tier 表を持たない）
     */
    fun requiredTier(tierOf: (String) -> Tier?): Tier =
        Tier.maxOf(requiredPermissions.mapNotNull { tierOf(it) })

    /** DB の `analysis_json`。キー順固定の 1 行 JSON。 */
    fun toJson(): String = toJsonObject().toString()

    /** 承認画面・テスト用の構造体。 */
    fun toJsonObject(): JsonObject = buildJsonObject {
        putJsonArray("detectedApis") { detectedApis.forEach { add(it) } }
        putJsonArray("overDeclared") { overDeclared.forEach { add(it) } }
        put("rejectReason", rejectReason)
        putJsonArray("rejectedBy") { rejectedBy.forEach { add(it) } }
        put("ruleSetVersion", ruleSetVersion)
        putJsonArray("triggerPermissions") { triggerPermissions.forEach { add(it) } }
        putJsonArray("undeclaredUse") { undeclaredUse.forEach { add(it) } }
        putJsonArray("warnings") {
            warnings.forEach { warning ->
                addJsonObject {
                    put("code", warning.code)
                    put("message", warning.message)
                    put("red", warning.isRed)
                }
            }
        }
    }

    /** 承認画面向けの警告。 */
    data class Warning(
        val code: String,
        val message: String,
        /** 赤表示（UNDECLARED_USE 等）。 */
        val isRed: Boolean,
    )

    companion object {
        const val MAX_REASON_CHARS = 1024

        /** 解析前に拒否する（サイズ・エンコード）。 */
        fun rejected(
            rule: String,
            reason: String,
            ruleSetVersion: Int,
        ): AnalysisResult = AnalysisResult(
            rejectedBy = listOf(rule),
            rejectReason = reason.take(MAX_REASON_CHARS),
            detectedApis = emptyList(),
            overDeclared = emptyList(),
            undeclaredUse = emptyList(),
            triggerPermissions = emptyList(),
            warnings = emptyList(),
            ruleSetVersion = ruleSetVersion,
        )
    }
}
