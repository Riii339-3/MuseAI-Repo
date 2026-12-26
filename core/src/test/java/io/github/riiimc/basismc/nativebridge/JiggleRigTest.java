package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** 揺れのセッション（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class JiggleRigTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    /** 根元 (0, 2, 0) から下へ 4 点、0.5 間隔。 */
    private static void writeChain(AnimBridge.JiggleRig rig, int points) {
        for (int index = 0; index < points; index++) {
            float y = 2f - 0.5f * index;
            rig.setPoint(index, 0f, y, 0f, 0f, y + 0.5f, 0f,
                    index == 0 ? 0f : 0.5f, index == 0 ? 0f : 0.05f, 0.5f * index, index - 1,
                    true, 0f, 0f, 0f, 1f);
            rig.setParameters(index, 1f, 0.64f, false, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 0f, 0f, 0f);
        }
    }

    @Test
    void stepsManyFramesWithoutCrashing() {
        requireNative();
        try (AnimBridge.JiggleRig rig = new AnimBridge.JiggleRig(4, 0)) {
            writeChain(rig, 4);
            assertEquals(AnimBridge.OK, rig.bind());

            for (int frame = 0; frame < 300; frame++) {
                writeChain(rig, 4);
                rig.setConfig(0f, -9.81f, 0f, 1, 1f / 90f, 0f, 0f, 0f, 0f, frame / 90.0);
                int code = rig.step();
                assertEquals(AnimBridge.OK, code, AnimBridge.statusMessage(code));
            }

            float[][] poses = new float[4][];
            for (int i = 0; i < 4; i++) {
                poses[i] = rig.readPose(i);
                for (float value : poses[i]) {
                    assertTrue(Float.isFinite(value), "i=" + i);
                }
            }
            // 長さ拘束が効いている（0.5 前後）。
            for (int i = 1; i < 4; i++) {
                double distance = Math.sqrt(
                        Math.pow(poses[i][0] - poses[i - 1][0], 2)
                                + Math.pow(poses[i][1] - poses[i - 1][1], 2)
                                + Math.pow(poses[i][2] - poses[i - 1][2], 2));
                assertTrue(distance > 0.35 && distance < 0.65, "i=" + i + " distance=" + distance);
            }
        }
    }

    @Test
    void sphereColliderKeepsPointsOut() {
        requireNative();
        try (AnimBridge.JiggleRig rig = new AnimBridge.JiggleRig(4, 1)) {
            writeChain(rig, 4);
            float[] matrix = new float[] {
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 1.5f, 0f, 1f,
            };
            rig.setCollider(0, AnimBridge.JiggleRig.KIND_SPHERE, 0.3f, 0f, 1, matrix, true);
            assertEquals(AnimBridge.OK, rig.bind());

            for (int frame = 0; frame < 90; frame++) {
                writeChain(rig, 4);
                rig.setConfig(0f, -9.81f, 0f, 1, 1f / 90f, 0f, 0f, 0f, 0f, frame / 90.0);
                assertEquals(AnimBridge.OK, rig.step());
            }

            for (int i = 2; i < 4; i++) {
                float[] pose = rig.readPose(i);
                double distance = Math.sqrt(
                        Math.pow(pose[0], 2) + Math.pow(pose[1] - 1.5, 2) + Math.pow(pose[2], 2));
                assertTrue(distance >= 0.25, "i=" + i + " distance=" + distance);
            }
        }
    }

    @Test
    void closedSessionRejectsWork() {
        requireNative();
        AnimBridge.JiggleRig rig = new AnimBridge.JiggleRig(2, 0);
        rig.close();
        rig.close();
        assertTrue(rig.isClosed());
        assertThrows(IllegalStateException.class, rig::step);
        assertThrows(IllegalStateException.class, rig::bind);
    }

    @Test
    void badArgumentsAreRejected() {
        requireNative();
        assertThrows(IllegalArgumentException.class, () -> new AnimBridge.JiggleRig(1, 0));
        assertThrows(IllegalArgumentException.class, () -> new AnimBridge.JiggleRig(4, -1));
        try (AnimBridge.JiggleRig rig = new AnimBridge.JiggleRig(2, 0)) {
            assertThrows(IndexOutOfBoundsException.class, () -> rig.readPose(5));
            assertThrows(IndexOutOfBoundsException.class, () -> rig.setPoint(9, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, true, 0, 0, 0, 1));
        }
    }
}
