// ASSUMPTION: 設計書 §2.4 の BATTERY / NETWORK_CHANGED / SCREEN の判定規則のうち、
//             Android API に依存しない純粋な部分をユニットテストで固定する。
//             （受信機の登録そのものは実機・instrumented の領域）
package app.muse.runtime.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryAndNetworkRulesTest {

    @Test
    fun `充電中は CHARGING`() {
        assertEquals(BatteryState.CHARGING, BatteryState.of(percent = 10, charging = true))
    }

    @Test
    fun `20パーセント未満は LOW`() {
        assertEquals(BatteryState.LOW, BatteryState.of(percent = 19, charging = false))
    }

    @Test
    fun `20パーセントは OK`() {
        assertEquals(BatteryState.OK, BatteryState.of(percent = 20, charging = false))
    }

    @Test
    fun `below 指定は下回ったときだけ一致`() {
        val params = BatteryParams(below = 15)
        assertTrue(BatteryState.LOW.matches(params, percent = 14, charging = false))
        assertFalse(BatteryState.LOW.matches(params, percent = 15, charging = false))
    }

    @Test
    fun `above 指定は上回ったときだけ一致`() {
        val params = BatteryParams(above = 80)
        assertTrue(BatteryState.OK.matches(params, percent = 90, charging = false))
        assertFalse(BatteryState.OK.matches(params, percent = 70, charging = false))
    }

    @Test
    fun `充電中は below 条件に一致しない`() {
        assertFalse(BatteryState.CHARGING.matches(BatteryParams(below = 90), percent = 10, charging = true))
    }

    @Test
    fun `ネットワーク種別の文字列は設計書どおり`() {
        assertEquals("wifi", NetworkType.WIFI.value)
        assertEquals("cellular", NetworkType.CELLULAR.value)
        assertEquals("none", NetworkType.NONE.value)
    }

    @Test
    fun `未知のネットワーク種別は NONE`() {
        assertEquals(NetworkType.NONE, NetworkType.ofRaw("bluetooth"))
        assertEquals(NetworkType.NONE, NetworkType.ofRaw(null))
        assertEquals(NetworkType.WIFI, NetworkType.ofRaw("wifi"))
    }

    @Test
    fun `画面状態の文字列は設計書どおり`() {
        assertEquals("on", ScreenState.ON.value)
        assertEquals("off", ScreenState.OFF.value)
        assertEquals("unlocked", ScreenState.UNLOCKED.value)
    }

    @Test
    fun `未知の画面アクションは null`() {
        assertNull(ScreenState.ofAction("android.intent.action.SOMETHING"))
    }
}
