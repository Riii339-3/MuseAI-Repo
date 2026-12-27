package io.github.riiimc.basismc.anim;

/**
 * IK の目標（U-17 / P2-5）。Minecraft に依存しない。
 *
 * <p>座標はモデル空間（足元が原点、Y 上、メートル）。`weight` が 0 の目標は使わない
 * （バニラの姿勢をそのまま残す）。可変だが 1 フレーム内で使い切る前提。
 */
public final class IkTargets {

    private final float[] headPosition = new float[3];
    private final float[] headRotation = {0f, 0f, 0f, 1f};
    private final float[] leftHand = new float[3];
    private final float[] rightHand = new float[3];
    private final float[] leftFoot = new float[3];
    private final float[] rightFoot = new float[3];
    private float handWeight;
    private float footWeight;

    /** 何も指定しない状態。 */
    public IkTargets clear() {
        handWeight = 0f;
        footWeight = 0f;
        return this;
    }

    /** 手の目標（左手・右手）と重み。 */
    public IkTargets hands(float[] left, float[] right, float weight) {
        requireFinite(left, "左手");
        requireFinite(right, "右手");
        System.arraycopy(left, 0, leftHand, 0, 3);
        System.arraycopy(right, 0, rightHand, 0, 3);
        handWeight = clamp(weight);
        return this;
    }

    /** 足の目標（左足・右足）と重み。 */
    public IkTargets feet(float[] left, float[] right, float weight) {
        requireFinite(left, "左足");
        requireFinite(right, "右足");
        System.arraycopy(left, 0, leftFoot, 0, 3);
        System.arraycopy(right, 0, rightFoot, 0, 3);
        footWeight = clamp(weight);
        return this;
    }

    /** 頭の目標（位置と回転）。 */
    public IkTargets head(float[] position, float[] rotation) {
        requireFinite(position, "頭の位置");
        requireFinite(rotation, "頭の回転");
        if (rotation.length < 4) {
            throw new IllegalArgumentException("頭の回転は四元数（4 要素）で渡してください。");
        }
        System.arraycopy(position, 0, headPosition, 0, 3);
        System.arraycopy(rotation, 0, headRotation, 0, 4);
        return this;
    }

    public boolean hasHands() {
        return handWeight > 0f;
    }

    public boolean hasFeet() {
        return footWeight > 0f;
    }

    public float handWeight() {
        return handWeight;
    }

    public float footWeight() {
        return footWeight;
    }

    public float[] leftHand() {
        return leftHand.clone();
    }

    public float[] rightHand() {
        return rightHand.clone();
    }

    public float[] leftFoot() {
        return leftFoot.clone();
    }

    public float[] rightFoot() {
        return rightFoot.clone();
    }

    public float[] headPosition() {
        return headPosition.clone();
    }

    public float[] headRotation() {
        return headRotation.clone();
    }

    private static float clamp(float weight) {
        if (!Float.isFinite(weight)) {
            throw new IllegalArgumentException("重みが有限ではありません。");
        }
        return Math.max(0f, Math.min(1f, weight));
    }

    private static void requireFinite(float[] value, String name) {
        if (value == null || value.length < 3) {
            throw new IllegalArgumentException(name + "の目標が足りません。");
        }
        for (int i = 0; i < 3; i++) {
            if (!Float.isFinite(value[i])) {
                throw new IllegalArgumentException(name + "の目標が有限ではありません。");
            }
        }
    }
}
