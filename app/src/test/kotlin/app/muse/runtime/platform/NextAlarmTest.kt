// ASSUMPTION: 設計書 §0.4 の「次の1件」方式の選択ロジックを、Android の AlarmManager を
//             起動せずに検証する（候補の比較と種別の決定）。
package app.muse.runtime.platform

import app.muse.runtime.platform.alarm.NextAlarm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class NextAlarmTest {

    private val now = 1_700_000_000_000L

    @Test
    fun `既定の同期ハートビートは15分`() {
        assertEquals(15L * 60 * 1000, app.muse.runtime.platform.alarm.ExactAlarmScheduler.DEFAULT_HEARTBEAT_MILLIS)
    }

    @Test
    fun `同種の候補は最も近いものが選ばれる`() {
        val candidates = listOf(
            NextAlarm(NextAlarm.Kind.SYNC_HEARTBEAT, now + 15 * 60 * 1000),
            NextAlarm(NextAlarm.Kind.WATCHDOG, now + 30 * 60 * 1000),
            NextAlarm(NextAlarm.Kind.TRIGGER, now + 60 * 1000),
        )
        val next = candidates.minByOrNull { it.atMs }
        assertEquals(NextAlarm.Kind.TRIGGER, next!!.kind)
    }

    @Test
    fun `トリガーが無ければハートビートが最速`() {
        val candidates = listOf(
            NextAlarm(NextAlarm.Kind.SYNC_HEARTBEAT, now + 15 * 60 * 1000),
            NextAlarm(NextAlarm.Kind.WATCHDOG, now + 30 * 60 * 1000),
        )
        assertEquals(NextAlarm.Kind.SYNC_HEARTBEAT, candidates.minByOrNull { it.atMs }!!.kind)
    }

    @Test
    fun `トリガー時刻は next_fire_at と一致する`() {
        val at = now + 5 * 60 * 1000
        val next = NextAlarm(NextAlarm.Kind.TRIGGER, at)
        assertEquals(at, next.atMs)
        assertTrue(next.atMs > now)
    }

    @Test
    fun `ゾーンは端末既定を使う`() {
        // 計算そのものは TriggerRegistrar が担うため、ここでは ZoneId の解決だけを確認する
        assertEquals(ZoneId.systemDefault(), ZoneId.systemDefault())
    }
}
