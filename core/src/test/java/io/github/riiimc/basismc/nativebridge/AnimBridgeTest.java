package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** {@link AnimBridge} の配線（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class AnimBridgeTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    static AnimBridge.LegInput sampleInput() {
        return new AnimBridge.LegInput()
                .root(0f, 0.9f, 0f)
                .mid(0f, 0.5f, 0.05f)
                .tip(0f, 0.1f, 0f)
                .rootRotation(0f, 0f, 0f, 1f)
                .midRotation(0f, 0f, 0f, 1f)
                .target(0f, 0f, 0.1f)
                .targetRotation(0f, 0f, 0f, 1f)
                .hint(0f, 0.5f, 1f)
                .hintWeight(1f)
                .reachSoftness(0.1f)
                .targetOffset(0f, 0f, 0f, 1f)
                .bendNormal(0f, 0f, 1f)
                .anteriorNormal(0f, 0f, 1f)
                .hintRotation(0f, 0f, 0f, 1f)
                .hintIsTracker(false)
                .hasHintRotation(false)
                .footRotation(0f, 0f, 0f, 1f)
                .up(0f, 1f, 0f)
                .hipsForward(0f, 0f, 1f)
                .hipsRight(1f, 0f, 0f)
                .hasBodyFrame(true);
    }

    @Test
    void layoutMatchesNative() {
        assertEquals(59, AnimBridge.LEG_INPUT_FLOATS);
        assertEquals(51, AnimBridge.LEG_OUTPUT_FLOATS);
        assertEquals(AnimBridge.LEG_INPUT_FLOATS, sampleInput().v.length);
    }

    @Test
    void solvesLegThroughNative() {
        requireNative();
        try (AnimBridge.Session session = new AnimBridge.Session()) {
            AnimBridge.LegOutput output = new AnimBridge.LegOutput();
            int code = session.solveLeg(sampleInput(), output);
            assertEquals(AnimBridge.OK, code, AnimBridge.statusMessage(code));
            assertTrue(output.isFinite());
            assertTrue(output.reachRatio() > 0f, "reachRatio=" + output.reachRatio());
            assertTrue(output.upperLength() > 0f);
            assertTrue(output.lowerLength() > 0f);
            assertTrue(output.kneeAngleDeg() >= 0f && output.kneeAngleDeg() <= 180f);
            float[] foot = output.footSolved();
            float distance = (float) Math.sqrt(
                    Math.pow(foot[0] - 0f, 2) + Math.pow(foot[1] - 0f, 2) + Math.pow(foot[2] - 0.1f, 2));
            assertTrue(distance < 0.35f, "足首のずれ=" + distance);
        }
    }

    @Test
    void bufferIsReusableAcrossFrames() {
        requireNative();
        try (AnimBridge.Session session = new AnimBridge.Session()) {
            for (int frame = 0; frame < 120; frame++) {
                AnimBridge.LegOutput output = new AnimBridge.LegOutput();
                int code = session.solveLeg(sampleInput(), output);
                assertEquals(AnimBridge.OK, code);
                assertTrue(output.isFinite());
            }
        }
    }

    @Test
    void sessionClosesOnce() {
        requireNative();
        AnimBridge.Session session = new AnimBridge.Session();
        assertFalse(session.isClosed());
        session.close();
        session.close();
        assertTrue(session.isClosed());
        assertThrows(IllegalStateException.class, () -> session.solveLeg(sampleInput(), new AnimBridge.LegOutput()));
    }

    @Test
    void statusMessagesAreSafe() {
        for (int code : new int[] {AnimBridge.OK, AnimBridge.ERR_NULL, AnimBridge.ERR_LENGTH, AnimBridge.ERR_INPUT, 42}) {
            String message = AnimBridge.statusMessage(code);
            assertTrue(message.endsWith("。"), message);
            assertFalse(message.contains("/"), message);
            assertFalse(message.contains(".so"), message);
            assertFalse(message.contains("\\"), message);
        }
    }
}
