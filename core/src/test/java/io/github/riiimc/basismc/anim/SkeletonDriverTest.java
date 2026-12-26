package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.riiimc.basismc.nativebridge.AnimBridge;
import io.github.riiimc.basismc.nativebridge.NativeBridge;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** 骨格と IK の橋渡し（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class SkeletonDriverTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    /** 脊椎 3 本（0=骨盤, 1=胸, 2=頭）と左腕（3=上腕, 4=前腕, 5=手）。 */
    private static SkeletonBinding binding() {
        return new SkeletonBinding()
                .bind(BoneSlot.HIPS, 0)
                .bind(BoneSlot.CHEST, 1)
                .bind(BoneSlot.HEAD, 2)
                .bind(BoneSlot.LEFT_UPPER_ARM, 3)
                .bind(BoneSlot.LEFT_FOREARM, 4)
                .bind(BoneSlot.LEFT_HAND, 5);
    }

    private static AnimSkeleton restSkeleton() {
        AnimSkeleton skeleton = new AnimSkeleton(6);
        skeleton.setBone(0, 0f, 1f, 0f, 0f, 0f, 0f, 1f);
        skeleton.setBone(1, 0f, 1.15f, 0f, 0f, 0f, 0f, 1f);
        skeleton.setBone(2, 0f, 1.45f, 0f, 0f, 0f, 0f, 1f);
        skeleton.setBone(3, 0.3f, 1.3f, 0f, 0f, 0f, 0f, 1f);
        skeleton.setBone(4, 0.5f, 1.05f, 0.1f, 0f, 0f, 0f, 1f);
        skeleton.setBone(5, 0.7f, 0.8f, 0.2f, 0f, 0f, 0f, 1f);
        return skeleton;
    }

    @Test
    void drivesSpineAndArms() {
        requireNative();
        try (AnimRuntime runtime = AnimRuntime.builder().withSpine(3).withArms().build()) {
            SkeletonDriver driver = new SkeletonDriver(runtime, binding()).setSpineChain(0, 1, 2);
            AnimSkeleton input = restSkeleton();
            assertEquals(AnimBridge.OK, driver.bindRest(input));
            assertTrue(driver.isRestBound());
            assertEquals(3, driver.spineBones());

            AnimSkeleton output = new AnimSkeleton(6);
            for (int frame = 0; frame < 120; frame++) {
                // 頭を少し前へ動かす（トラッキングの代わり）。
                input.setPosition(2, 0.01f * (frame % 10), 1.45f, 0.02f * (frame % 5));
                int code = driver.step(1.0 / 60.0, input, output);
                assertEquals(AnimBridge.OK, code, "frame=" + frame);
            }
            for (int bone = 0; bone < 6; bone++) {
                for (float value : output.position(bone)) {
                    assertTrue(Float.isFinite(value), "bone=" + bone);
                }
                float[] q = output.rotation(bone);
                double length = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
                assertTrue(Math.abs(length - 1.0) < 1e-2, "bone=" + bone + " |q|=" + length);
            }
        }
    }

    @Test
    void spineChainMustMatchRig() {
        requireNative();
        try (AnimRuntime runtime = AnimRuntime.builder().withSpine(3).build()) {
            SkeletonDriver driver = new SkeletonDriver(runtime, binding()).setSpineChain(0, 1);
            assertThrows(IllegalStateException.class, () -> driver.bindRest(restSkeleton()));
            SkeletonDriver other = new SkeletonDriver(runtime, binding());
            // 並びを決めていなければ何もしない。
            assertEquals(AnimBridge.OK, other.bindRest(restSkeleton()));
        }
    }

    @Test
    void badIndicesAreRejected() {
        requireNative();
        try (AnimRuntime runtime = AnimRuntime.builder().withSpine(3).build()) {
            SkeletonDriver driver = new SkeletonDriver(runtime, binding());
            assertThrows(IllegalArgumentException.class,
                    () -> driver.setSpineChain(0, AnimSkeleton.MAX_BONES));
            assertThrows(IllegalArgumentException.class, () -> driver.setChestHintIndex(-2));
        }
    }
}
