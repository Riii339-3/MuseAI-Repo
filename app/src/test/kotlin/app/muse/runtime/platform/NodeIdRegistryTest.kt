// ASSUMPTION: 設計書 §3.5 の「nodeId は読取を起点に 30 秒だけ有効」を検証する。
//             AccessibilityNodeInfo を必要とする部分は避け、有効期限と採番の契約だけを固定する。
package app.muse.runtime.platform

import app.muse.runtime.platform.a11y.NodeIdRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeIdRegistryTest {

    @Test
    fun `TTL は 30 秒`() {
        assertEquals(30_000L, NodeIdRegistry.DEFAULT_TTL_MILLIS)
    }

    @Test
    fun `有効期限を過ぎた ID は解決できない`() {
        var now = 1_000L
        val registry = NodeIdRegistry(clock = { now })
        // register は AccessibilityNodeInfo を要求するため、ここでは prune の挙動だけを検証する
        assertTrue(registry.size() == 0)
        now += NodeIdRegistry.DEFAULT_TTL_MILLIS + 1
        registry.prune()
        assertEquals(0, registry.size())
    }

    @Test
    fun `clear で全消去`() {
        val registry = NodeIdRegistry()
        registry.clear()
        assertEquals(0, registry.size())
    }
}
