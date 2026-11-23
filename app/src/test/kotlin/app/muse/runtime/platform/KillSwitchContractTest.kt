// ASSUMPTION: 設計書 §4.6 のキルスイッチの契約を、Android を起動せずに検証する。
//             - 未初期化の RuntimeBridge は「停止中」と報告し、何もしない（fail-closed）
//             - キルスイッチの解除は明示操作のみ（自動では解除しない）
package app.muse.runtime.platform

import app.muse.runtime.data.remote.SyncOutcome
import app.muse.runtime.platform.alarm.ExactAlarmStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KillSwitchContractTest {

    @Test
    fun `未初期化は停止中として扱う`() {
        assertTrue(UninitializedRuntime.isHalted)
    }

    @Test
    fun `未初期化は同期しない`() {
        val outcome = runBlocking { UninitializedRuntime.onPeriodicSync("test") }
        assertTrue(outcome is SyncOutcome.Skipped)
    }

    @Test
    fun `未初期化はアラームを登録しない`() {
        assertNull(runBlocking { UninitializedRuntime.scheduleNextAlarm() })
    }

    @Test
    fun `未初期化はイベントを投稿しない`() {
        val count = runBlocking { UninitializedRuntime.emitFromScript(0, "a.b", emptyMap()) }
        assertEquals(0, count)
    }

    @Test
    fun `未初期化のウォッチドッグは修復しない`() {
        val report = runBlocking { UninitializedRuntime.onWatchdog() }
        assertEquals(false, report.serviceRunning)
        assertEquals(false, report.alarmRegistered)
        assertTrue(report.repairs.isEmpty())
    }

    @Test
    fun `未初期化は正確なアラームの可否を報告しない`() {
        assertEquals(ExactAlarmStatus.NOT_APPLICABLE, UninitializedRuntime.exactAlarmStatus())
    }

    @Test
    fun `Holder は未設定なら UninitializedRuntime を返す`() {
        RuntimeBridgeHolder.reset()
        assertTrue(runBlocking { RuntimeBridgeHolder.get() } === UninitializedRuntime)
    }

    @Test
    fun `Holder は設定後は同じ実装を返す`() {
        RuntimeBridgeHolder.reset()
        val fake = FakeRuntime()
        RuntimeBridgeHolder.install { fake }
        assertTrue(runBlocking { RuntimeBridgeHolder.get() } === fake)
        assertTrue(runBlocking { RuntimeBridgeHolder.get() } === fake)
        RuntimeBridgeHolder.reset()
    }

    @Test
    fun `キルスイッチ後は停止中を報告する`() {
        val fake = FakeRuntime()
        RuntimeBridgeHolder.install { fake }
        runBlocking { fake.killSwitch() }
        assertTrue(fake.isHalted)
        runBlocking { fake.resumeFromKillSwitch() }
        assertTrue(!fake.isHalted)
        RuntimeBridgeHolder.reset()
    }

    private class FakeRuntime : RuntimeBridge {
        private var halted = false

        override suspend fun onServiceStarted() = Unit
        override suspend fun onServiceStopped() = Unit
        override suspend fun onBoot() = Unit
        override suspend fun onTimeChanged() = Unit
        override suspend fun onAlarmFired(kind: String, triggerId: Long?, revisionId: Long?, triggerType: String?) = Unit
        override suspend fun onPeriodicSync(reason: String): SyncOutcome = SyncOutcome.Skipped("fake")
        override suspend fun onWatchdog(): WatchdogReport = WatchdogReport(
            serviceRunning = true,
            alarmRegistered = true,
            exactAlarmStatus = ExactAlarmStatus.ALLOWED,
            lastSyncSuccessAt = null,
            consecutiveFailures = 0,
            repairs = emptyList(),
        )
        override suspend fun scheduleNextAlarm() = null
        override suspend fun killSwitch() {
            halted = true
        }
        override suspend fun resumeFromKillSwitch() {
            halted = false
        }
        override val isHalted: Boolean get() = halted
        override fun exactAlarmStatus(): ExactAlarmStatus = ExactAlarmStatus.ALLOWED
        override suspend fun emitFromScript(parentDepth: Int, fullyQualifiedName: String, payload: Map<String, Any?>): Int = 0
        override suspend fun postEvent(event: app.muse.runtime.core.MuseEvent): Int = 0
        override suspend fun pendingApprovalCount(): Int = 0
        override suspend fun applyRetention() = Unit
    }
}
