package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** フレーム間隔（Phase 2.7 のクライアント配線）。ネイティブ不要。 */
class FrameClockTest {

    @Test
    void firstTickIsZero() {
        FrameClock clock = new FrameClock();
        assertEquals(0.0, clock.tick(1_000L));
        assertEquals(1.0 / 60.0, clock.tick(1_000L + 16_666_667L), 1e-6);
    }

    @Test
    void clampsHugeGaps() {
        FrameClock clock = new FrameClock();
        clock.tick(0L);
        // 5 秒の空白（ポーズ明け）でも上限で頭打ち。
        assertEquals(FrameClock.MAX_DELTA_SECONDS, clock.tick(5_000_000_000L), 1e-9);
        assertEquals(FrameClock.MAX_DELTA_SECONDS, clock.lastDeltaSeconds(), 1e-9);
    }

    @Test
    void ignoresBackwardsOrEqualTime() {
        FrameClock clock = new FrameClock();
        clock.tick(100L);
        assertEquals(0.0, clock.tick(100L));
        assertEquals(0.0, clock.tick(50L));
        // 戻った時刻が基準になるので、次の前進はその差で測られる。
        assertEquals(0.00100005, clock.tick(1_000_100L), 1e-12);
    }

    @Test
    void resetStartsOver() {
        FrameClock clock = new FrameClock();
        clock.tick(0L);
        assertEquals(0.001, clock.tick(1_000_000L), 1e-9);
        clock.reset();
        assertEquals(0.0, clock.tick(9_000_000_000L));
        assertEquals(0.0, clock.lastDeltaSeconds());
    }
}
