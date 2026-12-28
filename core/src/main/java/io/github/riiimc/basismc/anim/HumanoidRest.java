package io.github.riiimc.basismc.anim;

/**
 * 人型のレスト姿勢と役割の対応（Phase 3 / 描画への反映）。
 *
 * <p>求解の入力になる骨格は<b>全 0 では縮退する</b>（腕の初期姿勢が潰れて右腕が解けない）。
 * ここで左右対称のレスト姿勢と、脊椎＋両腕の対応表を 1 か所にまとめる。
 * 例外は投げない。
 */
public final class HumanoidRest {

    /** 骨格の容量。 */
    public static final int CAPACITY = 16;

    private HumanoidRest() {
    }

    /** 脊椎 3 本（骨盤・胸・頭）＋左右の腕 3 本ずつの対応。 */
    public static SkeletonBinding binding() {
        return new SkeletonBinding()
                .bind(BoneSlot.HIPS, 0)
                .bind(BoneSlot.CHEST, 1)
                .bind(BoneSlot.HEAD, 2)
                .bind(BoneSlot.LEFT_UPPER_ARM, 3)
                .bind(BoneSlot.LEFT_FOREARM, 4)
                .bind(BoneSlot.LEFT_HAND, 5)
                .bind(BoneSlot.RIGHT_UPPER_ARM, 6)
                .bind(BoneSlot.RIGHT_FOREARM, 7)
                .bind(BoneSlot.RIGHT_HAND, 8)
                .bind(BoneSlot.LEFT_UPPER_LEG, 9)
                .bind(BoneSlot.LEFT_LOWER_LEG, 10)
                .bind(BoneSlot.RIGHT_UPPER_LEG, 11)
                .bind(BoneSlot.RIGHT_LOWER_LEG, 12);
    }

    /** レスト姿勢（x は左手が負・右手が正、`SkeletonBinding` の添字に一致）。 */
    public static AnimSkeleton input() {
        AnimSkeleton skeleton = new AnimSkeleton(CAPACITY);
        skeleton.setBone(0, 0f, 1f, 0f, 0f, 0f, 0f, 1f);          // HIPS
        skeleton.setBone(1, 0f, 1.15f, 0f, 0f, 0f, 0f, 1f);       // CHEST
        skeleton.setBone(2, 0f, 1.45f, 0f, 0f, 0f, 0f, 1f);       // HEAD
        // x は左手が正・右手が負（描画側の `OUT_LEFT = +x` に合わせる）。
        skeleton.setBone(3, 0.3f, 1.3f, 0f, 0f, 0f, 0f, 1f);      // LEFT_UPPER_ARM
        skeleton.setBone(4, 0.5f, 1.05f, 0f, 0f, 0f, 0f, 1f);     // LEFT_FOREARM
        skeleton.setBone(5, 0.7f, 0.8f, 0f, 0f, 0f, 0f, 1f);      // LEFT_HAND
        skeleton.setBone(6, -0.3f, 1.3f, 0f, 0f, 0f, 0f, 1f);     // RIGHT_UPPER_ARM
        skeleton.setBone(7, -0.5f, 1.05f, 0f, 0f, 0f, 0f, 1f);    // RIGHT_FOREARM
        skeleton.setBone(8, -0.7f, 0.8f, 0f, 0f, 0f, 0f, 1f);     // RIGHT_HAND
        skeleton.setBone(9, 0.15f, 0.9f, 0f, 0f, 0f, 0f, 1f);     // LEFT_UPPER_LEG
        skeleton.setBone(10, 0.15f, 0.45f, 0f, 0f, 0f, 0f, 1f);   // LEFT_LOWER_LEG
        skeleton.setBone(11, -0.15f, 0.9f, 0f, 0f, 0f, 0f, 1f);   // RIGHT_UPPER_LEG
        skeleton.setBone(12, -0.15f, 0.45f, 0f, 0f, 0f, 0f, 1f);  // RIGHT_LOWER_LEG
        return skeleton;
    }
}
