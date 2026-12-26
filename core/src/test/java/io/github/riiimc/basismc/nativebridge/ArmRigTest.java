package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** 腕のセッション（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class ArmRigTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    private static final float[] IDENTITY = {0f, 0f, 0f, 1f};
    private static final float[] UP = {0f, 1f, 0f};
    private static final float[] FORWARD = {0f, 0f, 1f};
    private static final float[] OUT_RIGHT = {1f, 0f, 0f};
    private static final float[] OUT_LEFT = {-1f, 0f, 0f};

    private static void writeFrame(AnimBridge.ArmRig rig, boolean isLeft, float targetX) {
        float side = isLeft ? -1f : 1f;
        rig.setBody(
                new float[] {0f, 1.4f, 0f},
                new float[] {0.2f * side, 1.5f, 0f},
                new float[] {0.5f * side, 1.2f, 0.2f},
                new float[] {0.8f * side, 0.9f, 0.3f});
        rig.setTorso(UP, FORWARD, isLeft ? OUT_LEFT : OUT_RIGHT);
        rig.setTarget(new float[] {0.2f * side + targetX, 0.9f, 0.4f}, IDENTITY,
                new float[] {0f, 1.7f, 0f}, true);
        rig.setHint(new float[] {0.6f * side, 1.0f, 0.6f}, false, IDENTITY, false, false);
        rig.setTiming(1f / 90f, 0.08f, 720f, 0f);
    }

    @Test
    void solvesBothSidesWithoutCrashing() {
        requireNative();
        for (boolean isLeft : new boolean[] {false, true}) {
            try (AnimBridge.ArmRig rig = new AnimBridge.ArmRig(isLeft)) {
                for (int frame = 0; frame < 120; frame++) {
                    writeFrame(rig, isLeft, 0.002f * (frame % 30));
                    int code = rig.solve();
                    assertEquals(AnimBridge.OK, code, AnimBridge.statusMessage(code));
                    AnimBridge.ArmResult result = rig.read();
                    assertTrue(result.isFinite());
                    assertTrue(result.valid(), "valid=false");
                    float reach = result.reachRatio();
                    assertTrue(reach >= 0f && reach <= 1.5f, "reach=" + reach);
                    for (float[] q : new float[][] {result.upperRotation(), result.lowerRotation()}) {
                        double length = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
                        assertTrue(Math.abs(length - 1.0) < 1e-3, "|q|=" + length);
                    }
                    float elbow = result.elbowDeg();
                    assertTrue(elbow >= 0f && elbow <= 180f, "elbow=" + elbow);
                }
            }
        }
    }

    @Test
    void stateSettlesWhenTargetIsFixed() {
        requireNative();
        try (AnimBridge.ArmRig rig = new AnimBridge.ArmRig(false)) {
            writeFrame(rig, false, 0f);
            for (int frame = 0; frame < 60; frame++) {
                assertEquals(AnimBridge.OK, rig.solve());
            }
            AnimBridge.ArmResult first = rig.read();
            for (int frame = 0; frame < 60; frame++) {
                assertEquals(AnimBridge.OK, rig.solve());
            }
            AnimBridge.ArmResult second = rig.read();
            assertEquals(first.reachRatio(), second.reachRatio(), 1e-3f);
            assertEquals(first.elbowDeg(), second.elbowDeg(), 1e-2f);
            assertArrayClose(first.upperRotation(), second.upperRotation());
            assertArrayClose(first.lowerRotation(), second.lowerRotation());
        }
    }

    private static void assertArrayClose(float[] a, float[] b) {
        for (int i = 0; i < a.length; i++) {
            assertTrue(Math.abs(a[i] - b[i]) < 1e-2f, "i=" + i + " " + a[i] + " vs " + b[i]);
        }
    }

    @Test
    void nonFiniteInputIsRejected() {
        requireNative();
        try (AnimBridge.ArmRig rig = new AnimBridge.ArmRig(false)) {
            writeFrame(rig, false, 0f);
            rig.setTiming(Float.NaN, 0.08f, 720f, 0f);
            assertEquals(AnimBridge.ERR_INPUT, rig.solve());
        }
    }

    @Test
    void closedSessionRejectsWork() {
        requireNative();
        AnimBridge.ArmRig rig = new AnimBridge.ArmRig(true);
        rig.close();
        rig.close();
        assertTrue(rig.isClosed());
        assertThrows(IllegalStateException.class, rig::solve);
        assertThrows(IllegalStateException.class, rig::read);
    }
}
