package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** 脊椎のセッション（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class SpineRigTest {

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
    private static final float[] FORWARD = {0f, 0f, 1f};

    private static void writeRest(AnimBridge.SpineRig rig, int bones) {
        for (int i = 0; i < bones; i++) {
            rig.setRest(i, 0f, 1f + 0.15f * i, 0f, 0f, 0f, 0f, 1f);
        }
    }

    private static void writePoseAndTargets(AnimBridge.SpineRig rig, int bones, float headX) {
        for (int i = 0; i < bones; i++) {
            rig.setPose(i, 0f, 1f + 0.15f * i, 0f, 0f, 0f, 0f, 1f);
        }
        rig.setTargets(
                new float[] {0f, 1f, 0f}, IDENTITY,
                new float[] {0f, 0f, 0f}, IDENTITY,
                new float[] {headX, 1f + 0.15f * (bones - 1), 0f}, IDENTITY,
                FORWARD, 0f, 0, false, 1f, 1f, 1f, true, 0f);
    }

    @Test
    void solvesWithoutCrashing() {
        requireNative();
        int bones = 4;
        try (AnimBridge.SpineRig rig = new AnimBridge.SpineRig(bones)) {
            writeRest(rig, bones);
            assertEquals(AnimBridge.OK, rig.bind());

            for (int frame = 0; frame < 120; frame++) {
                writePoseAndTargets(rig, bones, 0.05f * (frame % 20));
                int code = rig.solve();
                assertEquals(AnimBridge.OK, code, AnimBridge.statusMessage(code));
            }

            for (int i = 0; i < bones; i++) {
                float[] bone = rig.readBone(i);
                for (float value : bone) {
                    assertTrue(Float.isFinite(value), "i=" + i);
                }
                double length = Math.sqrt(
                        bone[3] * bone[3] + bone[4] * bone[4] + bone[5] * bone[5] + bone[6] * bone[6]);
                assertTrue(Math.abs(length - 1.0) < 1e-3, "i=" + i + " |q|=" + length);
            }
        }
    }

    @Test
    void headFollowsTarget() {
        requireNative();
        int bones = 4;
        try (AnimBridge.SpineRig rig = new AnimBridge.SpineRig(bones)) {
            writeRest(rig, bones);
            assertEquals(AnimBridge.OK, rig.bind());
            for (int frame = 0; frame < 60; frame++) {
                writePoseAndTargets(rig, bones, 0.3f);
                assertEquals(AnimBridge.OK, rig.solve());
            }
            float[] head = rig.readBone(bones - 1);
            assertTrue(head[0] > 0.0f, "head x=" + head[0]);
        }
    }

    @Test
    void closedSessionRejectsWork() {
        requireNative();
        AnimBridge.SpineRig rig = new AnimBridge.SpineRig(3);
        rig.close();
        rig.close();
        assertTrue(rig.isClosed());
        assertThrows(IllegalStateException.class, rig::solve);
        assertThrows(IllegalStateException.class, rig::bind);
    }

    @Test
    void badArgumentsAreRejected() {
        requireNative();
        assertThrows(IllegalArgumentException.class, () -> new AnimBridge.SpineRig(1));
        try (AnimBridge.SpineRig rig = new AnimBridge.SpineRig(3)) {
            assertThrows(IndexOutOfBoundsException.class, () -> rig.readBone(3));
            assertThrows(IllegalArgumentException.class, () -> rig.setTargets(
                    new float[] {0f, 0f}, IDENTITY, new float[] {0f, 0f, 0f}, IDENTITY,
                    new float[] {0f, 0f, 0f}, IDENTITY, FORWARD, 0f, 0, false, 1f, 1f, 1f, false, 0f));
        }
    }
}
