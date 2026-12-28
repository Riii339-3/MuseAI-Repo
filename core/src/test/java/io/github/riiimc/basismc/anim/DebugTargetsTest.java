package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** デバッグ入力（Phase 3 / P3-7）。 */
class DebugTargetsTest {

    @Test
    void producesDeterministicHandTargets() {
        IkTargets a = DebugTargets.hands(0);
        IkTargets b = DebugTargets.hands(0);
        assertTrue(a.hasHands());
        assertEquals(1f, a.handWeight(), 1e-6f);
        assertEquals(a.leftHand()[0], b.leftHand()[0], 1e-6f);
        assertEquals(DebugTargets.RADIUS, a.leftHand()[0], 1e-6f);
        assertEquals(0.9f, a.leftHand()[1], 1e-6f);
    }

    @Test
    void oppositePhaseDiffersAndWraps() {
        IkTargets first = DebugTargets.hands(0);
        IkTargets second = DebugTargets.hands(DebugTargets.oppositePhase(0));
        // 半周で左右が入れ替わる。
        assertEquals(first.leftHand()[0], -second.leftHand()[0], 1e-5f);
        assertTrue(Math.abs(first.leftHand()[0] - second.leftHand()[0]) > 0.1f);
        // 1 周期で元に戻る。
        IkTargets wrapped = DebugTargets.hands(DebugTargets.PERIOD_TICKS);
        assertEquals(first.leftHand()[0], wrapped.leftHand()[0], 1e-5f);
        // 負のティックも安全。
        assertEquals(first.leftHand()[0], DebugTargets.hands(-5).leftHand()[0], 1e-5f);
    }

    @Test
    void noneClearsBothTargets() {
        IkTargets targets = DebugTargets.none();
        assertFalse(targets.hasHands());
        assertFalse(targets.hasFeet());
        assertEquals(0f, targets.handWeight(), 1e-6f);
    }
}
