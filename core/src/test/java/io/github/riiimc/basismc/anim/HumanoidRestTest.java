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
