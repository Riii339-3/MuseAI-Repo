// ASSUMPTION: 設計書 §4.4 の承認フローを実装する。UI（BiometricPrompt）は P6 の ApprovalActivity が担い、
//             ここは「認証結果を受け取った後の検証・書き込み」に限定する（端末認証そのものは持たない）。
// ASSUMPTION: ステップ4の再解析は StaticAnalyzer を注入して実行し、required_permissions が
//             DB と一致することを確認する。解析器や BridgeRegistry の Tier 表が無い場合は fail-closed（中止）。
// ASSUMPTION: 「旧 ACTIVE を SUPERSEDED にする」「approval_records 追記」「entry.active_revision_id 更新」は
//             1 つの DB トランザクション（withTransaction）で行う。
// ASSUMPTION: approve() は「表示したハッシュ」と DB の内容の再計算値を比較し、不一致なら
//             APPROVAL_TOCTOU を記録して中止する（status は変更しない）。
// ASSUMPTION: 承認失敗（認証失敗・TOCTOU・解析不一致）はすべて Result.failure で返し、
//             状態を一切書き換えない（fail-closed）。
package app.muse.runtime.security

import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.core.StatusMachine
import app.muse.runtime.core.Tier
import app.muse.runtime.data.db.MuseDatabase
import app.muse.runtime.data.db.entity.ApprovalRecordEntity
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.security.analysis.AnalysisResult
import app.muse.runtime.security.analysis.StaticAnalyzer
import androidx.room.withTransaction
import java.util.Base64

/**
 * 端末認証の結果（設計書 §4.4-4）。
 */
data class AuthResult(
    val kind: Kind,
    val succeeded: Boolean,
) {
    enum class Kind {
        /** 生体認証（BIOMETRIC_STRONG）。 */
        BIOMETRIC,

        /** 端末資格情報（PIN/パターン/パスワード）。Tier 1 のみ許可。 */
        DEVICE_CREDENTIAL,
    }

    companion object {
        fun biometricSuccess(): AuthResult = AuthResult(Kind.BIOMETRIC, true)

        fun credentialSuccess(): AuthResult = AuthResult(Kind.DEVICE_CREDENTIAL, true)

        fun failed(kind: Kind): AuthResult = AuthResult(kind, false)
    }
}

/** 承認操作の結果。 */
sealed interface ApprovalResult {
    /** 承認され ACTIVE になった。 */
    data class Activated(val revisionId: Long, val tier: Tier, val permissions: List<String>) : ApprovalResult

    /** 拒否された（状態は変更しない・REJECTED_USER へ）。 */
    data class Rejected(val revisionId: Long) : ApprovalResult

    /** 承認できなかった（状態は変更しない）。 */
    data class Failed(val reason: String) : ApprovalResult
}

/**
 * 承認の検証と反映（設計書 §4.4 / INV-5・INV-7）。
 */
interface ApprovalManager {
    suspend fun approve(revisionId: Long, displayedSha256: String, auth: AuthResult): ApprovalResult

    suspend fun reject(revisionId: Long): ApprovalResult

    suspend fun revoke(entryId: EntryId): Int
}

/**
 * 標準実装。
 *
 * @param analyzer 承認前の再解析（設計書 §4.4-3）。null は fail-closed で承認不可。
 *                INV-2: Tier 表は analyzer の構築時に BridgeRegistry から注入される。
 * @param appVersionCode 監査記録用
 * @param tierTwoValidityMillis Tier 2 の承認期限（既定 90 日、設計書 §2.2）
 */
