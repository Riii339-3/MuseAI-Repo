package io.github.riiimc.basismc.anim;

import io.github.riiimc.basismc.nativebridge.AnimBridge;
import io.github.riiimc.basismc.nativebridge.NativeBridge;

/**
 * IK と揺れの毎フレーム駆動（U-17 / P2-5）。Minecraft に依存しない。
 *
 * <p>役割は <b>順序と刻み</b>だけ:
 * <ol>
 *   <li>{@linkplain AnimBridge.PlanRig フレーム計画}（何を解くか）を更新する</li>
 *   <li>腕を解く（左右）</li>
 *   <li>脊椎を解く</li>
 *   <li>揺れを進める（ツリーごと）</li>
 * </ol>
 *
 * <p>入力の書き込みは呼び出し側（クライアントのトラッキング層）が各 rig に直接行う。
 * ここが持つのは <b>固定刻みのアキュムレータ</b>と、rig の生存期間だけ。
 *
 * <p><b>固定刻み</b>: 目標は {@value #FIXED_HZ} Hz。フレームの経過時間が長いときは
 * 複数回まわし、{@value #MAX_STEPS_PER_TICK} 回で頭打ちにする（スパイラルを防ぐ）。
 */
public final class AnimRuntime implements AutoCloseable {

    /** 目標の刻み（Hz）。 */
    public static final int FIXED_HZ = 90;

    /** 1 回の {@link #tick(double)} でまわす最大ステップ数。 */
    public static final int MAX_STEPS_PER_TICK = 4;

    /** 揺れのツリー数の上限。 */
    public static final int MAX_JIGGLE_TREES = 8;

    private final AnimBridge.PlanRig plan;
    private final AnimBridge.SpineRig spine;
    private final int spineBones;
    private final AnimBridge.ArmRig leftArm;
    private final AnimBridge.ArmRig rightArm;
    private final AnimBridge.JiggleRig[] jiggle;
    private final AnimBridge.FitRig fit;

    private double accumulatorSeconds;
    private double timeSeconds;
    private long steps;
    private int lastError = AnimBridge.OK;
    private boolean closed;

    private AnimRuntime(Builder builder) {
        this.plan = builder.plan;
        this.spine = builder.spine;
        this.spineBones = builder.spineBones;
        this.leftArm = builder.leftArm;
        this.rightArm = builder.rightArm;
        this.jiggle = builder.jiggle.clone();
        this.fit = builder.fit;
    }

    /** ネイティブが読めていれば作れるか。 */
    public static boolean isAvailable() {
        return NativeBridge.isLoaded() || NativeBridge.tryLoad();
    }

    /** 既定の構成（脊椎 4 本・左右の腕・揺れなし）。 */
    public static Builder builder() {
        return new Builder();
    }

    /** 計画。 */
    public AnimBridge.PlanRig plan() {
        return plan;
    }

    /** 脊椎。 */
    public AnimBridge.SpineRig spine() {
        return spine;
    }

    /** 脊椎のボーン数（無ければ 0）。 */
    public int spineBoneCount() {
        return spine == null ? 0 : spineBones;
    }

    /** 腕（左）。 */
    public AnimBridge.ArmRig leftArm() {
        return leftArm;
    }

    /** 腕（右）。 */
    public AnimBridge.ArmRig rightArm() {
        return rightArm;
    }

    /** 揺れ（index が範囲外なら例外）。 */
    public AnimBridge.JiggleRig jiggle(int index) {
        return jiggle[index];
    }

    /** 揺れの本数。 */
    public int jiggleCount() {
        return jiggle.length;
    }

    /** 体格フィット（未使用なら {@code null}）。 */
    public AnimBridge.FitRig fit() {
        return fit;
    }

    /** 目標の刻み（秒）。 */
    public static double fixedStepSeconds() {
        return 1.0 / FIXED_HZ;
    }

    /**
     * フレーム進める。`dtSeconds` が揺れていても内部は固定刻みで回す。
     *
     * @return 直近のステップのエラーコード（{@link AnimBridge#OK} 以外なら何かが失敗している）
     */
    public int tick(double dtSeconds) {
        checkOpen();
        if (!(dtSeconds > 0.0) || Double.isInfinite(dtSeconds)) {
            return AnimBridge.OK;
        }
        accumulatorSeconds += Math.min(dtSeconds, 0.25);
        int budget = MAX_STEPS_PER_TICK;
        while (accumulatorSeconds >= fixedStepSeconds() && budget > 0) {
            accumulatorSeconds -= fixedStepSeconds();
            budget--;
            timeSeconds += fixedStepSeconds();
            steps++;
            lastError = stepOnce();
            if (lastError != AnimBridge.OK) {
                // 失敗したら溜め込みを捨てて、次のフレームで立て直す。
                accumulatorSeconds = 0.0;
                break;
            }
        }
        return lastError;
    }

