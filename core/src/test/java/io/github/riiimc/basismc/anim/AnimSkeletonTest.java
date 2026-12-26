package io.github.riiimc.basismc.anim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 骨格と役割の対応（U-17 / P2-5）。ネイティブ不要。 */
class AnimSkeletonTest {

    @Test
    void skeletonStoresPoses() {
        AnimSkeleton skeleton = new AnimSkeleton(4);
        assertEquals(4, skeleton.size());
        // 初期値は位置 0・回転は単位四元数。
        assertArrayEquals(new float[] {0f, 0f, 0f}, skeleton.position(0));
        assertArrayEquals(new float[] {0f, 0f, 0f, 1f}, skeleton.rotation(2));

        skeleton.setBone(1, 1f, 2f, 3f, 0f, 0f, 0f.5f > 0 ? 0.5f : 0f, 0.5f);
        assertArrayEquals(new float[] {1f, 2f, 3f}, skeleton.position(1));
        assertArrayEquals(new float[] {0f, 0f, 0.5f, 0.5f}, skeleton.rotation(1));

        skeleton.clear();
        assertArrayEquals(new float[] {0f, 0f, 0f}, skeleton.position(1));
        assertArrayEquals(new float[] {0f, 0f, 0f, 1f}, skeleton.rotation(1));
    }

    @Test
    void skeletonRejectsBadIndices() {
        assertThrows(IllegalArgumentException.class, () -> new AnimSkeleton(0));
        assertThrows(IllegalArgumentException.class, () -> new AnimSkeleton(AnimSkeleton.MAX_BONES + 1));
        AnimSkeleton skeleton = new AnimSkeleton(2);
        assertThrows(IndexOutOfBoundsException.class, () -> skeleton.position(2));
        assertThrows(IndexOutOfBoundsException.class, () -> skeleton.setPosition(-1, 0f, 0f, 0f));
    }

    @Test
    void bindingMapsSlots() {
        SkeletonBinding binding = new SkeletonBinding();
        assertFalse(binding.isBound(BoneSlot.HEAD));
        assertEquals(-1, binding.indexOf(BoneSlot.HEAD));

        binding.bind(BoneSlot.HEAD, 3).bind(BoneSlot.HIPS, 0);
        assertTrue(binding.isBound(BoneSlot.HEAD));
        assertEquals(3, binding.indexOf(BoneSlot.HEAD));
        assertTrue(binding.fits(4));
        assertFalse(binding.fits(3));

        binding.unbind(BoneSlot.HEAD);
        assertFalse(binding.isBound(BoneSlot.HEAD));
    }

    @Test
    void bindingRejectsOutOfRange() {
        SkeletonBinding binding = new SkeletonBinding();
        assertThrows(IllegalArgumentException.class, () -> binding.bind(BoneSlot.HEAD, AnimSkeleton.MAX_BONES));
        assertThrows(IllegalArgumentException.class, () -> binding.bind(BoneSlot.HEAD, -2));
    }

    @Test
    void bindingReadsThroughToSkeleton() {
        AnimSkeleton skeleton = new AnimSkeleton(8);
        skeleton.setBone(2, 0f, 1.6f, 0f, 0f, 0f, 0f, 1f);
        SkeletonBinding binding = new SkeletonBinding().bind(BoneSlot.HEAD, 2);

        assertArrayEquals(new float[] {0f, 1.6f, 0f}, binding.position(skeleton, BoneSlot.HEAD));
        assertArrayEquals(new float[] {0f, 0f, 0f, 1f}, binding.rotation(skeleton, BoneSlot.HEAD));
        // 未割り当ては null。
        assertNull(binding.position(skeleton, BoneSlot.NECK));
        assertNull(binding.rotation(skeleton, BoneSlot.LEFT_HAND));
    }
}
