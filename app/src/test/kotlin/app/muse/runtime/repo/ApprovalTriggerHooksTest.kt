// ASSUMPTION: P7 で見つけた配線漏れ（承認してもトリガーが登録されず、Tier 1/2 の時刻系トリガーが
//             発火しない／同期後に承認通知が出ない）の再発防止。
//             承認結果 → トリガー登録／解除の対応を、DB に依存しない層で固定する。
package app.muse.runtime.repo

import app.muse.runtime.core.Tier
import app.muse.runtime.data.repo.ApprovalTriggerHooks
import app.muse.runtime.security.ApprovalResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ApprovalTriggerHooksTest {

    private val activated = ApprovalResult.Activated(revisionId = 7L, tier = Tier.ELEVATED, permissions = listOf("alarm.schedule"))
    private val rejected = ApprovalResult.Rejected(revisionId = 7L)
    private val failed = ApprovalResult.Failed("nope")

    @Test
    fun `承認成功で onApproved が 1 回呼ばれる`() {
        var calls = 0
        var capturedRevision = -1L
        val hooks = ApprovalTriggerHooks(
            onApproved = { revisionId, _ -> calls++; capturedRevision = revisionId },
            clock = { 0L },
        )
        runBlocking { hooks.afterApprove(7L, activated) }
        assertEquals(1, calls)
        assertEquals(7L, capturedRevision)
    }

    @Test
    fun `承認失敗では onApproved を呼ばない`() {
        var calls = 0
        val hooks = ApprovalTriggerHooks(onApproved = { _, _ -> calls++ }, clock = { 0L })
        runBlocking { hooks.afterApprove(7L, failed) }
        assertEquals(0, calls)
    }

    @Test
    fun `onApproved に現在時刻を渡す`() {
        var capturedNow = -1L
        val hooks = ApprovalTriggerHooks(
            onApproved = { _, now -> capturedNow = now },
            clock = { 1_700_000_000_000L },
        )
        runBlocking { hooks.afterApprove(7L, activated) }
        assertEquals(1_700_000_000_000L, capturedNow)
    }

    @Test
    fun `onApproved が例外を投げても外へ漏れない`() {
        val hooks = ApprovalTriggerHooks(onApproved = { _, _ -> error("boom") }, clock = { 0L })
        runBlocking { hooks.afterApprove(7L, activated) }
        assertTrue(true)
    }

    @Test
    fun `拒否で onRevoked が呼ばれる`() {
        var calls = 0
        val hooks = ApprovalTriggerHooks(onRevoked = { calls++ }, clock = { 0L })
        runBlocking { hooks.afterReject(7L, rejected) }
        assertEquals(1, calls)
    }

    @Test
    fun `拒否が Failed なら onRevoked を呼ばない`() {
        var calls = 0
        val hooks = ApprovalTriggerHooks(onRevoked = { calls++ }, clock = { 0L })
        runBlocking { hooks.afterReject(7L, failed) }
        assertEquals(0, calls)
    }

    @Test
    fun `取消で onRevoked が呼ばれる`() {
        var calls = 0
        val hooks = ApprovalTriggerHooks(onRevoked = { calls++ }, clock = { 0L })
        runBlocking { hooks.afterRevoke(activeRevisionId = 11L, affectedRows = 1) }
        assertEquals(1, calls)
    }

    @Test
    fun `取消の対象が無ければ onRevoked を呼ばない`() {
        var calls = 0
        val hooks = ApprovalTriggerHooks(onRevoked = { calls++ }, clock = { 0L })
        runBlocking { hooks.afterRevoke(activeRevisionId = null, affectedRows = 0) }
        assertEquals(0, calls)
    }

    @Test
    fun `取消で 0 行なら onRevoked を呼ばない`() {
        var calls = 0
        val hooks = ApprovalTriggerHooks(onRevoked = { calls++ }, clock = { 0L })
        runBlocking { hooks.afterRevoke(activeRevisionId = 11L, affectedRows = 0) }
        assertEquals(0, calls)
    }

    @Test
    fun `onRevoked が例外を投げても外へ漏れない`() {
        val hooks = ApprovalTriggerHooks(onRevoked = { error("boom") }, clock = { 0L })
        runBlocking { hooks.afterRevoke(activeRevisionId = 11L, affectedRows = 1) }
        assertTrue(true)
    }
}
