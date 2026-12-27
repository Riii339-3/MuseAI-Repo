//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.anim.AnimSkeleton;
import io.github.riiimc.basismc.anim.BoneSlot;
import net.minecraft.client.model.geom.ModelPart;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 描画経路の自己診断（U-17 / P2-5 / Phase 2.7）。
 *
 * <p>起動時に 1 度だけ分割メッシュを焼いて組み立て、骨格の回転が部位へ入ることを確かめてログに出す。
 * プレイヤーを描かない起動試験でも「描画の入口が壊れていない」ことを CI が検査できる。
 */
public final class SplitMeshSelfTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");

    private SplitMeshSelfTest() {
    }

    /** 診断を実行する（例外は投げない）。 */
    public static void run() {
        try {
            ModelPart root = SplitHumanoidMesh.definition().bakeRoot();
            SplitPlayerModel model = new SplitPlayerModel(root, false);

            // 前腕に 90 度（Z 軸）を入れて、反映を確かめる。
            float s = (float) Math.sin(Math.PI / 4.0);
            float c = (float) Math.cos(Math.PI / 4.0);
            AnimSkeleton skeleton = new AnimSkeleton(SplitModelPose.BONE_COUNT);
            skeleton.setBone(4, 0f, 0f, 0f, 0f, 0f, s, c);   // LEFT_FOREARM
            skeleton.setBone(6, 0f, 0f, 0f, 0f, 0f, s, c);   // RIGHT_FOREARM
            SplitModelPose.applyIkOutput(skeleton, model);

            ModelPart left = model.part(BoneSlot.LEFT_FOREARM);
            ModelPart right = model.part(BoneSlot.RIGHT_FOREARM);
            float leftZ = left == null ? Float.NaN : left.zRot;
            float rightZ = right == null ? Float.NaN : right.zRot;
            boolean ok = left != null && right != null
                    && Math.abs(leftZ - (float) (Math.PI / 2.0)) < 1e-3f
                    && Math.abs(rightZ - (float) (Math.PI / 2.0)) < 1e-3f;
            if (ok) {
                LOGGER.info("BasisMC 描画の自己診断: OK（部位数={}, 前腕 zRot={}）",
                        model.partCount(), String.format("%.3f", leftZ));
            } else {
                LOGGER.error("BasisMC 描画の自己診断: NG（部位数={}, 左={}, 右={}）",
                        model.partCount(), leftZ, rightZ);
            }
        } catch (Throwable t) {
            LOGGER.error("BasisMC 描画の自己診断に失敗しました: {}: {}",
                    t.getClass().getName(), t.getMessage());
        }
    }
}
//?}
