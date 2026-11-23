// ASSUMPTION: 設計書 §2.4 の CUSTOM_EVENT（namespace 付き名前）と APP_FOREGROUND（package）の照合、
//             および §3.3 の連鎖深度（上限3）を検証する。実行そのものは ExecutionScheduler の
//             責務のため、ここでは Request の組み立てだけを検証する。
package app.muse.runtime.bus

import app.muse.runtime.core.MuseEvent
import app.muse.runtime.core.bus.DefaultEventDispatcher
import app.muse.runtime.core.registry.DefaultTriggerRegistrar
import app.muse.runtime.data.db.dao.TriggerDao
import app.muse.runtime.data.db.entity.TriggerEntity
import app.muse.runtime.engine.ExecutionRequest
import app.muse.runtime.engine.ExecutionResult
import app.muse.runtime.engine.TriggerExecutor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class EventDispatcherTest {

    private val dao = RecordingTriggerDao()
    private val executed = mutableListOf<ExecutionRequest>()
    private val reposted = mutableListOf<MuseEvent>()

    private fun dispatcher(): DefaultEventDispatcher = DefaultEventDispatcher(
        triggerDao = dao,
        scheduler = RecordingScheduler(executed),
        triggerRegistrar = DefaultTriggerRegistrar(dao) { ZoneId.of("UTC") },
        repost = { event -> reposted += event; 1 },
        clock = { 999L },
    )

    @Test
    fun `CUSTOM_EVENT は ns_name で照合する`() {
        dao.add(trigger(type = "CUSTOM_EVENT", params = """{"name":"home.arrive"}""", key = "a"))
        dao.add(trigger(type = "CUSTOM_EVENT", params = """{"name":"home.leave"}""", key = "b"))
        val matches = runBlocking {
            dispatcher().findTriggers(event("CUSTOM_EVENT", mapOf("name" to "home.arrive")))
        }
        assertEquals(1, matches.size)
        assertEquals("a", matches.single().triggerKey)
    }

    @Test
    fun `CUSTOM_EVENT は短い名前でも照合する`() {
        dao.add(trigger(type = "CUSTOM_EVENT", params = """{"name":"arrive"}""", key = "a"))
        val matches = runBlocking {
            dispatcher().findTriggers(event("CUSTOM_EVENT", mapOf("name" to "home.arrive")))
        }
        assertEquals(1, matches.size)
    }

    @Test
    fun `CUSTOM_EVENT の名前が一致しなければ実行しない`() {
        dao.add(trigger(type = "CUSTOM_EVENT", params = """{"name":"other"}""", key = "a"))
        val matches = runBlocking {
            dispatcher().findTriggers(event("CUSTOM_EVENT", mapOf("name" to "home.arrive")))
        }
        assertTrue(matches.isEmpty())
    }

    @Test
    fun `APP_FOREGROUND は package で照合する`() {
        dao.add(trigger(type = "APP_FOREGROUND", params = """{"package":"com.example.a"}""", key = "a"))
        dao.add(trigger(type = "APP_FOREGROUND", params = """{"package":"com.example.b"}""", key = "b"))
        val matches = runBlocking {
            dispatcher().findTriggers(event("APP_FOREGROUND", mapOf("package" to "com.example.b")))
        }
        assertEquals(1, matches.size)
        assertEquals("b", matches.single().triggerKey)
    }

    @Test
    fun `イベント系は種別だけで照合する`() {
        dao.add(trigger(type = "ON_BOOT", params = "{}", key = "boot"))
        val matches = runBlocking { dispatcher().findTriggers(event("ON_BOOT", emptyMap())) }
        assertEquals(1, matches.size)
    }

    @Test
    fun `dispatch はトリガー情報を Request に写して実行する`() {
        dao.add(trigger(type = "CUSTOM_EVENT", params = """{"name":"a.b"}""", key = "k1", revisionId = 42L, priority = 3))
        val match = runBlocking {
            dispatcher().findTriggers(event("CUSTOM_EVENT", mapOf("name" to "a.b"), depth = 2)).single()
        }
        runBlocking { dispatcher().dispatch(event("CUSTOM_EVENT", mapOf("name" to "a.b"), depth = 2), match) }
        val request = executed.single()
        assertEquals(42L, request.revisionId)
        assertEquals("CUSTOM_EVENT", request.eventType)
        assertEquals(2, request.depth)
        assertEquals("k1", request.triggerKey)
        assertEquals(1L, dao.markedFired.single().first)
    }

    @Test
    fun `emitFromScript は子イベントを depth+1 で再投稿する`() {
        val count = runBlocking { dispatcher().emitFromScript(0, "home.arrive", mapOf("who" to "me")) }
        assertEquals(1, count)
        val child = reposted.single()
        assertEquals("CUSTOM_EVENT", child.type)
        assertEquals(1, child.depth)
        assertEquals("home.arrive", child.payload["name"])
        assertEquals("me", child.payload["who"])
        assertEquals(MuseEvent.Source.SCRIPT, child.source)
    }

    @Test
    fun `emitFromScript は上限深度で破棄する`() {
        val count = runBlocking { dispatcher().emitFromScript(MuseEvent.MAX_DEPTH, "x.y", emptyMap()) }
        assertEquals(0, count)
        assertTrue(reposted.isEmpty())
    }

    @Test
    fun `onFired の失敗は実行を止めない`() {
        dao.add(trigger(type = "EVERY", params = "not json", key = "k"))
        val match = runBlocking { dispatcher().findTriggers(event("EVERY", emptyMap())).single() }
        runBlocking { dispatcher().dispatch(event("EVERY", emptyMap()), match) }
        assertEquals(1, executed.size)
        assertNotNull(dao.markedFired.single())
    }

    private fun event(type: String, payload: Map<String, Any?>, depth: Int = 0) =
        MuseEvent(type = type, payload = payload, firedAt = 1_000L, depth = depth)

    private fun trigger(
        type: String,
        params: String,
        key: String,
        revisionId: Long = 7L,
        priority: Int = 0,
    ) = TriggerEntity(
        triggerId = 0L,
        revisionId = revisionId,
        triggerKey = key,
        type = type,
        paramsJson = params,
        requiredTier = 0,
        priority = priority,
    )

    /** 実行要求を記録するだけの TriggerExecutor（QuickJS を起動しない）。 */
    private class RecordingScheduler(private val requests: MutableList<ExecutionRequest>) : TriggerExecutor {
        override suspend fun execute(request: ExecutionRequest, grantedApiIds: Set<String>?): ExecutionResult? {
            requests += request
            return ExecutionResult(outcome = "SUCCESS")
        }
    }

    private class RecordingTriggerDao : TriggerDao {
        val rows = mutableListOf<TriggerEntity>()
        val markedFired = mutableListOf<Pair<Long, Long>>()
        private var nextId = 1L

        fun add(trigger: TriggerEntity) {
            rows += trigger.copy(triggerId = nextId++)
        }

        override suspend fun insertAll(triggers: List<TriggerEntity>): List<Long> = error("unused")

        override suspend fun deleteByRevision(revisionId: Long) = error("unused")

        override suspend fun listByRevision(revisionId: Long): List<TriggerEntity> =
            rows.filter { it.revisionId == revisionId }

        override fun observeByRevision(revisionId: Long): kotlinx.coroutines.flow.Flow<List<TriggerEntity>> =
            error("unused")

        override suspend fun setEnabledForRevision(revisionId: Long, enabled: Boolean) {
            rows.replaceAll { if (it.revisionId == revisionId) it.copy(enabled = enabled) else it }
        }

        override suspend fun setEnabled(triggerId: Long, enabled: Boolean) {
            rows.replaceAll { if (it.triggerId == triggerId) it.copy(enabled = enabled) else it }
        }

        override suspend fun listEnabledByType(type: String): List<TriggerEntity> =
            rows.filter { it.type == type && it.enabled }

        override suspend fun nextScheduled(): TriggerEntity? = error("unused")

        override suspend fun listScheduled(): List<TriggerEntity> = error("unused")

        override suspend fun minNextFireAt(): Long? = error("unused")

        override suspend fun setNextFireAt(triggerId: Long, nextFireAt: Long?) {
            rows.replaceAll { if (it.triggerId == triggerId) it.copy(nextFireAt = nextFireAt) else it }
        }

        override suspend fun markFired(triggerId: Long, firedAt: Long) {
            markedFired += triggerId to firedAt
        }

        override suspend fun disableAll(): Int = error("unused")
    }
}
