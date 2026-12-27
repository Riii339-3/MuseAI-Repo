package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.riiimc.basismc.nativebridge.AnimBridge;
import io.github.riiimc.basismc.nativebridge.NativeBridge;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** 目標を渡したときの毎フレーム駆動（Phase 2.7）。 */
class ClientAnimLoopTargetsTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    @Test
    void followsHandTargets() {
        requireNative();
        ClientAnimLoop loop = new ClientAnimLoop();
        // 真ん中あたりを狙う（レスト姿勢から離した位置）。
        loop.setTargets(new IkTargets()
                .hands(new float[] {0.55f, 1.35f, 0.35f}, new float[] {-0.55f, 1.35f, 0.35f}, 1f));
        assertTrue(loop.hasTargets());

        long now = 0L;
        for (int frame = 0; frame < 240; frame++) {
            now += 8_333_333L; // 120 Hz
            loop.tick(now);
        }
        assertEquals(ClientAnimLoop.State.RUNNING, loop.state(), () -> String.valueOf(loop.failure()));
        assertEquals(AnimBridge.OK, loop.lastError());
        AnimSkeleton output = loop.output();
        assertNotNull(output);
        // 出力の手（骨格 5 = 左手）が目標の近くへ寄っている。
        float[] hand = output.position(5);
        double distance = Math.sqrt(Math.pow(hand[0] - 0.55, 2) + Math.pow(hand[1] - 1.35, 2)
                + Math.pow(hand[2] - 0.35, 2));
        assertTrue(distance < 0.35, "手と目標の距離=" + distance);
    }

    @Test
    void noTargetsMeansNoChange() {
        ClientAnimLoop loop = new ClientAnimLoop();
        assertFalse(loop.hasTargets());
        loop.setTargets(null);
        assertFalse(loop.hasTargets());
    }
}
