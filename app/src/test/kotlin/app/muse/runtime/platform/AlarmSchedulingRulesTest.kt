// ASSUMPTION: 設計書 §0.4 の「次の1件」方式のうち、Android を起動せずに決められる部分を検証する。
//             - 時刻系トリガーは setAlarmClock、それ以外は setExactAndAllowWhileIdle
//             - 次回が過去（cross）になったら「今」に丸める（過去時刻で登録しない）
//             - どの候補も無いときはハートビート（15 分）を使う
package app.muse.runtime.platform

import app.muse.runtime.platform.alarm.ExactAlarmScheduler
import app.muse.runtime.platform.alarm.NextAlarm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmSchedulingRulesTest {

    @Test
    fun `トリガー種別は時刻系だけ setAlarmClock`() {
        // AT_TIME / DAILY_AT / EVERY は「ユーザーに見える時刻約束」なので setAlarmClock を使う
        assertTrue(ExactAlarmScheduler.isClockTriggerType("AT_TIME"))
        assertTrue(ExactAlarmScheduler.isClockTriggerType("DAILY_AT"))
        assertTrue(ExactAlarmScheduler.isClockTriggerType("EVERY"))
    }

    @Test
    fun `イベント系は setAlarmClock を使わない`() {
        listOf("BATTERY", "NETWORK_CHANGED", "SCREEN", "APP_FOREGROUND", "ON_SYNC_DONE", "ON_SYNC_FAILED")
            .forEach { assertTrue("$it", !ExactAlarmScheduler.isClockTriggerType(it)) }
    }

    @Test
    fun `過去の時刻は now に丸める`() {
        val now = 1_000L
        assertEquals(now, ExactAlarmScheduler.normalizeAtMs(atMs = 500L, now = now))
    }

    @Test
    fun `未来の時刻はそのまま`() {
        assertEquals(2_000L, ExactAlarmScheduler.normalizeAtMs(atMs = 2_000L, now = 1_000L))
    }

    @Test
    fun `候補が空ならハートビート`() {
        val now = 1_000L
        val next = ExactAlarmScheduler.pickNext(emptyList(), now)
        assertEquals(NextAlarm.Kind.SYNC_HEARTBEAT, next.kind)
        assertEquals(now + ExactAlarmScheduler.DEFAULT_HEARTBEAT_MILLIS, next.atMs)
    }

    @Test
    fun `候補があれば最速を選ぶ`() {
        val now = 1_000L
        val candidates = listOf(
            NextAlarm(NextAlarm.Kind.TRIGGER, now + 5_000),
            NextAlarm(NextAlarm.Kind.WATCHDOG, now + 1_000),
        )
        val next = ExactAlarmScheduler.pickNext(candidates, now)
        assertEquals(NextAlarm.Kind.WATCHDOG, next.kind)
    }
}
