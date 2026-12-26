package io.github.riiimc.basismc.anim;

/**
 * 役割（{@link BoneSlot}）から骨格の添字への対応（U-17 / P2-5）。
 *
 * <p>バージョンごとに違う骨名・部位の差はここだけに閉じ込める。未割り当ては `-1`。
 */
public final class SkeletonBinding {

    private final int[] indexBySlot = new int[BoneSlot.values().length];

    /** 何も割り当てない状態で作る。 */
    public SkeletonBinding() {
        for (int i = 0; i < indexBySlot.length; i++) {
            indexBySlot[i] = -1;
        }
    }

    /** 役割に骨格の添字を割り当てる。 */
    public SkeletonBinding bind(BoneSlot slot, int bone) {
        if (bone < -1 || bone >= AnimSkeleton.MAX_BONES) {
            throw new IllegalArgumentException("ボーンの添字が範囲外です。");
        }
        indexBySlot[slot.ordinal()] = bone;
        return this;
    }

    /** 割り当てを外す。 */
    public SkeletonBinding unbind(BoneSlot slot) {
        indexBySlot[slot.ordinal()] = -1;
        return this;
    }

    /** 割り当てられた添字（未割り当ては `-1`）。 */
    public int indexOf(BoneSlot slot) {
        return indexBySlot[slot.ordinal()];
    }

    /** 割り当てられているか。 */
    public boolean isBound(BoneSlot slot) {
        return indexBySlot[slot.ordinal()] >= 0;
    }

    /** 骨格の本数に収まっているか。 */
    public boolean fits(int bones) {
        for (int index : indexBySlot) {
            if (index >= bones) {
                return false;
            }
        }
        return true;
    }

    /** 位置を引く（未割り当てなら `null`）。 */
    public float[] position(AnimSkeleton skeleton, BoneSlot slot) {
        int index = indexOf(slot);
        return index < 0 ? null : skeleton.position(index);
    }

    /** 回転を引く（未割り当てなら `null`）。 */
    public float[] rotation(AnimSkeleton skeleton, BoneSlot slot) {
        int index = indexOf(slot);
        return index < 0 ? null : skeleton.rotation(index);
    }
}
