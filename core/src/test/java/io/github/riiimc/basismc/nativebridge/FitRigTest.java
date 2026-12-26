package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** 体格フィットのセッション（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class FitRigTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    /** プレイヤー 1.7 / 1.75、アバター 1.6 / 1.6、肩幅 0.4、均一縮尺なし。 */
    private static float[] measurements() {
        return new float[] {1.7f, 1.75f, 1.6f, 1.6f, 0.4f, 0f};
    }

    @Test
    void fitsArms() {
        requireNative();
        try (AnimBridge.FitRig rig = new AnimBridge.FitRig()) {
            assertEquals(AnimBridge.OK, rig.solveBody(measurements(), 0.1f));
            float[] body = rig.readBody();
            for (float value : body) {
                assertTrue(Float.isFinite(value));
            }
            assertEquals(AnimBridge.FitRig.STATUS_FITTED, Math.round(body[3]));
            assertEquals(AnimBridge.FitRig.STATUS_DISABLED, Math.round(body[4]));
            assertEquals(1f, body[1], 1e-6f);
            assertEquals(1f, body[2], 1e-6f);
            assertTrue(body[0] > 0.9f && body[0] < 1.1f, "armScale=" + body[0]);
        }
    }

    @Test
    void disabledWhenDeviationIsZero() {
        requireNative();
        try (AnimBridge.FitRig rig = new AnimBridge.FitRig()) {
            assertEquals(AnimBridge.OK, rig.solveBody(measurements(), 0f));
            float[] body = rig.readBody();
            assertEquals(AnimBridge.FitRig.STATUS_DISABLED, Math.round(body[3]));
            assertEquals(1f, body[0], 1e-6f);
        }
    }

    @Test
    void armSpanSlackMatchesArmLength() {
        requireNative();
        try (AnimBridge.FitRig rig = new AnimBridge.FitRig()) {
            // 腕だけの長さは (1.6 - 0.4) = 1.2、その 10% = 0.12
            assertEquals(0.12f, rig.armSpanSlack(measurements(), 0.1f), 1e-5f);
            // 上限 0.1 で頭打ち
            assertEquals(0.12f, rig.armSpanSlack(measurements(), 0.5f), 1e-5f);
        }
    }

    @Test
    void solvesScale() {
        requireNative();
        try (AnimBridge.FitRig rig = new AnimBridge.FitRig()) {
            float[] input = new float[] {
                1.7f, 1.6f, 0.02f, 1f, // 目
                1.75f, 1.65f, 0.05f, 0.7f, // 腕スパン
                0f, 0f, 0f, 0f, // 腰
                0.05f,
            };
            assertEquals(AnimBridge.OK, rig.solveScale(input));
            float[] out = rig.readScale();
            for (float value : out) {
                assertTrue(Float.isFinite(value));
            }
            assertEquals(1.6 / 1.7, out[0], 1e-3);
            assertEquals(2f, out[2], 1e-6f);
        }
    }

    @Test
    void nonFiniteInputIsRejected() {
        requireNative();
        try (AnimBridge.FitRig rig = new AnimBridge.FitRig()) {
            float[] bad = measurements();
            bad[0] = Float.NaN;
            assertEquals(AnimBridge.ERR_INPUT, rig.solveBody(bad, 0.1f));
            assertThrows(IllegalStateException.class, () -> rig.armSpanSlack(bad, 0.1f));
        }
    }

    @Test
    void closedSessionRejectsWork() {
        requireNative();
        AnimBridge.FitRig rig = new AnimBridge.FitRig();
        rig.close();
        rig.close();
        assertTrue(rig.isClosed());
        assertThrows(IllegalStateException.class, () -> rig.solveBody(measurements(), 0.1f));
        assertThrows(IllegalStateException.class, rig::readBody);
    }
}
