// ASSUMPTION: 設計書 §4.5-8 の実行時ゲート。ブリッジ入口で必ず呼ばれる（INV-4）。
// ASSUMPTION: 判定基準は「承認済みリビジョンの approved_permissions に含まれる api_id」のみ
//             （シートの宣言や静解析の検出結果は使わない: INV-3）。
// ASSUMPTION: 未承認 api_id の呼び出しは即座に PERMISSION_VIOLATION を記録し、
//             呼び出し元の実行を停止する（SUSPENDED）。停止の実行は呼び出し側
//             （ExecutionScheduler）が行い、ここでは「停止要求」を返す責務に留める。
// ASSUMPTION: Tier 2 の承認期限切れも入口で検出する（BLOCKED_EXPIRED 相当）。
package app.muse.runtime.security

import app.muse.runtime.core.Tier

/**
 * 権限ゲート（設計書 §4.5 / INV-3・INV-4）。
 *
 * 承認済み api_id の集合に対して [check] を行うだけの純粋な判定器。
 * DB・ログへの副作用は [SecurityEventLogger] を持つ [EnforcingPermissionGate] が担う。
 */
fun interface PermissionGate {
    fun check(apiId: String, tier: Tier): GateDecision
}

/** ゲート判定の結果。 */
sealed interface GateDecision {

    /** 通過。 */
    data object Allowed : GateDecision

    /** 承認外の api_id。 */
    data class Denied(val apiId: String, val reason: DenyReason) : GateDecision

    /** 承認外の理由。 */
    enum class DenyReason {
        /** approved_permissions に無い（INV-3）。 */
        NOT_APPROVED,

        /** 承認が期限切れ（Tier 2）。 */
        EXPIRED,

        /** 承認情報が不完全（fail-closed）。 */
        MISSING_APPROVAL,

        /** トリガー由来の擬似権限が未承認（`trigger:APP_FOREGROUND` 等）。 */
        TRIGGER_NOT_APPROVED,
    }
}

/**
 * 承認済みスナップショットに基づくゲート。
 *
 * INV-1/INV-3: 実行中に DB を読み直さない。実行開始時に確定した [approvedPermissions] を使う。
 */
class ApprovedPermissionGate(
    approvedPermissions: Collection<String>,
    approvedTier: Tier?,
    approvalExpiresAt: Long?,
    private val clock: () -> Long = System::currentTimeMillis,
) : PermissionGate {

    private val approved: Set<String> = approvedPermissions.toSet()
    private val tier: Tier? = approvedTier
    private val expiresAt: Long? = approvalExpiresAt

    override fun check(apiId: String, tier: Tier): GateDecision {
        if (this.tier == null) {
            return GateDecision.Denied(apiId, GateDecision.DenyReason.MISSING_APPROVAL)
        }
        // 承認された最大 Tier を超える要求は（静的解析の取りこぼし対策として）拒否する
        if (tier.level > this.tier.level) {
            return GateDecision.Denied(apiId, GateDecision.DenyReason.NOT_APPROVED)
        }
        if (tier == Tier.CRITICAL && expiresAt != null && clock() >= expiresAt) {
            return GateDecision.Denied(apiId, GateDecision.DenyReason.EXPIRED)
        }
        return if (apiId in approved) GateDecision.Allowed else GateDecision.Denied(apiId, GateDecision.DenyReason.NOT_APPROVED)
    }

    /** トリガー擬似権限（`trigger:<TYPE>`）の承認確認。 */
    fun checkTrigger(triggerType: String): GateDecision {
        val pseudo = "trigger:$triggerType"
        return if (pseudo in approved) GateDecision.Allowed else GateDecision.Denied(pseudo, GateDecision.DenyReason.TRIGGER_NOT_APPROVED)
    }

    /** 承認済み api_id（表示・監査用のコピー）。 */
    fun approvedApiIds(): Set<String> = approved
}
