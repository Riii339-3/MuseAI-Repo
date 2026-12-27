package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** IK 目標の入れ物（Phase 2.7）。ネイティブ不要。 */
class IkTargetsTest {

    @Test
    void clearDisablesEverything() {
        IkTargets targets = new IkTargets().hands(new float[] {1f, 1f, 1f}, new float[] {2f, 2f, 2f}, 1f);
        assertTrue(targets.hasHands());
        targets.clear();
        assertFalse(targets.hasHands());
        assertFalse(targets.hasFeet());
        assertEquals(0f, targets.handWeight());
    }

    @Test
    void storesTargetsAndClampsWeight() {
        IkTargets targets = new IkTargets()
                .hands(new float[] {0.4f, 1.2f, 0.2f}, new float[] {-0.4f, 1.2f, 0.2f}, 5f)
                .feet(new float[] {0.1f, 0f, 0f}, new float[] {-0.1f, 0f, 0f}, -1f);
        assertEquals(1f, targets.handWeight());   // 上限で頭打ち
        assertEquals(0f, targets.footWeight());   // 下限で 0（＝使わない）
        assertEquals(1.2f, targets.leftHand()[1], 1e-6f);
        assertTrue(targets.hasHands());
        assertFalse(targets.hasFeet());
    }

    @Test
    void rejectsBadNumbers() {
        IkTargets targets = new IkTargets();
        assertThrows(IllegalArgumentException.class,
                () -> targets.hands(null, new float[] {0f, 0f, 0f}, 1f));
        assertThrows(IllegalArgumentException.class,
                () -> targets.hands(new float[] {0f, Float.NaN, 0f}, new float[] {0f, 0f, 0f}, 1f));
        assertThrows(IllegalArgumentException.class,
                () -> targets.feet(new float[] {0f, 0f, 0f}, new float[] {0f, 0f, 0f}, Float.NaN));
        assertThrows(IllegalArgumentException.class,
                // 回転は四元数（4 要素）。3 要素は受けない。
                () -> targets.head(new float[] {0f, 1f, 0f}, new float[] {0f, 0f, 1f}));
    }
}
