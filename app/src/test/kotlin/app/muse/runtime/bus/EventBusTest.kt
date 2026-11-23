// ASSUMPTION: 設計書 §0.2 の EventBus.post（一致トリガー検索 → priority 降順で実行）と
//             キルスイッチ（§4.6）を検証する。
package app.muse.runtime.bus

import app.muse.runtime.core.MuseEvent
import app.muse.runtime.core.bus.DefaultEventBus
import app.muse.runtime.core.bus.MatchedTrigger
import app.muse.runtime.data.db.entity.TriggerEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventBusTest {

    private val order = mutableListOf<String>()
    private val matches = mutableListOf<MatchedTrigger>()

    private fun bus(): DefaultEventBus = DefaultEventBus(
        findTriggers = { matches },
        dispatch = { _, trigger -> order += trigger.triggerKey },
    )

    @Test
    fun `priority の降順で実行する`() {
        matches += matched("low", priority = 0, id = 1)
        matches += matched("high", priority = 10, id = 2)
        matches += matched("mid", priority = 5, id = 3)
        val count = runBlocking { bus().post(event()) }
        assertEquals(3, count)
        assertEquals(listOf("high", "mid", "low"), order)
    }

    @Test
    fun `同じ priority は triggerId 昇順`() {
        matches += matched("b", priority = 1, id = 2)
        matches += matched("a", priority = 1, id = 1)
        runBlocking { bus().post(event()) }
        assertEquals(listOf("a", "b"), order)
    }

    @Test
    fun `一致がなければ何もしない`() {
        assertEquals(0, runBlocking { bus().post(event()) })
        assertTrue(order.isEmpty())
    }

    @Test
    fun `キルスイッチ中は受け付けない`() {
        matches += matched("x", priority = 0, id = 1)
        val bus = bus()
        bus.halt()
        assertTrue(bus.isHalted)
        assertEquals(0, runBlocking { bus.post(event()) })
        assertTrue(order.isEmpty())
    }

    @Test
    fun `halt 後の resume で再開する`() {
        matches += matched("x", priority = 0, id = 1)
        val bus = bus()
        bus.halt()
        bus.resume()
        assertFalse(bus.isHalted)
        assertEquals(1, runBlocking { bus.post(event()) })
    }

    @Test
    fun `実行中に halt されたら残りを実行しない`() {
        matches += matched("a", priority = 10, id = 1)
        matches += matched("b", priority = 0, id = 2)
        var busRef: DefaultEventBus? = null
        val bus = DefaultEventBus(
            findTriggers = { matches },
            dispatch = { _, trigger ->
                order += trigger.triggerKey
                if (trigger.triggerKey == "a") busRef?.halt()
            },
        )
        busRef = bus
        val count = runBlocking { bus.post(event()) }
        assertEquals(1, count)
        assertEquals(listOf("a"), order)
    }

    private fun event() = MuseEvent(type = "ON_SYNC_DONE", payload = emptyMap(), firedAt = 1L)

    private fun matched(key: String, priority: Int, id: Long) = MatchedTrigger(
        triggerId = id,
        revisionId = 1L,
        triggerKey = key,
        type = "ON_SYNC_DONE",
        priority = priority,
        entity = TriggerEntity(
            triggerId = id,
            revisionId = 1L,
            triggerKey = key,
            type = "ON_SYNC_DONE",
            paramsJson = "{}",
            requiredTier = 0,
        ),
    )
}
