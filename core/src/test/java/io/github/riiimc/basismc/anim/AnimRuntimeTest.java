package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.riiimc.basismc.nativebridge.AnimBridge;
import io.github.riiimc.basismc.nativebridge.NativeBridge;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** 毎フレーム駆動（U-17 / P2-5）。ネイティブが無い環境ではスキップする。 */
class AnimRuntimeTest {

    private static final boolean NATIVE_REQUIRED = "1".equals(System.getenv("BASISMC_NATIVE_REQUIRED"));

    private static void requireNative() {
        boolean loaded = NativeBridge.tryLoad();
        if (NATIVE_REQUIRED) {
            assertTrue(loaded, "ネイティブライブラリを読み込めません: " + NativeBridge.statusMessage());
        } else {
            Assumptions.assumeTrue(loaded, "ネイティブライブラリが無いためスキップ（ローカル実行）");
        }
    }

    private static final float[] IDENTITY = {0f, 0f, 0f, 1f};
    private static final float[] FORWARD = {0f, 0f, 1f};

    /** 脊椎のレスト・姿勢・目標を毎フレーム書く。 */
    private static void writeSpine(AnimRuntime runtime, int bones, float headX) {
        AnimBridge.SpineRig spine = runtime.spine();
        for (int i = 0; i < bones; i++) {
            spine.setPose(i, 0f, 1f + 0.15f * i, 0f, 0f, 0f, 0f, 1f);
        }
        spine.setTargets(new float[] {0f, 1f, 0f}, IDENTITY,
                new float[] {0f, 0f, 0f}, IDENTITY,
                new float[] {headX, 1f + 0.15f * (bones - 1), 0f}, IDENTITY,
                FORWARD, 0f, 0, false, 1f, 1f, 1f, true, 0f);
    }

    private static float[] planHandles() {
        float[] values = new float[AnimBridge.PlanRig.HANDLE_FLOATS];
        int[] bound = {0, 1, 2, 3, 4, 5, 7, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20,
            21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31};
        for (int index : bound) {
            values[index] = 1f;
        }
        values[6] = 4f;
        values[8] = 2f;
        return values;
    }

    private static float[] planFacts(int frame) {
        float[] values = new float[AnimBridge.PlanRig.FACT_FLOATS];
        values[0] = 1f; // hips tracked
        values[5] = 1f; // foot sim ready
        values[6] = 1f; // foot IK setting
        values[7] = 1f; // upright
        values[9] = 1f / 90f;
        values[16] = 1f;
        values[17] = 1f;
        values[18] = 1f;
        values[19] = 1f;
        values[28] = 1f;
        values[34] = 1f;
        return values;
    }

    private static void writeArm(AnimBridge.ArmRig arm, boolean isLeft, float targetX) {
        float side = isLeft ? -1f : 1f;
        arm.setBody(
                new float[] {0f, 1.4f, 0f},
                new float[] {0.2f * side, 1.5f, 0f},
                new float[] {0.5f * side, 1.2f, 0.2f},
                new float[] {0.8f * side, 0.9f, 0.3f});
        arm.setTarget(new float[] {0.2f * side + targetX, 0.9f, 0.4f}, IDENTITY,
                new float[] {0f, 1.7f, 0f}, true);
    }

