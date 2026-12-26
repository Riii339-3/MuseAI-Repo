package io.github.riiimc.basismc.anim;

/**
 * 1 体分のワールド姿勢（U-17 / P2-5）。Minecraft に依存しない。
 *
 * <p>位置は 3 要素、回転は 4 要素（`x, y, z, w`）の配列で持つ。JNI 側の区画と同じ並びなので、
 * そのまま rig に書き込める。
 */
public final class AnimSkeleton {

    /** 1 体で扱える最大ボーン数。 */
    public static final int MAX_BONES = 64;

    private final float[] positions;
    private final float[] rotations;
    private final int bones;

    /** `bones` 本の骨格を作る（値は 0）。 */
    public AnimSkeleton(int bones) {
        if (bones < 1 || bones > MAX_BONES) {
            throw new IllegalArgumentException("ボーン数が範囲外です。");
        }
        this.bones = bones;
        this.positions = new float[bones * 3];
        this.rotations = new float[bones * 4];
        for (int i = 0; i < bones; i++) {
            this.rotations[i * 4 + 3] = 1f;
        }
    }

    /** ボーン数。 */
    public int size() {
        return bones;
    }

    /** 位置を書く。 */
    public void setPosition(int bone, float x, float y, float z) {
        checkBone(bone);
        int base = bone * 3;
        positions[base] = x;
        positions[base + 1] = y;
        positions[base + 2] = z;
    }

    /** 回転を書く（`x, y, z, w`）。 */
    public void setRotation(int bone, float x, float y, float z, float w) {
        checkBone(bone);
        int base = bone * 4;
        rotations[base] = x;
        rotations[base + 1] = y;
        rotations[base + 2] = z;
        rotations[base + 3] = w;
    }

    /** 位置と回転をまとめて書く。 */
    public void setBone(int bone, float x, float y, float z, float qx, float qy, float qz, float qw) {
        setPosition(bone, x, y, z);
        setRotation(bone, qx, qy, qz, qw);
    }

    /** 位置の写し。 */
    public float[] position(int bone) {
        checkBone(bone);
        int base = bone * 3;
        return new float[] {positions[base], positions[base + 1], positions[base + 2]};
    }

    /** 回転の写し。 */
    public float[] rotation(int bone) {
        checkBone(bone);
        int base = bone * 4;
        return new float[] {rotations[base], rotations[base + 1], rotations[base + 2], rotations[base + 3]};
    }

    /** すべての位置を 0、回転を単位四元数に戻す。 */
    public void clear() {
        for (int i = 0; i < positions.length; i++) {
            positions[i] = 0f;
        }
        for (int i = 0; i < rotations.length; i++) {
            rotations[i] = 0f;
        }
        for (int i = 0; i < bones; i++) {
            rotations[i * 4 + 3] = 1f;
        }
    }

    /** 内部配列（読み取り専用のつもりで使う）。 */
    float[] rawPositions() {
        return positions;
    }

    /** 内部配列（読み取り専用のつもりで使う）。 */
    float[] rawRotations() {
        return rotations;
    }

    private void checkBone(int bone) {
        if (bone < 0 || bone >= bones) {
            throw new IndexOutOfBoundsException("ボーンの添字が範囲外です。");
        }
    }
}
