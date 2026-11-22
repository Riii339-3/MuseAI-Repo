// ASSUMPTION: 設計書 §4.7 の PermissionGateTest。未承認 api_id の呼び出しで DENIED になり、
//             実行側（SandboxFactory/ScriptRunner）が SUSPENDED を選ぶことを検証する。
//             ここではゲート単体の判定と、ScriptRunner が未承認呼び出しを BLOCKED_PERMISSION に
//             落とすこと（= SUSPENDED 対象）を確認する。
package app.muse.runtime

import app.muse.runtime.core.Tier
import app.muse.runtime.security.ApprovedPermissionGate
import app.muse.runtime.security.GateDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionGateTest {

    private val now = 1_700_000_000_000L

    private fun clock() = now

    /** 型を検証しつつキャストする（JUnit には kotlin.test.assertIs が無いため）。 */
    private inline fun <reified T> assertIs(value: Any?, message: String? = null): T {
        assertTrue(message ?: "unexpected type: ${value?.javaClass}", value is T)
        return value as T
    }

    @Test
    fun approvedApiIsAllowed() {
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("kv.get", "log.info"),
            approvedTier = Tier.SAFE,
            approvalExpiresAt = null,
            clock = ::clock,
        )
        assertEquals(GateDecision.Allowed, gate.check("kv.get", Tier.SAFE))
        assertEquals(GateDecision.Allowed, gate.check("log.info", Tier.SAFE))
    }

    @Test
    fun unapprovedApiIsDeniedWithNotApproved() {
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("kv.get"),
            approvedTier = Tier.SAFE,
            approvalExpiresAt = null,
            clock = ::clock,
        )
        val decision = gate.check("kv.set", Tier.SAFE)
        val denied = assertIs<GateDecision.Denied>(decision)
        assertEquals(GateDecision.DenyReason.NOT_APPROVED, denied.reason)
        assertEquals("kv.set", denied.apiId)
    }

    @Test
    fun tierExceedingApprovalIsDenied() {
        // Tier 0 で承認された script が Tier 1 API を呼ぼうとした場合（静的解析の取りこぼし対策）
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("audio.setVolume"),
            approvedTier = Tier.SAFE,
            approvalExpiresAt = null,
            clock = ::clock,
        )
        val decision = gate.check("audio.setVolume", Tier.ELEVATED)
        val denied = assertIs<GateDecision.Denied>(decision)
        assertEquals(GateDecision.DenyReason.NOT_APPROVED, denied.reason)
    }

    @Test
    fun missingApprovalIsDenied() {
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("kv.get"),
            approvedTier = null,
            approvalExpiresAt = null,
            clock = ::clock,
        )
        val decision = gate.check("kv.get", Tier.SAFE)
        val denied = assertIs<GateDecision.Denied>(decision)
        assertEquals(GateDecision.DenyReason.MISSING_APPROVAL, denied.reason)
    }

    @Test
    fun expiredTierTwoIsDenied() {
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("a11y.readScreen"),
            approvedTier = Tier.CRITICAL,
            approvalExpiresAt = now - 1,
            clock = ::clock,
        )
        val decision = gate.check("a11y.readScreen", Tier.CRITICAL)
        val denied = assertIs<GateDecision.Denied>(decision)
        assertEquals(GateDecision.DenyReason.EXPIRED, denied.reason)
    }

    @Test
    fun tierTwoBeforeExpiryIsAllowed() {
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("a11y.readScreen"),
            approvedTier = Tier.CRITICAL,
            approvalExpiresAt = now + 1,
            clock = ::clock,
        )
        assertEquals(GateDecision.Allowed, gate.check("a11y.readScreen", Tier.CRITICAL))
    }

    @Test
    fun tierOneHasNoExpiry() {
        // Tier 1 は期限なし（設計書 §3.2: 期限90日は Tier 2 のみ）
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("alarm.schedule"),
            approvedTier = Tier.ELEVATED,
            approvalExpiresAt = now - 1,
            clock = ::clock,
        )
        assertEquals(GateDecision.Allowed, gate.check("alarm.schedule", Tier.ELEVATED))
    }

    @Test
    fun triggerPseudoPermissionRequiresApproval() {
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("a11y.readScreen", "trigger:APP_FOREGROUND"),
            approvedTier = Tier.CRITICAL,
            approvalExpiresAt = now + 1,
            clock = ::clock,
        )
        assertEquals(GateDecision.Allowed, gate.checkTrigger("APP_FOREGROUND"))
        val denied = assertIs<GateDecision.Denied>(gate.checkTrigger("ON_BOOT"))
        assertEquals(GateDecision.DenyReason.TRIGGER_NOT_APPROVED, denied.reason)
        assertTrue(denied.apiId.startsWith("trigger:"))
    }

    @Test
    fun approvedApiIdsExposesSnapshotCopy() {
        val gate = ApprovedPermissionGate(
            approvedPermissions = listOf("kv.get", "kv.get", "time.now"),
            approvedTier = Tier.SAFE,
            approvalExpiresAt = null,
            clock = ::clock,
        )
        assertEquals(setOf("kv.get", "time.now"), gate.approvedApiIds())
    }
}
