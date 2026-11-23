// ASSUMPTION: 設計書 §3.3 の通知 id 規則を Android を起動せずに検証する。
//             常駐通知（1..4）とスクリプト通知（10_000 以上）の帯域が絶対に交わらないことを固定する。
package app.muse.runtime.platform

import app.muse.runtime.platform.notification.Notifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifierIdRulesTest {

    @Test
    fun `要求 id は帯域内に写像される`() {
        assertEquals(Notifier.scriptIdBase + 5, Notifier.scriptNotificationId(1L, "t", 5))
    }

    @Test
    fun `要求 id が大きくても帯域を超えない`() {
        val id = Notifier.scriptNotificationId(1L, "t", Int.MAX_VALUE)
        assertTrue("id=$id must be within band", id >= Notifier.scriptIdBase && id <= Notifier.scriptIdBase + 9_999)
    }

    @Test
    fun `null は自動採番になる`() {
        val id = Notifier.scriptNotificationId(3L, "hello", null)
        assertTrue(id >= Notifier.scriptIdBase)
    }

    @Test
    fun `自動採番は同じ入力で同じ id`() {
        assertEquals(
            Notifier.scriptNotificationId(7L, "same", null),
            Notifier.scriptNotificationId(7L, "same", null),
        )
    }

    @Test
    fun `自動採番は revision が違えば別 id`() {
        assertNotEquals(
            Notifier.scriptNotificationId(7L, "same", null),
            Notifier.scriptNotificationId(8L, "same", null),
        )
    }

    @Test
    fun `常駐チャンネルの id と衝突しない`() {
        val reserved = setOf(
            Notifier.ID_RESIDENT,
            Notifier.ID_APPROVAL,
            Notifier.ID_SECURITY,
            Notifier.ID_PENDING_LAUNCH,
        )
        listOf(null, 0, 1, 4, 9_999).forEach { requested ->
            (1L..5L).forEach { rev ->
                val id = Notifier.scriptNotificationId(rev, "t", requested)
                assertTrue("id=$id must not collide", id !in reserved)
            }
        }
    }

    @Test
    fun `チャンネル id は design どおり`() {
        assertEquals("muse_resident", Notifier.CHANNEL_RESIDENT)
        assertEquals("muse_approval", Notifier.CHANNEL_APPROVAL)
        assertEquals("muse_security", Notifier.CHANNEL_SECURITY)
        assertEquals("muse_script", Notifier.CHANNEL_SCRIPT)
    }
}
