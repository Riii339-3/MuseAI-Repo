// ASSUMPTION: 設計書 §3.5 の「nodeId は読取を起点に 30 秒だけ有効」を検証する。
//             AccessibilityNodeInfo を必要とする部分は避け、有効期限と採番の契約だけを固定する。
package app.muse.runtime.platform

import app.muse.runtime.platform.a11y.NodeIdRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeIdRegistryTest {

    @Test
    fun `TTL は 30 秒`() {
        assertEquals(30_000L, NodeIdRegistry.DEFAULT_TTL_MILLIS)
    }

    @Test
    fun `新しいレジストリは空`() {
        var now = 1_000L
        val registry = NodeIdRegistry(clock = { now })
        // register は AccessibilityNodeInfo を要求するため、ここでは初期状態と prune の安全性だけを検証する
        assertEquals(0, registry.size())
        now += NodeIdRegistry.DEFAULT_TTL_MILLIS + 1
        registry.prune()
        assertEquals(0, registry.size())
    }

    @Test
    fun `未知の ID は null`() {
        val registry = NodeIdRegistry(clock = { 1_000L })
        assertNull(registry.resolve("n_deadbeef"))
    }

    @Test
    fun `clear で全消去`() {
        val registry = NodeIdRegistry()
        registry.clear()
        assertEquals(0, registry.size())
    }
}