    private int stepOnce() {
        if (plan != null) {
            int code = plan.frame();
            if (code != AnimBridge.OK) {
                return code;
            }
        }
        if (leftArm != null) {
            int code = leftArm.solve();
            if (code != AnimBridge.OK) {
                return code;
            }
        }
        if (rightArm != null) {
            int code = rightArm.solve();
            if (code != AnimBridge.OK) {
                return code;
            }
        }
        if (spine != null) {
            int code = spine.solve();
            if (code != AnimBridge.OK) {
                return code;
            }
        }
        for (AnimBridge.JiggleRig tree : jiggle) {
            int code = tree.step();
            if (code != AnimBridge.OK) {
                return code;
            }
        }
        return AnimBridge.OK;
    }

    /** これまでに進めた固定刻みの回数。 */
    public long steps() {
        return steps;
    }

    /** 経過時間（秒、固定刻みの合計）。 */
    public double timeSeconds() {
        return timeSeconds;
    }

    /** 直近のエラーコード。 */
    public int lastError() {
        return lastError;
    }

    /** 溜まっている端数（秒）。 */
    public double pendingSeconds() {
        return accumulatorSeconds;
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        closeQuietly(plan);
        closeQuietly(spine);
        closeQuietly(leftArm);
        closeQuietly(rightArm);
        for (AnimBridge.JiggleRig tree : jiggle) {
            closeQuietly(tree);
        }
        closeQuietly(fit);
    }

    private static void closeQuietly(AutoCloseable resource) {
        if (resource == null) {
            return;
        }
        try {
            resource.close();
        } catch (Exception ignored) {
            // 後片付けで落ちても、他のリソースの解放は続ける。
        }
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("ランタイムは閉じています。");
        }
    }

    /** 構成。使う rig だけを指定する（{@code null} はその段を飛ばす）。 */
    public static final class Builder {
        private AnimBridge.PlanRig plan;
        private AnimBridge.SpineRig spine;
        private int spineBones;
        private AnimBridge.ArmRig leftArm;
        private AnimBridge.ArmRig rightArm;
        private AnimBridge.JiggleRig[] jiggle = new AnimBridge.JiggleRig[0];
        private AnimBridge.FitRig fit;
        private boolean built;

        private Builder() {
        }

        /** 計画を使う。 */
        public Builder withPlan() {
            checkNotBuilt();
            this.plan = new AnimBridge.PlanRig();
            return this;
        }

        /** 脊椎を使う（`bones` 本）。 */
        public Builder withSpine(int bones) {
            checkNotBuilt();
            this.spine = new AnimBridge.SpineRig(bones);
            this.spineBones = bones;
            return this;
        }

        /** 腕を使う（左右）。 */
        public Builder withArms() {
            checkNotBuilt();
            this.leftArm = new AnimBridge.ArmRig(true);
            this.rightArm = new AnimBridge.ArmRig(false);
            return this;
        }

        /** 揺れを `trees` 本使う（1 本あたり `points` 点・`colliders` コライダ）。 */
        public Builder withJiggle(int trees, int points, int colliders) {
            checkNotBuilt();
            if (trees < 0 || trees > MAX_JIGGLE_TREES) {
                throw new IllegalArgumentException("揺れの本数が範囲外です。");
            }
            AnimBridge.JiggleRig[] created = new AnimBridge.JiggleRig[trees];
            for (int i = 0; i < trees; i++) {
                created[i] = new AnimBridge.JiggleRig(points, colliders);
            }
            this.jiggle = created;
            return this;
        }

        /** 体格フィットを使う。 */
        public Builder withFit() {
            checkNotBuilt();
            this.fit = new AnimBridge.FitRig();
            return this;
        }

        /** 作る。 */
        public AnimRuntime build() {
            checkNotBuilt();
            built = true;
            if (!isAvailable()) {
                throw new IllegalStateException("ネイティブライブラリを読み込めません。");
            }
            return new AnimRuntime(this);
        }

        private void checkNotBuilt() {
            if (built) {
                throw new IllegalStateException("構成は作り直せません。");
            }
        }
    }
}
