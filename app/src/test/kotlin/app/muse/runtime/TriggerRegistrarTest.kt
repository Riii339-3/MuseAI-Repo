// ASSUMPTION: 設計書 §2.4 の時刻系トリガー（AT_TIME / DAILY_AT / EVERY）の次回時刻計算と、
//             §2.5-4 の enabled=false の扱いを検証する。OS へのアラーム登録は P5。
package app.muse.runtime

import app.muse.runtime.core.registry.DefaultTriggerRegistrar
import app.muse.runtime.core.registry.TriggerTypes
import app.muse.runtime.data.db.dao.TriggerDao
import app.muse.runtime.data.db.entity.TriggerEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class TriggerRegistrarTest {

    private val zone = ZoneId.of("Asia/Tokyo")
    private val dao = InMemoryTriggerDao()
    private val registrar = DefaultTriggerRegistrar(dao) { zone }

    @Test
    fun `AT_TIME は未来ならその時刻`() {
        val now = at(2026, 1, 1, 9, 0)
        val target = at(2026, 1, 1, 10, 0)
        val trigger = trigger(TriggerTypes.AT_TIME, """{"atMs":$target}""")
        assertEquals(target, registrar.computeNextFireAt(trigger, now, zone))
    }

    @Test
    fun `AT_TIME が過去なら null`() {
        val now = at(2026, 1, 1, 10, 0)
        val trigger = trigger(TriggerTypes.AT_TIME, """{"atMs":${now - 1}}""")
        assertNull(registrar.computeNextFireAt(trigger, now, zone))
    }

    @Test
    fun `AT_TIME は ISO 文字列も受理する`() {
        val now = at(2026, 1, 1, 0, 0)
        val iso = "2026-01-01T00:30:00Z"
        val expected = Instant.parse(iso).toEpochMilli()
        val trigger = trigger(TriggerTypes.AT_TIME, """{"atIso":"$iso"}""")
        assertEquals(expected, registrar.computeNextFireAt(trigger, now, zone))
    }

    @Test
    fun `EVERY は最短15分に切り上げる`() {
        val now = at(2026, 1, 1, 9, 0)
        val trigger = trigger(TriggerTypes.EVERY, """{"intervalMs":60000}""")
        assertEquals(now + TriggerTypes.MIN_EVERY_INTERVAL_MS, registrar.computeNextFireAt(trigger, now, zone))
    }

    @Test
    fun `EVERY は指定間隔を使う`() {
        val now = at(2026, 1, 1, 9, 0)
        val trigger = trigger(TriggerTypes.EVERY, """{"intervalMs":1800000}""")
        assertEquals(now + 1_800_000L, registrar.computeNextFireAt(trigger, now, zone))
    }

    @Test
    fun `DAILY_AT は当日の未来なら当日`() {
        val now = at(2026, 1, 1, 6, 0)
        val expected = at(2026, 1, 1, 7, 30)
        val trigger = trigger(TriggerTypes.DAILY_AT, """{"time":"07:30"}""")
        assertEquals(expected, registrar.computeNextFireAt(trigger, now, zone))
    }

    @Test
    fun `DAILY_AT は当日の過去なら翌日`() {
        val now = at(2026, 1, 1, 8, 0)
        val expected = at(2026, 1, 2, 7, 30)
        val trigger = trigger(TriggerTypes.DAILY_AT, """{"time":"07:30"}""")
        assertEquals(expected, registrar.computeNextFireAt(trigger, now, zone))
    }

    @Test
    fun `DAILY_AT の days は曜日で絞る`() {
        // 2026-01-01 は木曜日（ISO 4）。月曜(1)のみ指定 → 2026-01-05
        val now = at(2026, 1, 1, 8, 0)
        val expected = at(2026, 1, 5, 7, 30)
        val trigger = trigger(TriggerTypes.DAILY_AT, """{"time":"07:30","days":[1]}""")
        assertEquals(expected, registrar.computeNextFireAt(trigger, now, zone))
    }

    @Test
    fun `DAILY_AT の時刻が不正なら null`() {
        val trigger = trigger(TriggerTypes.DAILY_AT, """{"time":"25:99"}""")
        assertNull(registrar.computeNextFireAt(trigger, at(2026, 1, 1, 0, 0), zone))
    }

    @Test
    fun `壊れた params は null`() {
        val trigger = trigger(TriggerTypes.EVERY, "not json")
        assertNull(registrar.computeNextFireAt(trigger, at(2026, 1, 1, 0, 0), zone))
    }

    @Test
    fun `イベント系トリガーは next_fire_at を持たない`() {
        val now = at(2026, 1, 1, 0, 0)
        dao.triggers += trigger(TriggerTypes.BATTERY, """{"below":20}""").copy(triggerId = 1L)
        runBlocking { registrar.register(1L, now) }
        assertNull(dao.triggers.single().nextFireAt)
    }

    @Test
    fun `register は有効トリガーだけ登録し無効は null にする`() {
        val now = at(2026, 1, 1, 6, 0)
        dao.triggers += trigger(TriggerTypes.DAILY_AT, """{"time":"07:30"}""", enabled = true).copy(triggerId = 1L)
        dao.triggers += trigger(TriggerTypes.DAILY_AT, """{"time":"07:30"}""", enabled = false).copy(triggerId = 2L)
        val registered = runBlocking { registrar.register(1L, now) }
        assertEquals(1, registered)
        assertNotNull(dao.triggers[0].nextFireAt)
        assertNull(dao.triggers[1].nextFireAt)
    }

    @Test
    fun `unregister は全トリガーを無効化する`() {
        dao.triggers += trigger(TriggerTypes.DAILY_AT, """{"time":"07:30"}""", enabled = true).copy(triggerId = 1L)
        dao.triggers += trigger(TriggerTypes.EVERY, """{"intervalMs":900000}""", enabled = true).copy(triggerId = 2L)
        val count = runBlocking { registrar.unregister(1L) }
        assertEquals(2, count)
        assertTrue(dao.triggers.none { it.enabled })
    }

    @Test
    fun `onFired は AT_TIME を消費して次回なしにする`() {
        val trigger = trigger(TriggerTypes.AT_TIME, """{"atMs":${at(2026, 1, 1, 10, 0)}}""").copy(triggerId = 1L)
        dao.triggers += trigger
        runBlocking { registrar.onFired(trigger, at(2026, 1, 1, 10, 0), zone) }
        assertNull(dao.triggers.single().nextFireAt)
    }

    @Test
    fun `onFired は DAILY_AT を翌日に進める`() {
        val firedAt = at(2026, 1, 1, 7, 30)
        val trigger = trigger(TriggerTypes.DAILY_AT, """{"time":"07:30"}""").copy(triggerId = 1L)
        dao.triggers += trigger
        runBlocking { registrar.onFired(trigger, firedAt, zone) }
        assertEquals(at(2026, 1, 2, 7, 30), dao.triggers.single().nextFireAt)
    }

    @Test
    fun `イベント系の onFired は何もしない`() {
        val trigger = trigger(TriggerTypes.CUSTOM_EVENT, """{"name":"ns.x"}""").copy(triggerId = 1L)
        dao.triggers += trigger.copy(nextFireAt = 123L)
        val ok = runBlocking { registrar.onFired(trigger, at(2026, 1, 1, 0, 0), zone) }
        assertTrue(ok)
        assertEquals(123L, dao.triggers.single().nextFireAt)
    }

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun trigger(type: String, paramsJson: String, enabled: Boolean = true) = TriggerEntity(
        triggerId = 0L,
        revisionId = 1L,
        triggerKey = "t1",
        type = type,
        paramsJson = paramsJson,
        requiredTier = 0,
        enabled = enabled,
    )

    /** 必要なメソッドだけ実装する（他は未使用例外）。 */
    private class InMemoryTriggerDao : TriggerDao {
        val triggers = mutableListOf<TriggerEntity>()

        override suspend fun insertAll(triggers: List<TriggerEntity>): List<Long> = error("unused")

        override suspend fun deleteByRevision(revisionId: Long) = error("unused")

        override suspend fun listByRevision(revisionId: Long): List<TriggerEntity> =
            triggers.filter { it.revisionId == revisionId }

        override fun observeByRevision(revisionId: Long): kotlinx.coroutines.flow.Flow<List<TriggerEntity>> = error("unused")

        override suspend fun setEnabledForRevision(revisionId: Long, enabled: Boolean) = error("unused")

        override suspend fun setEnabled(triggerId: Long, enabled: Boolean) {
            triggers.replaceAll { if (it.triggerId == triggerId) it.copy(enabled = enabled) else it }
        }

        override suspend fun listEnabledByType(type: String): List<TriggerEntity> = error("unused")

        override suspend fun nextScheduled(): TriggerEntity? = error("unused")

        override suspend fun listScheduled(): List<TriggerEntity> = error("unused")

        override suspend fun minNextFireAt(): Long? = error("unused")

        override suspend fun setNextFireAt(triggerId: Long, nextFireAt: Long?) {
            triggers.replaceAll { if (it.triggerId == triggerId) it.copy(nextFireAt = nextFireAt) else it }
        }

        override suspend fun markFired(triggerId: Long, firedAt: Long) = error("unused")

        override suspend fun disableAll(): Int {
            triggers.replaceAll { it.copy(enabled = false) }
            return triggers.size
        }
    }
}
