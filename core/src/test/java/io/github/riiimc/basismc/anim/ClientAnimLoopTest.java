package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** クライアント tick からの毎フレーム駆動（Phase 2.7）。 */
class ClientAnimLoopTest {

    @Test
    void neverThrowsEvenWithoutNative() {
        ClientAnimLoop loop = new ClientAnimLoop();
        long now = 0L;
        for (int frame = 0; frame < 200; frame++) {
            now += 16_666_667L;
            loop.tick(now);
            assertNull(loop.failure(), "frame=" + frame);
        }
        // ネイティブが無い環境では静かに止まる（クライアントは生かす）。
        assertTrue(loop.state() == ClientAnimLoop.State.RUNNING
                || loop.state() == ClientAnimLoop.State.NATIVE_UNAVAILABLE, loop.state().name());
    }

    @Test
    void clampsLongPause() {
        ClientAnimLoop loop = new ClientAnimLoop();
        loop.tick(0L);
        loop.tick(1_000_000_000L);
        assertEquals(1.0, loop.lastDeltaSeconds(), 1e-6);
        loop.tick(60_000_000_000L);
        assertEquals(FrameClock.MAX_DELTA_SECONDS, loop.lastDeltaSeconds(), 1e-9);
    }

    @Test
    void resetClockRestartsMeasurement() {
        ClientAnimLoop loop = new ClientAnimLoop();
        loop.tick(0L);
        loop.tick(1_000_000L);
        loop.resetClock();
        loop.tick(2_000_000L);
        assertEquals(0.0, loop.lastDeltaSeconds());
    }
}
