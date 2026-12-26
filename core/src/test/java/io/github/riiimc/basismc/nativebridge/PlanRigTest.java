package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** フレーム計画のセッション（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class PlanRigTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    private static float[] fullHandles() {
        float[] values = new float[AnimBridge.PlanRig.HANDLE_FLOATS];
        int[] bound = {0, 1, 2, 3, 4, 5, 7, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20,
            21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31};
        for (int index : bound) {
            values[index] = 1f;
        }
        values[6] = 4f; // spine chain length
        values[8] = 2f; // chest index
        values[32] = 3f; // bound slots
        return values;
    }

    private static float[] facts(boolean hipsTracked, boolean leftLegTracked) {
        float[] values = new float[AnimBridge.PlanRig.FACT_FLOATS];
        values[0] = hipsTracked ? 1f : 0f;
        values[5] = 1f; // foot_sim_ready
        values[6] = 1f; // foot_ik_setting
        values[7] = 1f; // upright
        values[9] = 1f / 90f;
        values[10] = leftLegTracked ? 1f : 0f;
        values[16] = 1f;
        values[17] = 1f;
        values[18] = 1f;
        values[19] = 1f;
        values[20] = 1f; // left shoulder tracked
        values[21] = 1f; // right shoulder tracked
        values[22] = 0.5f;
        values[23] = 0.25f;
        values[28] = 1f; // left hand weight
        values[30] = 1f; // left elbow tracked
        values[32] = 1f; // left elbow roll
        values[34] = 1f; // shoulder solve enabled
        return values;
    }

    @Test
    void plansLegsAndShoulders() {
        requireNative();
        try (AnimBridge.PlanRig rig = new AnimBridge.PlanRig()) {
            rig.setHandles(fullHandles());
            assertEquals(AnimBridge.OK, rig.bind());

            rig.setFacts(facts(true, true));
            assertEquals(AnimBridge.OK, rig.frame());

            AnimBridge.PlanView plan = rig.read();
            assertTrue(plan.isFinite());
            assertTrue(plan.hasHips());
            assertTrue(plan.hasSpineChain());
            assertEquals(2, plan.chestIndex());
            assertTrue(plan.hasLegFrame());
            assertTrue(plan.hipsTracked());
            // 左足はトラッカー、右足はシミュレーション。
            assertEquals(1, plan.leftLegTarget());
            assertEquals(2, plan.rightLegTarget());
            assertEquals(1f, plan.rightLegWeight(), 1e-6f);
            // 肩は追跡ありなのでトラッカー。
            assertEquals(1, plan.leftShoulderMode());
            assertEquals(0.5f, plan.leftShoulderWeight(), 1e-6f);
            assertTrue(plan.leftArmWeight() > 0f);
        }
    }

    @Test
    void untrackedLegsFallBackToSimulation() {
        requireNative();
        try (AnimBridge.PlanRig rig = new AnimBridge.PlanRig()) {
            rig.setHandles(fullHandles());
            assertEquals(AnimBridge.OK, rig.bind());
            rig.setFacts(facts(false, false));
            assertEquals(AnimBridge.OK, rig.frame());

            AnimBridge.PlanView plan = rig.read();
            assertEquals(2, plan.leftLegTarget());
            assertEquals(2, plan.rightLegTarget());
            // 腰が未追跡なので「頭を腰に留める」が立つ。
            assertTrue(plan.headPinnedHips());
            assertFalse(plan.hipsTracked());
        }
    }

    @Test
    void nonFiniteFactsAreRejected() {
        requireNative();
        try (AnimBridge.PlanRig rig = new AnimBridge.PlanRig()) {
            rig.setHandles(fullHandles());
            assertEquals(AnimBridge.OK, rig.bind());
            float[] bad = facts(true, false);
            bad[9] = Float.NaN;
            rig.setFacts(bad);
            assertEquals(AnimBridge.ERR_INPUT, rig.frame());
        }
    }

    @Test
    void closedSessionRejectsWork() {
        requireNative();
        AnimBridge.PlanRig rig = new AnimBridge.PlanRig();
        rig.close();
        rig.close();
        assertTrue(rig.isClosed());
        assertThrows(IllegalStateException.class, rig::bind);
        assertThrows(IllegalStateException.class, rig::frame);
        assertThrows(IllegalStateException.class, rig::read);
    }

    @Test
    void badArraysAreRejected() {
        requireNative();
        try (AnimBridge.PlanRig rig = new AnimBridge.PlanRig()) {
            assertThrows(IllegalArgumentException.class, () -> rig.setHandles(new float[3]));
            assertThrows(IllegalArgumentException.class, () -> rig.setFacts(new float[3]));
        }
    }
}
