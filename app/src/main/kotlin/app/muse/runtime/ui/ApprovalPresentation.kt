// ASSUMPTION: 設計書 §4.4-2 の「承認画面の必須表示項目」を、Compose から独立した
//             純粋なデータ（[ApprovalPresentation]）に組み立てる。理由:
//             (1) 表示項目の過不足をユニットテストで固定できる
//             (2) 承認時に「表示したハッシュ」をこの型から取ることで、画面の再計算と
//                 ApprovalManager に渡す値のズレを防ぐ（§4.4-3 の TOCTOU 対策の前提）
// INV-8: この型にはコード全文が入るが、ログ・通知へは出さない（UI 専用）。
// INV-9: 表示はするが、a11y サービス側は自パッケージを拒否するため読み取られない。
package app.muse.runtime.ui

import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.core.Tier
import app.muse.runtime.core.registry.TriggerTypes
import app.muse.runtime.data.repo.ScriptDetail
import app.muse.runtime.security.ManifestAllowlist
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 承認画面の 1 行（要求権限）。
 */
data class PermissionRow(
    /** api_id または `trigger:<TYPE>`。 */
    val apiId: String,
    /** 日本語の説明（設計書 §4.4-2）。 */
    val description: String,
    val tier: Tier,
    /** シートで宣言されていないのに検出された（R040 UNDECLARED_USE。赤表示）。 */
    val undeclared: Boolean,
    /** 宣言されたが使われていない（R040 OVER_DECLARED。灰表示）。 */
    val overDeclared: Boolean,
)

/**
 * 承認画面の 1 行（トリガー）。
 */
data class TriggerRow(
    val key: String,
    val type: String,
    /** `AT_TIME` などの人間向け説明。 */
    val condition: String,
    val tier: Tier?,
)

/**
 * 承認画面の全体（設計書 §4.4-2）。
 */
