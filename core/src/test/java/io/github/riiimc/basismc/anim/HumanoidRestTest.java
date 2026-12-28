package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 人型のレスト姿勢と対応表（Phase 3 / 描画への反映）。 */
class HumanoidRestTest {

    @Test
    void bindsBothArms() {
        SkeletonBinding binding = HumanoidRest.binding();
        assertEquals(4, binding.indexOf(BoneSlot.LEFT_FOREARM));
        assertEquals(7, binding.indexOf(BoneSlot.RIGHT_FOREARM));
        assertTrue(binding.indexOf(BoneSlot.LEFT_FOREARM) >= 0);
        assertTrue(binding.indexOf(BoneSlot.RIGHT_FOREARM) >= 0);
        assertEquals(0, binding.indexOf(BoneSlot.HIPS));
        assertEquals(2, binding.indexOf(BoneSlot.HEAD));
        // 手も左右とも割り当てる（求解の手先目標に要る）。
        assertTrue(binding.indexOf(BoneSlot.LEFT_HAND) >= 0);
        assertTrue(binding.indexOf(BoneSlot.RIGHT_HAND) >= 0);
    }

    @Test
    void indicesAreUniqueAndInRange() {
        // 添字の重複は「別の部位が同じ値で動く」事故になるので、必ず一意。
        java.util.Set<Integer> used = new java.util.HashSet<>();
        SkeletonBinding binding = HumanoidRest.binding();
        for (BoneSlot slot : BoneSlot.values()) {
            int index = binding.indexOf(slot);
            if (index < 0) {
                continue;
            }
            assertTrue(index >= 0 && index < HumanoidRest.CAPACITY,
                    slot + " の添字が範囲外: " + index);
            assertTrue(used.add(index), slot + " の添字が重複: " + index);
        }
        // 脊椎・左右の腕・脚が最低限そろっていること。
        for (BoneSlot slot : new BoneSlot[] {BoneSlot.HIPS, BoneSlot.CHEST, BoneSlot.HEAD,
                BoneSlot.LEFT_UPPER_ARM, BoneSlot.LEFT_FOREARM, BoneSlot.LEFT_HAND,
                BoneSlot.RIGHT_UPPER_ARM, BoneSlot.RIGHT_FOREARM, BoneSlot.RIGHT_HAND,
                BoneSlot.LEFT_UPPER_LEG, BoneSlot.LEFT_LOWER_LEG,
                BoneSlot.RIGHT_UPPER_LEG, BoneSlot.RIGHT_LOWER_LEG}) {
            assertTrue(binding.indexOf(slot) >= 0, slot + " が未登録");
        }
    }

    @Test
    void debugTargetsAreMirrored() {
        io.github.riiimc.basismc.anim.IkTargets targets =
                io.github.riiimc.basismc.anim.DebugTargets.hands(7);
        float[] left = targets.leftHand();
        float[] right = targets.rightHand();
        // 左右は xz が反転し、y は同じ（レスト姿勢の向きと揃っている）。
        assertEquals(-right[0], left[0], 1e-6f);
        assertEquals(left[1], right[1], 1e-6f);
        assertEquals(-right[2], left[2], 1e-6f);
    }

    @Test
    void restPoseIsMirroredAndNotDegenerate() {
        AnimSkeleton skeleton = HumanoidRest.input();
        float[] leftHand = skeleton.position(5);
        float[] rightHand = skeleton.position(8);
        float[] leftElbow = skeleton.position(4);
        float[] rightElbow = skeleton.position(7);
        // 左手が正・右手が負（描画側の向きに合わせる）。左右で x が反転し、y は同じ。
        assertEquals(-rightHand[0], leftHand[0], 1e-6f);
        assertEquals(rightHand[1], leftHand[1], 1e-6f);
        assertEquals(-rightElbow[0], leftElbow[0], 1e-6f);
        assertEquals(rightElbow[1], leftElbow[1], 1e-6f);
        // 縮退していない（手が肩より下・外）。
        assertTrue(leftHand[0] > 0f);
        assertTrue(rightHand[0] < 0f);
        assertTrue(Math.abs(leftHand[0]) > Math.abs(leftElbow[0]));
        assertTrue(leftHand[1] < leftElbow[1]);
        // 回転は単位。
        assertEquals(1f, skeleton.rotation(7)[3], 1e-6f);
    }
}
