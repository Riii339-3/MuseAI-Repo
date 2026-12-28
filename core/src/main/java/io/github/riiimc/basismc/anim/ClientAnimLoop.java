package io.github.riiimc.basismc.anim;

import io.github.riiimc.basismc.nativebridge.AnimBridge;
import io.github.riiimc.basismc.nativebridge.NativeBridge;

/**
 * クライアント tick から呼ばれる毎フレーム駆動（U-17 / P2-5）。Minecraft に依存しない。
 *
 * <p>{@link FrameClock} で `dt` を作り、{@link SkeletonDriver} を回す。初回に一度だけ
 * ネイティブを読み、以後は使い回す。**例外は握り潰して 1 度だけ停止**する
 * （クライアントを落とさない。原因は {@link #failure()} で見られる）。
 *
 * <p>描画（部位の組み替え）はまだ繋いでいないので、ここでは骨格の往復だけを回す。
 */
public final class ClientAnimLoop {

    /** 状態。 */
    public enum State {
        /** まだ一度も回していない。 */
        NEW,
        /** 毎フレーム回っている。 */
        RUNNING,
        /** ネイティブが無いので動かない（クライアントは生かす）。 */
        NATIVE_UNAVAILABLE,
        /** 例外で停止した。 */
        FAILED
    }

    private final FrameClock clock = new FrameClock();
    private State state = State.NEW;
    private Throwable failure;
    private AnimRuntime runtime;
    private SkeletonDriver driver;
    private AnimSkeleton input;
    private AnimSkeleton output;
    private int lastError = AnimBridge.OK;
    private IkTargets targets = new IkTargets();

    /** 1 フレーム進める。例外は投げない。 */
    public void tick(long nowNanos) {
        double dt = clock.tick(nowNanos);
        if (state == State.FAILED || state == State.NATIVE_UNAVAILABLE) {
            return;
        }
        try {
            if (state == State.NEW) {
                start();
                if (state != State.RUNNING) {
                    return;
                }
            }
            lastError = driver.step(dt, input, output);
        } catch (Throwable t) {
            failure = t;
            state = State.FAILED;
            closeQuietly();
        }
    }

    /** 状態。 */
    public State state() {
        return state;
    }

    /** 動いているか。 */
    public boolean isRunning() {
        return state == State.RUNNING;
    }

    /** 停止した原因（無ければ `null`）。 */
    public Throwable failure() {
        return failure;
    }

    /** 直前の `dt`（秒）。 */
    public double lastDeltaSeconds() {
        return clock.lastDeltaSeconds();
    }

    /** 直近のエラーコード。 */
    public int lastError() {
        return lastError;
    }

    /**
     * IK の目標を差し替える（VR 入力などから呼ぶ）。未設定なら何もしない。
     *
     * <p>目標が無い間は出力を描画へ反映しないので、バニラの姿勢・歩行アニメはそのまま残る。
     */
    public void setTargets(IkTargets targets) {
        this.targets = targets == null ? new IkTargets() : targets;
        if (driver != null) {
            driver.setTargets(this.targets);
        }
    }

    /** 目標が立っているか（手か足に重みがあるか）。 */
    public boolean hasTargets() {
        return targets.hasHands() || targets.hasFeet();
    }

    /** 直近の骨格（描画へ反映する用）。まだ動いていなければ `null`。 */
    public AnimSkeleton output() {
        return output;
    }

    /** ワールド切替・ポーズ解除で時計を戻す。 */
    public void resetClock() {
        clock.reset();
    }

    /** 解放する。以後 `tick` は何もしない。 */
    public void close() {
        if (state == State.RUNNING) {
            state = State.NEW;
        }
        closeQuietly();
    }

    private void start() {
        if (!NativeBridge.tryLoad() && !NativeBridge.isLoaded()) {
            state = State.NATIVE_UNAVAILABLE;
            return;
        }
        runtime = AnimRuntime.builder().withSpine(3).withArms().build();
        input = HumanoidRest.input();
        output = new AnimSkeleton(HumanoidRest.CAPACITY);
        SkeletonBinding binding = HumanoidRest.binding();
        driver = new SkeletonDriver(runtime, binding).setSpineChain(0, 1, 2).setTargets(targets);
        driver.bindRest(input);
        state = State.RUNNING;
    }

    private void closeQuietly() {
        SkeletonDriver local = driver;
        driver = null;
        if (runtime != null) {
            try {
                runtime.close();
            } catch (Exception ignored) {
                // 解放の失敗は握り潰す（クライアントを落とさない）。
            }
            runtime = null;
        }
        if (local != null) {
            local = null;
        }
    }
}
