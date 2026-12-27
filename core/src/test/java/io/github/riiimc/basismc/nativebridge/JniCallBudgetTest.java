package io.github.riiimc.basismc.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.riiimc.basismc.anim.AnimRuntime;
import io.github.riiimc.basismc.anim.AnimSkeleton;
import io.github.riiimc.basismc.anim.BoneSlot;
import io.github.riiimc.basismc.anim.SkeletonBinding;
import io.github.riiimc.basismc.anim.SkeletonDriver;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** §7「1 フレームあたり JNI 呼び出しは 10 回未満」の実測。 */
class JniCallBudgetTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    private static AnimSkeleton skeleton() {
        AnimSkeleton s = new AnimSkeleton(16);
        s.setBone(0, 0f, 1f, 0f, 0f, 0f, 0f, 1f);
        s.setBone(1, 0f, 1.15f, 0f, 0f, 0f, 0f, 1f);
        s.setBone(2, 0f, 1.45f, 0f, 0f, 0f, 0f, 1f);
        s.setBone(3, 0.3f, 1.3f, 0f, 0f, 0f, 0f, 1f);
        s.setBone(4, 0.5f, 1.05f, 0.1f, 0f, 0f, 0f, 1f);
        s.setBone(5, 0.7f, 0.8f, 0.2f, 0f, 0f, 0f, 1f);
        return s;
    }

    @Test
    void oneFrameStaysUnderTenCalls() {
        requireNative();
        SkeletonBinding binding = new SkeletonBinding()
                .bind(BoneSlot.HIPS, 0).bind(BoneSlot.CHEST, 1).bind(BoneSlot.HEAD, 2)
                .bind(BoneSlot.LEFT_UPPER_ARM, 3).bind(BoneSlot.LEFT_FOREARM, 4)
                .bind(BoneSlot.LEFT_HAND, 5);
        try (AnimRuntime runtime = AnimRuntime.builder().withSpine(3).withArms().build()) {
            SkeletonDriver driver = new SkeletonDriver(runtime, binding).setSpineChain(0, 1, 2);
            AnimSkeleton input = skeleton();
            AnimSkeleton output = new AnimSkeleton(16);
            driver.bindRest(input);
            // 1 フレーム目でダイレクトバッファを確保させる（2 フレーム目からが本番）。
            driver.step(1.0 / 60.0, input, output);

            NativeBridge.resetJniCalls();
            driver.step(1.0 / 60.0, input, output);
            long calls = NativeBridge.jniCalls();
            assertTrue(calls < 10, "1 フレームの JNI 呼び出し=" + calls);
            assertEquals(0, calls % 1);
        }
    }
}
