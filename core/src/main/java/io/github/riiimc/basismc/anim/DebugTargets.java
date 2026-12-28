package io.github.riiimc.basismc.anim;

/**
 * デバッグ入力（Phase 3 / P3-7）。VR 入力が無くても IK の経路を動かすための<b>純粋な計算</b>。
 *
 * <p>時刻（ティック）から手の目標を作る。同じ入力に対して常に同じ結果になるので、
 * 自己診断でも実機でも同じ動きを確認できる。例外は投げない。
 */
public final class DebugTargets {

    /** 手を動かす半径（m）。 */
    public static final float RADIUS = 0.35f;
    /** 目標を有効にする既定の重み。 */
    public static final float WEIGHT = 1f;
    /** 1 周期のティック数。 */
    public static final int PERIOD_TICKS = 80;

    private DebugTargets() {
    }

    /**
     * ティック数から手の目標を作る（左右が逆位相で回る）。
     *
     * @param ticks 経過ティック（負値は 0 として扱う）
     */
    public static IkTargets hands(long ticks) {
        long t = Math.max(0L, ticks);
        double phase = (t % PERIOD_TICKS) / (double) PERIOD_TICKS * Math.PI * 2.0;
        float[] left = {
                (float) (Math.cos(phase) * RADIUS), 0.9f, (float) (Math.sin(phase) * RADIUS)};
        float[] right = {
                (float) (-Math.cos(phase) * RADIUS), 0.9f, (float) (-Math.sin(phase) * RADIUS)};
        return new IkTargets().hands(left, right, WEIGHT);
    }

    /** 何も指定しない（＝完全バニラに戻す）。 */
    public static IkTargets none() {
        return new IkTargets().clear();
    }

    /** ティック数 → 半周（自己診断で「姿勢が変わる」ことを確かめる用）。 */
    public static long oppositePhase(long ticks) {
        return Math.max(0L, ticks) + PERIOD_TICKS / 2L;
    }
}