class DefaultApprovalManager(
    private val database: MuseDatabase,
    private val analyzer: StaticAnalyzer?,
    private val mac: KeystoreMac,
    private val securityEvents: SecurityEventLogger,
    private val appVersionCode: Int,
    private val clock: () -> Long = System::currentTimeMillis,
    private val tierTwoValidityMillis: Long = TIER_TWO_VALIDITY_MILLIS,
) : ApprovalManager {

    override suspend fun approve(revisionId: Long, displayedSha256: String, auth: AuthResult): ApprovalResult {
        // ---- 事前条件: 認証成功 ----
        if (!auth.succeeded) return ApprovalResult.Failed("authentication failed")

        // ---- 1. DB から再読込し status == PENDING_APPROVAL を確認 ----
        val revision = database.scriptRevisionDao().getById(revisionId)
            ?: return ApprovalResult.Failed("revision not found")
        val entryId = revision.entryId
        if (revision.status != ScriptStatus.PENDING_APPROVAL) {
            return ApprovalResult.Failed("status is not PENDING_APPROVAL: ${revision.status.name}")
        }

        // ---- 2. DB の内容から CanonicalBundle を再計算し displayedSha256 と比較 ----
        val bundle = CanonicalBundle(entryId, revision.code, revision.manifestJson, revision.triggersJson)
        val recomputedHex = HashService.bundleSha256Hex(bundle)
        if (!HashService.constantTimeEqualsHex(recomputedHex, displayedSha256)) {
            securityEvents.log(
                type = SecurityEventEntity.Type.APPROVAL_TOCTOU,
                entryId = entryId.value,
                revisionId = revisionId,
                detail = "displayed hash does not match stored bundle",
            )
            return ApprovalResult.Failed("APPROVAL_TOCTOU")
        }

        // ---- 3. 静的解析を再実行し required_permissions の一致を確認 ----
        val analysis = reanalyze(revision, bundle)
            ?: return ApprovalResult.Failed("static analysis unavailable")
        val requiredPermissions = analysis.requiredPermissions
        val storedPermissions = JsonArrayCodec.decodeStringListOrNull(revision.requiredPermissionsJson).orEmpty()
        if (requiredPermissions != storedPermissions) {
            securityEvents.log(
                type = SecurityEventEntity.Type.STATIC_REJECT,
                entryId = entryId.value,
                revisionId = revisionId,
                detail = "required permissions changed between ingest and approval",
            )
            return ApprovalResult.Failed("required permissions mismatch")
        }
        if (!analysis.isAccepted) {
            return ApprovalResult.Failed("analysis rejected: ${analysis.rejectReason ?: analysis.rejectedBy.joinToString()}")
        }

        // ---- 4. 端末認証の種別検証 ----
        val tier = try {
            Tier.fromLevel(revision.requiredTier)
        } catch (e: IllegalArgumentException) {
            return ApprovalResult.Failed("invalid required tier")
        }
        if (tier.requiresBiometricOnly && auth.kind != AuthResult.Kind.BIOMETRIC) {
            return ApprovalResult.Failed("Tier 2 requires biometric authentication")
        }
        if (tier.requiresUserApproval && !auth.succeeded) {
            return ApprovalResult.Failed("authentication required")
        }

        // ---- 5. 単一トランザクションで approved_* と ACTIVE、監査、旧状態を更新 ----
        val approvedAt = clock()
        val expiresAt = if (tier == Tier.CRITICAL) approvedAt + tierTwoValidityMillis else null
        val permissionsJson = JsonArrayCodec.encode(requiredPermissions)
        val approvalKind = when (auth.kind) {
            AuthResult.Kind.BIOMETRIC -> ScriptRevisionEntity.APPROVAL_KIND_USER_BIOMETRIC
            AuthResult.Kind.DEVICE_CREDENTIAL -> ScriptRevisionEntity.APPROVAL_KIND_USER_DEVICE_CREDENTIAL
        }
        val macPayload = ApprovalMacPayload.build(
            entryId = entryId,
            revisionId = revisionId,
            approvedBundleSha256Hex = recomputedHex,
            approvedTier = tier.level,
            approvedPermissions = requiredPermissions,
            approvedAt = approvedAt,
            approvalExpiresAt = expiresAt,
        )
        val macBase64 = Base64.getEncoder().encodeToString(mac.sign(macPayload))

        StatusMachine.requireTransition(ScriptStatus.PENDING_APPROVAL, ScriptStatus.ACTIVE, StatusMachine.Actor.APPROVAL_MANAGER)

        val activated = database.withTransaction {
            val updated = database.scriptRevisionDao().activateRevision(
                revisionId = revisionId,
                expectedStatus = ScriptStatus.PENDING_APPROVAL,
                approvalKind = approvalKind,
                approvedTier = tier.level,
                approvedPermissionsJson = permissionsJson,
                approvedBundleSha256 = recomputedHex,
                approvedMac = macBase64,
                approvedAt = approvedAt,
                approvalExpiresAt = expiresAt,
            )
            if (updated != 1) return@withTransaction false
            // 新しい ACTIVE と同一 entry の旧 ACTIVE / 旧承認待ちを置換
            database.scriptRevisionDao().supersedeOtherActive(entryId, revisionId, "SUPERSEDED_BY_NEW_APPROVAL")
            database.scriptRevisionDao().supersedeOtherPending(entryId, revisionId, "SUPERSEDED_BY_NEW_APPROVAL")
            database.scriptEntryDao().setActiveRevision(entryId, revisionId, approvedAt)
            database.approvalRecordDao().insert(
                ApprovalRecordEntity(
                    entryId = entryId.value,
                    revisionId = revisionId,
                    decision = ApprovalRecordEntity.DECISION_APPROVED,
                    bundleSha256 = recomputedHex,
                    tier = tier.level,
                    permissionsJson = permissionsJson,
                    authMethod = when (auth.kind) {
                        AuthResult.Kind.BIOMETRIC -> ApprovalRecordEntity.AUTH_BIOMETRIC
                        AuthResult.Kind.DEVICE_CREDENTIAL -> ApprovalRecordEntity.AUTH_DEVICE_CREDENTIAL
                    },
                    appVersionCode = appVersionCode,
                    decidedAt = approvedAt,
                    note = null,
                ),
            )
            true
        }

        return if (activated) {
            ApprovalResult.Activated(revisionId, tier, requiredPermissions)
        } else {
            ApprovalResult.Failed("concurrent modification detected")
        }
    }

    override suspend fun reject(revisionId: Long): ApprovalResult {
        val revision = database.scriptRevisionDao().getById(revisionId)
            ?: return ApprovalResult.Failed("revision not found")
        if (revision.status != ScriptStatus.PENDING_APPROVAL) {
            return ApprovalResult.Failed("status is not PENDING_APPROVAL")
        }
        StatusMachine.requireTransition(ScriptStatus.PENDING_APPROVAL, ScriptStatus.REJECTED_USER, StatusMachine.Actor.APPROVAL_MANAGER)
        val now = clock()
        val updated = database.withTransaction {
            val rows = database.scriptRevisionDao().updateStatus(
                revisionId = revisionId,
                expectedStatus = ScriptStatus.PENDING_APPROVAL,
                newStatus = ScriptStatus.REJECTED_USER,
                reason = "USER_REJECTED",
            )
            if (rows != 1) return@withTransaction false
            database.approvalRecordDao().insert(
                ApprovalRecordEntity(
                    entryId = revision.entryId.value,
                    revisionId = revisionId,
                    decision = ApprovalRecordEntity.DECISION_REJECTED,
                    bundleSha256 = revision.bundleSha256,
                    tier = revision.requiredTier,
                    permissionsJson = revision.requiredPermissionsJson,
                    authMethod = ApprovalRecordEntity.AUTH_NONE,
                    appVersionCode = appVersionCode,
                    decidedAt = now,
                    note = null,
                ),
            )
            true
        }
        return if (updated) ApprovalResult.Rejected(revisionId) else ApprovalResult.Failed("concurrent modification detected")
    }

    override suspend fun revoke(entryId: EntryId): Int {
        val now = clock()
        return database.withTransaction {
            val affected = database.scriptRevisionDao().revokeEntry(entryId, "REVOKED")
            database.scriptEntryDao().clearActiveRevision(entryId, now)
            if (affected > 0) {
                database.approvalRecordDao().insert(
                    ApprovalRecordEntity(
                        entryId = entryId.value,
                        revisionId = 0L,
                        decision = ApprovalRecordEntity.DECISION_REVOKED,
                        bundleSha256 = "",
                        tier = 0,
                        permissionsJson = JsonArrayCodec.encode(emptyList()),
                        authMethod = ApprovalRecordEntity.AUTH_NONE,
                        appVersionCode = appVersionCode,
                        decidedAt = now,
                        note = "entry revoked",
                    ),
                )
            }
            affected
        }
    }

    /**
     * 承認前の再解析（設計書 §4.4-3）。
     *
     * 宣言権限は解析結果の承認範囲に影響しない（§4.3）ため、ここでは空で渡す。
     * トリガー種別はリビジョンに保存した `triggers` 行から取る（Ingestor が同一トランザクションで書く）。
     */
    private suspend fun reanalyze(revision: ScriptRevisionEntity, bundle: CanonicalBundle): AnalysisResult? {
        val analyzer = analyzer ?: return null
        val triggerTypes = database.triggerDao().listByRevision(revision.revisionId).map { it.type }
        return analyzer.analyze(bundle.code, emptyList(), triggerTypes)
    }

    /** 承認期限（Tier 2）の既定値。 */
    companion object {
        const val TIER_TWO_VALIDITY_MILLIS: Long = 90L * 24 * 60 * 60 * 1000
    }
}
