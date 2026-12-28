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

    /** アバター記述から部位を組めるかを確かめる（Phase 3 / P3-5）。 */
    static void runAvatar() {
        try {
            var rigResult = io.github.riiimc.basismc.avatar.AvatarRig.of(java.util.List.of(
                    new io.github.riiimc.basismc.avatar.AvatarRig.Bone("Hips", -1, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
                    new io.github.riiimc.basismc.avatar.AvatarRig.Bone("Chest", 0, 0f, 0.2f, 0f, 0f, 0f, 0f, 1f),
                    new io.github.riiimc.basismc.avatar.AvatarRig.Bone("Head", 1, 0f, 0.25f, 0f, 0f, 0f, 0f, 1f)));
            if (!rigResult.ok()) {
                LOGGER.error("BasisMC アバター描画の自己診断: NG（骨格を作れません: {}）", rigResult.code());
                return;
            }
            var rig = rigResult.rig();
            var modelResult = io.github.riiimc.basismc.avatar.AvatarModel.of(rig, java.util.List.of(
                    new io.github.riiimc.basismc.avatar.AvatarModel.Box(0, -4f, 0f, -2f, 8f, 12f, 4f, 16, 16, 0),
                    new io.github.riiimc.basismc.avatar.AvatarModel.Box(2, -4f, -8f, -4f, 8f, 8f, 8f, 0, 0, 0)),
                    java.util.List.of(new io.github.riiimc.basismc.avatar.AvatarModel.TextureRef("skin.png", 64, 64)));
            if (!modelResult.ok()) {
                LOGGER.error("BasisMC アバター描画の自己診断: NG（モデルを作れません: {}）", modelResult.code());
                return;
            }
            net.minecraft.client.model.geom.ModelPart root = AvatarMeshBuilder.bake(
                    rig, modelResult.model(), 64, 64);
            if (root == null) {
                LOGGER.error("BasisMC アバター描画の自己診断: NG（部位を焼けません）");
                return;
            }
            LOGGER.info("BasisMC アバター描画の自己診断: OK（骨={}, 箱={}）",
                    rig.boneCount(), modelResult.model().boxes().size());
        } catch (Throwable error) {
            LOGGER.error("BasisMC アバター描画の自己診断に失敗しました: {}: {}",
                    error.getClass().getName(), error.getMessage());
        }
    }

    /** デバッグ入力から目標が変わることを確かめる（Phase 3 / P3-7）。 */
    static void runInput() {
        try {
            io.github.riiimc.basismc.anim.IkTargets first = io.github.riiimc.basismc.anim.DebugTargets.hands(0);
            io.github.riiimc.basismc.anim.IkTargets second = io.github.riiimc.basismc.anim.DebugTargets.hands(
                    io.github.riiimc.basismc.anim.DebugTargets.oppositePhase(0));
            float firstLeft = first.leftHand()[0];
            float secondLeft = second.leftHand()[0];
            if (!first.hasHands() || !second.hasHands()) {
                LOGGER.error("BasisMC 入力の自己診断: NG（目標がありません）");
                return;
            }
            if (Math.abs(firstLeft - secondLeft) < 1e-3f) {
                LOGGER.error("BasisMC 入力の自己診断: NG（半周しても目標が変わりません: {}）", firstLeft);
                return;
            }
            LOGGER.info("BasisMC 入力の自己診断: OK（左手 x={} → {}, 右手 x={} → {}）",
                    String.format("%.3f", firstLeft), String.format("%.3f", secondLeft),
                    String.format("%.3f", first.rightHand()[0]),
                    String.format("%.3f", second.rightHand()[0]));
        } catch (Throwable error) {
            LOGGER.error("BasisMC 入力の自己診断に失敗しました: {}: {}",
                    error.getClass().getName(), error.getMessage());
        }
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
            skeleton.setBone(io.github.riiimc.basismc.anim.HumanoidRest.binding()
                    .indexOf(BoneSlot.RIGHT_FOREARM), 0f, 0f, 0f, 0f, 0f, s, c);   // RIGHT_FOREARM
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
            runAvatar();
            runInput();
            LOGGER.info("BasisMC 表示モード: {}", ClientSettings.displayMode().key());
            runBeeGlb();
            runTexture();
        } catch (Throwable t) {
            LOGGER.error("BasisMC 描画の自己診断に失敗しました: {}: {}",
                    t.getClass().getName(), t.getMessage());
        }
    }

    /** 最小の GLB を解析して描画用メッシュにできるか確かめる（Phase 3 / BEE から描く入口）。 */
    static void runBeeGlb() {
        try {
            // 頂点 3 個だけの最小 GLB（位置のみ・インデックスなし）。
            byte[] glb = java.util.Base64.getDecoder().decode(
                    "Z2xURgIAAAAsAQAA7AAAAEpTT057ImFzc2V0Ijp7InZlcnNpb24iOiIyLjAifSwibWVzaGVzIjpbeyJwcmltaXRpdmVzIjpbeyJhdHRyaWJ1dGVzIjp7IlBPU0lUSU9OIjowfX1dfV0sImJ1ZmZlcnMiOlt7ImJ5dGVMZW5ndGgiOjM2fV0sImJ1ZmZlclZpZXdzIjpbeyJidWZmZXIiOjAsImJ5dGVMZW5ndGgiOjM2fV0sImFjY2Vzc29ycyI6W3siYnVmZmVyVmlldyI6MCwiY29tcG9uZW50VHlwZSI6NTEyNiwiY291bnQiOjMsInR5cGUiOiJWRUMzIn1dfSQAAABCSU4AAAAAAAAAAAAAAAAAAAAAAAAAgD8AAAAAAACAPwAAAAAAAAAA");
            var result = io.github.riiimc.basismc.glb.GlbParser.parse(glb);
            if (!result.ok() || result.model() == null) {
                LOGGER.error("BasisMC BEE描画の自己診断: NG（コード={}）", result.code());
                return;
            }
            var mesh = BeeAvatarMesh.fromGlb(result.model(), false);
            if (mesh.triangleCount() == 1) {
                LOGGER.info("BasisMC BEE描画の自己診断: OK（三角形={}）", mesh.triangleCount());
            } else {
                LOGGER.error("BasisMC BEE描画の自己診断: NG（三角形={}）", mesh.triangleCount());
            }
        } catch (Throwable error) {
            LOGGER.error("BasisMC BEE描画の自己診断に失敗しました: {}: {}",
                    error.getClass().getName(), error.getMessage());
        }
    }

    /** アバターのテクスチャを実行時に登録できるかを確かめる（Phase 3）。 */
    static void runTexture() {
        try {
            var id = DynamicAvatarTexture.registerBlank("selftest", 64, 64, 0xFFFFFFFF);
            if (id == null) {
                LOGGER.error("BasisMC テクスチャの自己診断: NG（登録できません）");
                return;
            }
            LOGGER.info("BasisMC テクスチャの自己診断: OK（id={}）", id);
        } catch (Throwable error) {
            LOGGER.error("BasisMC テクスチャの自己診断に失敗しました: {}: {}",
                    error.getClass().getName(), error.getMessage());
        }
    }
}
//?}
