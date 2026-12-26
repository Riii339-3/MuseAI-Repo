package io.github.riiimc.basismc.anim;

/**
 * フレーム間隔を秒へ直す時計（U-17 / P2-5）。Minecraft に依存しない。
 *
 * <p>`System.nanoTime()` を渡して使う。一時停止・ロード・デバッガ停止のあとに巨大な `dt` が
 * 来ても、`AnimRuntime` の刻みが爆発しないように上限で頭打ちにする。
 */
public final class FrameClock {

    /** 1 度に進める上限（秒）。 */
    public static final double MAX_DELTA_SECONDS = 0.25;

    private long lastNanos;
    private boolean started;
    private double lastDeltaSeconds;

    /** 時計をリセットする（ポーズ解除・ワールド切替で呼ぶ）。 */
    public void reset() {
        started = false;
        lastDeltaSeconds = 0.0;
    }

    /** 次の `dt`（秒）。初回とリセット直後は `0`。 */
    public double tick(long nowNanos) {
        if (!started) {
            started = true;
            lastNanos = nowNanos;
            lastDeltaSeconds = 0.0;
            return 0.0;
        }
        long elapsed = nowNanos - lastNanos;
        lastNanos = nowNanos;
        double seconds = elapsed / 1_000_000_000.0;
        if (!(seconds > 0.0)) {
            lastDeltaSeconds = 0.0;
            return 0.0;
        }
        if (seconds > MAX_DELTA_SECONDS) {
            seconds = MAX_DELTA_SECONDS;
        }
        lastDeltaSeconds = seconds;
        return seconds;
    }

    /** 直前の `dt`（秒）。 */
    public double lastDeltaSeconds() {
        return lastDeltaSeconds;
    }
}
