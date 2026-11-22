// ASSUMPTION: 設計書 §4.7 の StatusMachineTest。「全許可遷移が通る」は §2.3 の遷移図から
//             機械的に列挙した期待集合と StatusMachine.reachableFrom / actorsFor を突き合わせて検証する。
// ASSUMPTION: ACTIVE への遷移は INGESTOR（Tier0 自動）と APPROVAL_MANAGER（端末認証）のみ許可され、
//             RUNTIME_GUARD / SYSTEM からは例外になることを INV-7 のテストとして固定する。
package app.muse.runtime

import app.muse.runtime.core.IllegalStatusTransitionException
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.core.StatusMachine
import app.muse.runtime.core.StatusMachine.Actor
import app.muse.runtime.core.Tier
import app.muse.runtime.core.EntryId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusMachineTest {

    /** 設計書 §2.3 の遷移図をそのまま表にした期待値。 */
    private val expectedEdges: Map<ScriptStatus, Map<ScriptStatus, Set<Actor>>> = mapOf(
        ScriptStatus.FETCHED to mapOf(
            ScriptStatus.REJECTED_STATIC to setOf(Actor.INGESTOR),
            ScriptStatus.ACTIVE to setOf(Actor.INGESTOR),
            ScriptStatus.PENDING_APPROVAL to setOf(Actor.INGESTOR),
        ),
        ScriptStatus.PENDING_APPROVAL to mapOf(
            ScriptStatus.ACTIVE to setOf(Actor.APPROVAL_MANAGER),
            ScriptStatus.REJECTED_USER to setOf(Actor.APPROVAL_MANAGER),
            ScriptStatus.SUPERSEDED to setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER),
            ScriptStatus.REVOKED to setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER),
        ),
        ScriptStatus.ACTIVE to mapOf(
            ScriptStatus.SUSPENDED to setOf(Actor.RUNTIME_GUARD, Actor.SYSTEM),
            ScriptStatus.EXPIRED to setOf(Actor.RUNTIME_GUARD, Actor.SYSTEM),
            ScriptStatus.SUPERSEDED to setOf(Actor.APPROVAL_MANAGER, Actor.INGESTOR),
            ScriptStatus.REVOKED to setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER),
        ),
        ScriptStatus.SUSPENDED to mapOf(
            ScriptStatus.ACTIVE to setOf(Actor.APPROVAL_MANAGER),
            ScriptStatus.REVOKED to setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER),
        ),
        ScriptStatus.EXPIRED to mapOf(
            ScriptStatus.ACTIVE to setOf(Actor.APPROVAL_MANAGER),
            ScriptStatus.REVOKED to setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER),
        ),
        ScriptStatus.REJECTED_STATIC to emptyMap(),
        ScriptStatus.REJECTED_USER to emptyMap(),
        ScriptStatus.SUPERSEDED to emptyMap(),
        ScriptStatus.REVOKED to emptyMap(),
    )

    @Test
    fun `設計書2_3の全許可遷移が通る`() {
        var checked = 0
        expectedEdges.forEach { (from, targets) ->
            targets.forEach { (to, actors) ->
                actors.forEach { actor ->
                    assertTrue("$from -> $to by $actor は許可されるべき", StatusMachine.canTransition(from, to, actor))
                    StatusMachine.requireTransition(from, to, actor)
                    checked++
                }
            }
        }
        assertTrue("検査した遷移が少なすぎます: $checked", checked >= 18)
    }

    @Test
    fun `許可外の遷移はすべて例外`() {
        var checked = 0
        ScriptStatus.entries.forEach { from ->
            val allowed = expectedEdges.getValue(from)
            ScriptStatus.entries.forEach { to ->
                Actor.entries.forEach { actor ->
                    val isAllowed = allowed[to]?.contains(actor) == true && from != to
                    if (!isAllowed) {
                        assertFalse(StatusMachine.canTransition(from, to, actor))
                        assertThrows(IllegalStatusTransitionException::class.java) {
                            StatusMachine.requireTransition(from, to, actor)
                        }
                        checked++
                    }
                }
            }
        }
        assertTrue(checked > 100)
    }

    @Test
    fun `終端状態からはどこへも遷移できない`() {
        ScriptStatus.entries.filter { it.isTerminal }.forEach { terminal ->
            assertEquals("$terminal", emptySet<ScriptStatus>(), StatusMachine.reachableFrom(terminal))
            assertTrue(StatusMachine.actorsFor(terminal, ScriptStatus.ACTIVE).isEmpty())
        }
    }

    @Test
    fun `ACTIVEへの遷移はINGESTORとAPPROVAL_MANAGERだけ`() {
        ScriptStatus.entries.filter { it != ScriptStatus.ACTIVE }.forEach { from ->
            val actors = StatusMachine.actorsFor(from, ScriptStatus.ACTIVE)
            actors.forEach { actor ->
                assertTrue("$actor が $from -> ACTIVE を行えるのは INV-7 違反", StatusMachine.canActivate(actor))
            }
        }
        assertTrue(StatusMachine.canActivate(Actor.INGESTOR))
        assertTrue(StatusMachine.canActivate(Actor.APPROVAL_MANAGER))
        assertFalse(StatusMachine.canActivate(Actor.RUNTIME_GUARD))
        assertFalse(StatusMachine.canActivate(Actor.SYSTEM))
    }

    @Test
    fun `実行時検証の失敗はACTIVEからSUSPENDEDまたはEXPIREDのみ`() {
        assertEquals(setOf(ScriptStatus.SUSPENDED), StatusMachine.actorsFor(ScriptStatus.ACTIVE, ScriptStatus.SUSPENDED).let {
            if (ScriptStatus.SUSPENDED in StatusMachine.reachableFrom(ScriptStatus.ACTIVE)) setOf(ScriptStatus.SUSPENDED) else emptySet()
        })
        assertTrue(StatusMachine.canTransition(ScriptStatus.ACTIVE, ScriptStatus.SUSPENDED, Actor.RUNTIME_GUARD))
        assertTrue(StatusMachine.canTransition(ScriptStatus.ACTIVE, ScriptStatus.EXPIRED, Actor.RUNTIME_GUARD))
        // 実行時ガードは ACTIVE 化できない（承認を迂回できない）
        assertFalse(StatusMachine.canTransition(ScriptStatus.SUSPENDED, ScriptStatus.ACTIVE, Actor.RUNTIME_GUARD))
    }

    @Test
    fun `reachableFromは期待集合と一致する`() {
        expectedEdges.forEach { (from, targets) ->
            assertEquals("from=$from", targets.keys, StatusMachine.reachableFrom(from))
        }
    }

    @Test
    fun `Tierのlevel変換は未知を拒否する`() {
        assertEquals(Tier.SAFE, Tier.fromLevel(0))
        assertEquals(Tier.ELEVATED, Tier.fromLevel(1))
        assertEquals(Tier.CRITICAL, Tier.fromLevel(2))
        assertNull(Tier.fromLevelOrNull(3))
        assertNull(Tier.fromLevelOrNull(-1))
        assertThrows(IllegalArgumentException::class.java) { Tier.fromLevel(3) }
        assertEquals(Tier.CRITICAL, Tier.maxOf(listOf(Tier.SAFE, Tier.CRITICAL, Tier.ELEVATED)))
        assertEquals(Tier.SAFE, Tier.maxOf(emptyList()))
        assertTrue(Tier.SAFE.requiresUserApproval.not())
        assertTrue(Tier.CRITICAL.requiresBiometricOnly)
    }

    @Test
    fun `ScriptStatusのDB復元は未知を拒否する`() {
        ScriptStatus.entries.forEach { assertEquals(it, ScriptStatus.fromDb(it.name)) }
        assertThrows(IllegalArgumentException::class.java) { ScriptStatus.fromDb("UNKNOWN") }
    }

    @Test
    fun `EntryIdは設計書の正規表現だけを許可する`() {
        assertEquals("alpha", EntryId.parse("alpha:beta/gamma").namespace)
        assertEquals("beta/gamma", EntryId.parse("alpha:beta/gamma").path)
        listOf("Alpha:beta", "alpha", "alpha:", ":beta", "alpha:beta!", "alpha:beta:gamma", "a b:c").forEach {
            assertThrows("$it は不正", IllegalArgumentException::class.java) { EntryId.parse(it) }
        }
        assertNotNull(EntryId.parseOrNull("a_b:c/d"))
        assertNull(EntryId.parseOrNull("A_b:c"))
    }
}