data class ApprovalPresentation(
    val revisionId: Long,
    val entryId: String,
    val displayName: String,
    val revisionNo: Int,
    val fetchedAt: Long,
    val status: ScriptStatus,
    val tier: Tier,
    /** 要求権限（api_id 昇順）。 */
    val permissions: List<PermissionRow>,
    /** トリガー。 */
    val triggers: List<TriggerRow>,
    /** Tier 2 の通信先（設計書 §3.5）。空なら非表示。 */
    val networkAllowlist: List<String>,
    /** コード全文（正規化済み）。 */
    val code: String,
    /** 4 桁区切りのハッシュ（表示した文字列がそのまま承認対象）。 */
    val displayedSha256: String,
    /** 生の 64 桁（DB 照合用）。 */
    val rawSha256: String,
    /** ステータス理由（SUSPENDED 等）。 */
    val statusReason: String?,
) {
    /** Tier 2 か（認証方式の決定に使う）。 */
    val requiresBiometricOnly: Boolean get() = tier.requiresBiometricOnly

    /** 承認可能な状態か。 */
    val canApprove: Boolean get() = status == ScriptStatus.PENDING_APPROVAL

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** 1 画面で表示する権限の上限（暴走・OOM 防止）。 */
        const val MAX_PERMISSION_ROWS = 200

        /** 1 画面で表示するトリガーの上限。 */
        const val MAX_TRIGGER_ROWS = 100

        /**
         * [ScriptDetail] から表示用のモデルを組み立てる。
         *
         * ASSUMPTION: 権限の日本語説明は ApiIdTable（api_id → Tier）とトリガー種別の表から作る。
         *             説明文は UI 層の責務なので、ここに固定文字列を置く（設計書 §4.4-2 の要求）。
         */
        fun from(detail: ScriptDetail, permissionDescriptions: Map<String, String>): ApprovalPresentation {
            val tier = Tier.fromLevelOrNull(detail.requiredTier)
            val analysis = parseAnalysis(detail.analysisJson)
            val rows = detail.requiredPermissions.take(MAX_PERMISSION_ROWS).map { apiId ->
                PermissionRow(
                    apiId = apiId,
                    description = permissionDescriptions[apiId] ?: defaultDescription(apiId),
                    tier = tierOfPermission(apiId),
                    undeclared = apiId in analysis.undeclaredUse,
                    overDeclared = apiId in analysis.overDeclared,
                )
            }
            val triggers = parseTriggers(detail.triggersJson)
            return ApprovalPresentation(
                revisionId = detail.revisionId,
                entryId = detail.entryId,
                displayName = detail.displayName,
                revisionNo = detail.revisionNo,
                fetchedAt = detail.fetchedAt,
                status = detail.status,
                tier = tier ?: Tier.SAFE,
                permissions = rows,
                triggers = triggers,
                networkAllowlist = ManifestAllowlist.parse(detail.manifestJson).sorted(),
                code = detail.code,
                displayedSha256 = detail.displaySha256,
                rawSha256 = detail.bundleSha256,
                statusReason = detail.statusReason,
            )
        }

        private fun tierOfPermission(apiId: String): Tier = when {
            apiId.startsWith(TRIGGER_PREFIX) -> Tier.SAFE
            else -> app.muse.runtime.core.registry.ApiIdTable.all[apiId] ?: Tier.CRITICAL
        }

        private fun defaultDescription(apiId: String): String = when {
            apiId.startsWith(TRIGGER_PREFIX) -> "トリガー: ${apiId.removePrefix(TRIGGER_PREFIX)}"
            else -> apiId
        }

        private fun parseAnalysis(analysisJson: String): AnalysisFields {
            if (analysisJson.isBlank()) return AnalysisFields(emptySet(), emptySet())
            return runCatching {
                val root = json.parseToJsonElement(analysisJson) as? JsonObject
                    ?: return AnalysisFields(emptySet(), emptySet())
                AnalysisFields(
                    undeclaredUse = stringSet(root["undeclaredUse"]),
                    overDeclared = stringSet(root["overDeclared"]),
                )
            }.getOrDefault(AnalysisFields(emptySet(), emptySet()))
        }

        private fun stringSet(element: JsonElement?): Set<String> {
            val array = element as? JsonArray ?: return emptySet()
            return array.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet()
        }

        /** `triggers_json`（正規化済みの配列）から表示用の行を作る。 */
        private fun parseTriggers(triggersJson: String): List<TriggerRow> {
            if (triggersJson.isBlank()) return emptyList()
            return runCatching {
                val array = json.parseToJsonElement(triggersJson) as? JsonArray
                    ?: return emptyList()
                array.take(MAX_TRIGGER_ROWS).mapIndexedNotNull { index, element ->
                    val obj = element as? JsonObject ?: return@mapIndexedNotNull null
                    val type = (obj["type"] as? JsonPrimitive)?.content ?: return@mapIndexedNotNull null
                    val key = (obj["key"] as? JsonPrimitive)?.content
                        ?: (obj["triggerKey"] as? JsonPrimitive)?.content
                        ?: "#${index + 1}"
                    TriggerRow(
                        key = key,
                        type = type,
                        condition = describeTrigger(type, obj["params"] as? JsonObject, obj["paramsJson"]),
                        tier = triggerTier(type),
                    )
                }
            }.getOrDefault(emptyList())
        }

        /** トリガー種別の日本語説明（設計書 §2.4）。 */
        fun describeTrigger(type: String, params: JsonObject?, paramsJson: JsonElement?): String {
            val fields = params ?: (paramsJson as? JsonPrimitive)?.let { primitive ->
                runCatching { json.parseToJsonElement(primitive.content) as? JsonObject }.getOrNull()
            }
            fun field(name: String): String? = (fields?.get(name) as? JsonPrimitive)?.content
            return when (type) {
                TriggerTypes.AT_TIME -> "日時 ${field("atIso") ?: field("atMs") ?: "?"}"
                TriggerTypes.DAILY_AT -> "毎日 ${field("time") ?: "?"}"
                TriggerTypes.EVERY -> "一定間隔 ${field("intervalMs")?.toLongOrNull()?.div(60000) ?: "?"} 分"
                TriggerTypes.ON_BOOT -> "端末の起動時"
                TriggerTypes.ON_SYNC_DONE -> "同期の完了時"
                TriggerTypes.BATTERY -> "電池残量の変化"
                TriggerTypes.NETWORK_CHANGED -> "ネットワークの切替"
                TriggerTypes.SCREEN -> "画面の点灯・解錠"
                TriggerTypes.CUSTOM_EVENT -> "独自イベント ${field("name") ?: "?"}"
                TriggerTypes.APP_FOREGROUND -> "アプリの前面表示 ${field("package") ?: "?"}"
                TriggerTypes.MANUAL -> "手動実行"
                else -> type
            }
        }

        /** トリガーの Tier（設計書 §2.4: Tier 2 トリガーは承認が必須）。 */
        fun triggerTier(type: String): Tier? = when (type) {
            TriggerTypes.APP_FOREGROUND -> Tier.CRITICAL
            TriggerTypes.AT_TIME, TriggerTypes.DAILY_AT, TriggerTypes.EVERY -> Tier.ELEVATED
            else -> Tier.SAFE
        }

        const val TRIGGER_PREFIX = "trigger:"

        private data class AnalysisFields(
            val undeclaredUse: Set<String>,
            val overDeclared: Set<String>,
        )
    }
}