    @Test
    void ticksEveryFrameWithoutCrashing() {
        requireNative();
        int bones = 4;
        try (AnimRuntime runtime = AnimRuntime.builder()
                .withPlan()
                .withSpine(bones)
                .withArms()
                .withJiggle(1, 4, 0)
                .build()) {
            // 計画のハンドル束縛（1 回だけ）。
            runtime.plan().setHandles(planHandles());
            assertEquals(AnimBridge.OK, runtime.plan().bind());

            // 脊椎のレスト（1 回だけ）。
            for (int i = 0; i < bones; i++) {
                runtime.spine().setRest(i, 0f, 1f + 0.15f * i, 0f, 0f, 0f, 0f, 1f);
            }
            assertEquals(AnimBridge.OK, runtime.spine().bind());

            // 揺れの点（1 回だけ bind）。
            AnimBridge.JiggleRig tree = runtime.jiggle(0);
            for (int i = 0; i < 4; i++) {
                float y = 2f - 0.5f * i;
                tree.setPoint(i, 0f, y, 0f, 0f, y + 0.5f, 0f,
                        i == 0 ? 0f : 0.5f, i == 0 ? 0f : 0.05f, 0.5f * i, i - 1,
                        true, 0f, 0f, 0f, 1f);
                tree.setParameters(i, 1f, 0.64f, false, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 0f, 0f, 0f);
            }
            assertEquals(AnimBridge.OK, tree.bind());

            for (int frame = 0; frame < 300; frame++) {
                runtime.plan().setFacts(planFacts(frame));
                writeSpine(runtime, bones, 0.02f * (frame % 10));
                writeArm(runtime.leftArm(), true, 0.01f * (frame % 10));
                writeArm(runtime.rightArm(), false, 0.01f * (frame % 10));
                tree.setConfig(0f, -9.81f, 0f, 1, 1f / 90f, 0f, 0f, 0f, 0f, frame / 90.0);
                int code = runtime.tick(1.0 / 60.0);
                assertEquals(AnimBridge.OK, code, "frame=" + frame + " step " + runtime.steps());
            }

            assertTrue(runtime.steps() >= 300, "steps=" + runtime.steps());
            assertTrue(runtime.timeSeconds() > 4.0, "time=" + runtime.timeSeconds());
            assertTrue(runtime.leftArm().read().isFinite());
            assertTrue(runtime.rightArm().read().isFinite());
            for (int i = 0; i < bones; i++) {
                float[] bone = runtime.spine().readBone(i);
                for (float value : bone) {
                    assertTrue(Float.isFinite(value));
                }
            }
            float[] pose = tree.readPose(3);
            for (float value : pose) {
                assertTrue(Float.isFinite(value));
            }
        }
    }

    @Test
    void fixedStepAccumulatesFractionalTime() {
        requireNative();
        try (AnimRuntime runtime = AnimRuntime.builder().withArms().build()) {
            writeArm(runtime.leftArm(), true, 0f);
            writeArm(runtime.rightArm(), false, 0f);
            // 90 Hz ちょうどの刻みなら、1 フレーム 1 ステップ。
            runtime.tick(AnimRuntime.fixedStepSeconds());
            assertEquals(1, runtime.steps());

            // 長いフレームは上限までまとめて回す。
            AnimRuntime other = AnimRuntime.builder().withArms().build();
            try {
                writeArm(other.leftArm(), true, 0f);
                writeArm(other.rightArm(), false, 0f);
                other.tick(1.0 / 10.0);
                assertEquals(AnimRuntime.MAX_STEPS_PER_TICK, other.steps());
                assertTrue(other.pendingSeconds() > 0.0);
            } finally {
                other.close();
            }
        }
    }

    @Test
    void zeroOrNegativeDeltaDoesNothing() {
        requireNative();
        try (AnimRuntime runtime = AnimRuntime.builder().withArms().build()) {
            assertEquals(AnimBridge.OK, runtime.tick(0.0));
            assertEquals(AnimBridge.OK, runtime.tick(-1.0));
            assertEquals(0, runtime.steps());
        }
    }

    @Test
    void closedRuntimeRejectsTicks() {
        requireNative();
        AnimRuntime runtime = AnimRuntime.builder().withArms().build();
        runtime.close();
        runtime.close();
        assertTrue(runtime.isClosed());
        assertThrows(IllegalStateException.class, () -> runtime.tick(1.0 / 60.0));
    }

    @Test
    void builderRejectsBadArguments() {
        requireNative();
        assertThrows(IllegalArgumentException.class,
                () -> AnimRuntime.builder().withJiggle(AnimRuntime.MAX_JIGGLE_TREES + 1, 4, 0));
        assertThrows(IllegalArgumentException.class, () -> AnimRuntime.builder().withJiggle(1, 1, 0));
        AnimRuntime.Builder builder = AnimRuntime.builder().withArms();
        builder.build().close();
        assertThrows(IllegalStateException.class, builder::build);
    }
}
