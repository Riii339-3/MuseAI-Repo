package io.github.riiimc.basismc.anim;

/**
 * 骨格の役割（U-17 / P2-5）。Minecraft の骨名に依存しない抽象名。
 *
 * <p>どの実体（`PlayerModel` の部位など）をこの役割に割り当てるかは
 * {@link SkeletonBinding} が持ち、バージョン差はそこだけで吸収する。
 */
public enum BoneSlot {
    /** 骨盤（根元）。 */
    HIPS,
    /** 脊椎の最初のボーン。 */
    SPINE,
    /** 胸。 */
    CHEST,
    /** 胸の上（無いモデルもある）。 */
    UPPER_CHEST,
    /** 首。 */
    NECK,
    /** 頭。 */
    HEAD,
    /** 左肩。 */
    LEFT_SHOULDER,
    /** 左上腕。 */
    LEFT_UPPER_ARM,
    /** 左前腕。 */
    LEFT_FOREARM,
    /** 左手。 */
    LEFT_HAND,
    /** 右肩。 */
    RIGHT_SHOULDER,
    /** 右上腕。 */
    RIGHT_UPPER_ARM,
    /** 右前腕。 */
    RIGHT_FOREARM,
    /** 右手。 */
    RIGHT_HAND,
    /** 左腿（太もも）。 */
    LEFT_UPPER_LEG,
    /** 左下腿（すね）。 */
    LEFT_LOWER_LEG,
    /** 左足。 */
    LEFT_FOOT,
    /** 右腿。 */
    RIGHT_UPPER_LEG,
    /** 右下腿。 */
    RIGHT_LOWER_LEG,
    /** 右足。 */
    RIGHT_FOOT,
}
