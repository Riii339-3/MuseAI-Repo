//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.anim.AnimSkeleton;
import io.github.riiimc.basismc.anim.BoneSlot;
import io.github.riiimc.basismc.anim.SkeletonBinding;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.model.geom.ModelPart;

/**
 * 分割モデルと骨格（{@link AnimSkeleton}）の対応（U-17 / P2-5 / Phase 2.7）。
 *
 * <p>`core` の骨格は位置 3・回転 4 の配列。Minecraft の `ModelPart` はオイラー角なので、
 * ここで四元数 → オイラー（XYZ 順）へ直して反映する。位置はピボット固定なので扱わない。
 */
@Environment(EnvType.CLIENT)
public final class SplitModelPose {

    /** 骨格の本数（役割の数に合わせた固定長）。 */
    public static final int BONE_COUNT = 16;

    private SplitModelPose() {
    }

    /** 役割 → 骨格の添字。`SplitPlayerModel.part(BoneSlot)` の並びと一致させる。 */
    public static SkeletonBinding binding() {
        return new SkeletonBinding()
                .bind(BoneSlot.HIPS, 0)
                .bind(BoneSlot.CHEST, 1)
                .bind(BoneSlot.HEAD, 2)
                .bind(BoneSlot.LEFT_UPPER_ARM, 3)
                .bind(BoneSlot.LEFT_FOREARM, 4)
                .bind(BoneSlot.RIGHT_UPPER_ARM, 5)
                .bind(BoneSlot.RIGHT_FOREARM, 6)
                .bind(BoneSlot.LEFT_UPPER_LEG, 7)
                .bind(BoneSlot.LEFT_LOWER_LEG, 8)
                .bind(BoneSlot.RIGHT_UPPER_LEG, 9)
                .bind(BoneSlot.RIGHT_LOWER_LEG, 10);
    }

    /** 骨格の回転を部位へ反映する。腕・脚の IK 出力はここへ流し込む。 */
    public static void apply(AnimSkeleton skeleton, SplitPlayerModel model) {
        applyTo(skeleton, model, BoneSlot.HIPS);
        applyTo(skeleton, model, BoneSlot.CHEST);
        applyTo(skeleton, model, BoneSlot.HEAD);
        applyTo(skeleton, model, BoneSlot.LEFT_UPPER_ARM);
        applyTo(skeleton, model, BoneSlot.LEFT_FOREARM);
        applyTo(skeleton, model, BoneSlot.RIGHT_UPPER_ARM);
        applyTo(skeleton, model, BoneSlot.RIGHT_FOREARM);
        applyTo(skeleton, model, BoneSlot.LEFT_UPPER_LEG);
        applyTo(skeleton, model, BoneSlot.LEFT_LOWER_LEG);
        applyTo(skeleton, model, BoneSlot.RIGHT_UPPER_LEG);
        applyTo(skeleton, model, BoneSlot.RIGHT_LOWER_LEG);
    }

    /**
     * IK が実際に書いた部位（肘＝前腕）だけを当てる。
     *
     * <p>脊椎・腿はバニラの姿勢と重なるので、ここでは触らない（歩行アニメを壊さない）。
     */
    public static void applyIkOutput(AnimSkeleton skeleton, SplitPlayerModel model) {
        applyTo(skeleton, model, BoneSlot.LEFT_FOREARM);
        applyTo(skeleton, model, BoneSlot.RIGHT_FOREARM);
    }

    private static void applyTo(AnimSkeleton skeleton, SplitPlayerModel model, BoneSlot slot) {
        ModelPart part = model.part(slot);
        if (part == null) {
            return;
        }
        int bone = binding().indexOf(slot);
        if (bone < 0) {
            return;
        }
        float[] q = skeleton.rotation(bone);
        part.xRot = eulerX(q[0], q[1], q[2], q[3]);
        part.yRot = eulerY(q[0], q[1], q[2], q[3]);
        part.zRot = eulerZ(q[0], q[1], q[2], q[3]);
    }

    /** 四元数（x,y,z,w）→ X 軸回転。 */
    static float eulerX(float x, float y, float z, float w) {
        return (float) Math.atan2(2.0 * (w * x + y * z), 1.0 - 2.0 * (x * x + y * y));
    }

    /** 四元数 → Y 軸回転。 */
    static float eulerY(float x, float y, float z, float w) {
        double sin = 2.0 * (w * y - z * x);
        return (float) Math.asin(Math.max(-1.0, Math.min(1.0, sin)));
    }

    /** 四元数 → Z 軸回転。 */
    static float eulerZ(float x, float y, float z, float w) {
        return (float) Math.atan2(2.0 * (w * z + x * y), 1.0 - 2.0 * (y * y + z * z));
    }
}
//?}
