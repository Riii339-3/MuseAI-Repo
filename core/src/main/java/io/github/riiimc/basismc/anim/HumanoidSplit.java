package io.github.riiimc.basismc.anim;

import java.util.List;

/**
 * バニラの人の形（`PlayerModel`）を 2 ボーン IK 用に分割する表（U-17 / P2-5 / Phase 2.7）。
 *
 * <p>数値は Mojang のマッピングでの {@code PlayerModel} の既定値（1.20.1 系で共通の箱の並び）。
 * ここに数字を集めておき、各バージョンのクライアント層は<b>この表から `ModelPart` を作るだけ</b>にする。
 *
 * <p>バニラの部位名は {@code head} / {@code body} / {@code right_arm} / {@code left_arm} /
 * {@code right_leg} / {@code left_leg}。分割後は
 * {@code body → hips + chest}、{@code ◎_arm → ◎_upper_arm + ◎_forearm}、
 * {@code ◎_leg → ◎_thigh + ◎_shin}。
 */
public final class HumanoidSplit {

    /** 腕を上腕と前腕に割る位置（12 のうち 6）。 */
    public static final float ARM_FRACTION = 0.5f;
    /** 脚を腿とすねに割る位置。 */
    public static final float LEG_FRACTION = 0.5f;
    /** 胴を骨盤と胸に割る位置（腰）。 */
    public static final float BODY_FRACTION = 0.5f;

    /**
     * 分割 1 件。
     *
     * @param partName   元の部位名
     * @param upperSlot  上側の役割
     * @param lowerSlot  下側の役割
     * @param upper      上側の子部位
     * @param lower      下側の子部位（親は元の部位ではなく上側）
     */
    public record Split(String partName, BoneSlot upperSlot, BoneSlot lowerSlot,
            PartSplit.ChildPart upper, PartSplit.ChildPart lower) {
    }

    private HumanoidSplit() {
    }

    /** 1.20.1 系の `PlayerModel` の分割表。 */
    public static List<Split> vanilla() {
        return List.of(
                body(),
                arm("right_arm", -5f, BoneSlot.RIGHT_UPPER_ARM, BoneSlot.RIGHT_FOREARM, 40f, 16f),
                arm("left_arm", 5f, BoneSlot.LEFT_UPPER_ARM, BoneSlot.LEFT_FOREARM, 32f, 48f),
                leg("right_leg", -1.9f, BoneSlot.RIGHT_UPPER_LEG, BoneSlot.RIGHT_LOWER_LEG, 0f, 16f),
                leg("left_leg", 1.9f, BoneSlot.LEFT_UPPER_LEG, BoneSlot.LEFT_LOWER_LEG, 16f, 48f));
    }

    /** 胴（`body`: ピボット 0,0,0 / 箱 -4,0,-2 / 8×12×4）。 */
    private static Split body() {
        PartSplit.ChildPart[] parts = PartSplit.splitVertical(
                0f, 0f, 0f, -4f, 0f, -2f, 8f, 12f, 4f, 16f, 16f, BODY_FRACTION);
        return new Split("body", BoneSlot.CHEST, BoneSlot.HIPS, parts[0], parts[1]);
    }

    /** 腕（ピボット ±5,2,0 / 箱 -3 or -1,-2,-2 / 4×12×4）。 */
    private static Split arm(String name, float pivotX, BoneSlot upper, BoneSlot lower, float u,
            float v) {
        float offsetX = pivotX < 0f ? -3f : -1f;
        PartSplit.ChildPart[] parts = PartSplit.splitVertical(
                pivotX, 2f, 0f, offsetX, -2f, -2f, 4f, 12f, 4f, u, v, ARM_FRACTION);
        return new Split(name, upper, lower, parts[0], parts[1]);
    }

    /** 脚（ピボット ±1.9,12,0 / 箱 -2,0,-2 / 4×12×4）。 */
    private static Split leg(String name, float pivotX, BoneSlot upper, BoneSlot lower,
            float u, float v) {
        PartSplit.ChildPart[] parts = PartSplit.splitVertical(
                pivotX, 12f, 0f, -2f, 0f, -2f, 4f, 12f, 4f, u, v, LEG_FRACTION);
        return new Split(name, upper, lower, parts[0], parts[1]);
    }
}
