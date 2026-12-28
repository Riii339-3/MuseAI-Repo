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

    private static boolean textureDone;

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
            runBeeGlb();
            LOGGER.info("BasisMC 表示モード: {}", ClientSettings.displayMode().key());
            runDrive();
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

    /** 毎フレーム駆動が「落ちずに回る」ことを確かめる（Phase 3 / 入力の実配線）。 */
    static void runDrive() {
        try {
            var loop = io.github.riiimc.basismc.fabric.BasisMCFabricClient.loop();
            loop.setTargets(io.github.riiimc.basismc.anim.DebugTargets.hands(0));
            for (int i = 0; i < 3; i++) {
                loop.tick(System.nanoTime());
            }
            var state = loop.state();
            // ネイティブが読めるなら RUNNING を必須にする（読めない環境では休止も正常）。
            boolean nativeAvailable = io.github.riiimc.basismc.nativebridge.NativeBridge.tryLoad();
            boolean acceptable = state == io.github.riiimc.basismc.anim.ClientAnimLoop.State.RUNNING
                    || (!nativeAvailable
                        && state == io.github.riiimc.basismc.anim.ClientAnimLoop.State.NATIVE_UNAVAILABLE);
            if (!acceptable) {
                LOGGER.error("BasisMC 駆動の自己診断: NG（状態={}, 原因={}）", state,
                        loop.failure() == null ? "なし" : loop.failure().getClass().getSimpleName());
                return;
            }
            LOGGER.info("BasisMC 駆動の自己診断: OK（状態={}, 目標={}, dt={}ms）", state,
                    loop.hasTargets() ? "あり" : "なし",
                    String.format("%.2f", loop.lastDeltaSeconds() * 1000.0));
        } catch (Throwable error) {
            LOGGER.error("BasisMC 駆動の自己診断に失敗しました: {}: {}",
                    error.getClass().getName(), error.getMessage());
        }
    }

    private static String fmt(float value) {
        return Float.isNaN(value) ? "NaN" : String.format("%.3f", value);
    }

    /**
     * 求解の出力が部位へ入るかを確かめる（Phase 3 / 描画への反映）。
     *
     * <p>実際のプレイヤーを描かない起動試験でも、`ClientAnimLoop.output()` →
     * `SplitModelPose.applyIkOutput` の経路が通ることを数値で残す。
     */
    static void runReflect() {
        try {
            var loop = io.github.riiimc.basismc.fabric.BasisMCFabricClient.loop();
            if (!loop.isRunning() || loop.output() == null) {
                LOGGER.info("BasisMC 反映の自己診断: 休止（状態={}）", loop.state());
                return;
            }
            ModelPart root = SplitHumanoidMesh.definition().bakeRoot();
            SplitPlayerModel model = new SplitPlayerModel(root, false);
            SplitModelPose.applyIkOutput(loop.output(), model);
            ModelPart left = model.part(BoneSlot.LEFT_FOREARM);
            ModelPart right = model.part(BoneSlot.RIGHT_FOREARM);
            LOGGER.info("BasisMC 反映の自己診断: 左(x={},y={},z={}) 右(x={},y={},z={})（部位数={}）",
                    fmt(left == null ? Float.NaN : left.xRot), fmt(left == null ? Float.NaN : left.yRot),
                    fmt(left == null ? Float.NaN : left.zRot),
                    fmt(right == null ? Float.NaN : right.xRot), fmt(right == null ? Float.NaN : right.yRot),
                    fmt(right == null ? Float.NaN : right.zRot),
                    model.partCount());
        } catch (Throwable error) {
            LOGGER.error("BasisMC 反映の自己診断に失敗しました: {}: {}",
                    error.getClass().getName(), error.getMessage());
        }
    }

    /**
     * GL 依存の診断（テクスチャ・画像・反映）は、ワールドも画面も無い起動直後には正しく測れない。
     * 20 tick 待ってから 1 度だけ実行する。
     */
    public static void runTextureOnce() {
        if (textureDone) {
            return;
        }
        if (++ticksSeen < DEFERRED_TICKS) {
            return;
        }
        textureDone = true;
        runTexture();
        runImage();
        runReflect();
    }

    /** 遅延診断までの tick 数（20 tick = 約 1 秒）。 */
    private static final int DEFERRED_TICKS = 20;
    private static int ticksSeen;

    /** アバターのテクスチャを実行時に登録できるかを確かめる（Phase 3）。 */
    static void runTexture() {
        try {
            var id = DynamicAvatarTexture.registerBlank("selftest", 64, 64, 0xFFFFFFFF);
            if (id == null) {
                LOGGER.error("BasisMC テクスチャの自己診断: NG（登録できません）");
                return;
            }
            AvatarTextures.ensure();
            LOGGER.info("BasisMC テクスチャの自己診断: OK（id={}, アバター={}）", id, AvatarTextures.current());
        } catch (Throwable error) {
            LOGGER.error("BasisMC テクスチャの自己診断に失敗しました: {}: {}",
                    error.getClass().getName(), error.getMessage());
        }
    }

    /** BEE 内の画像を実際に展開して登録できるかを確かめる（Phase 3）。 */
    static void runImage() {
        try {
            java.awt.image.BufferedImage buffered =
                    new java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < 64; y++) {
                for (int x = 0; x < 64; x++) {
                    buffered.setRGB(x, y, (x < 32) ? 0xFFFF0000 : 0xFF0000FF);
                }
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            if (!javax.imageio.ImageIO.write(buffered, "png", out)) {
                LOGGER.error("BasisMC 画像の自己診断: NG（試験用の PNG を作れません）");
                return;
            }
            byte[] png = out.toByteArray();
            var info = io.github.riiimc.basismc.bee.BeeImage.inspect(png);
            var id = AvatarTextures.setFromBytes(png, "selftest-image");
            if (!info.ok() || id == null) {
                LOGGER.error("BasisMC 画像の自己診断: NG（寸法={}, id={}）", info.code(), id);
                return;
            }
            LOGGER.info("BasisMC 画像の自己診断: OK（寸法={}x{}, バイト={}, id={}）",
                    info.width(), info.height(), png.length, id);
        } catch (Throwable error) {
            LOGGER.error("BasisMC 画像の自己診断に失敗しました: {}: {}",
                    error.getClass().getName(), error.getMessage());
        }
    }
}
//?}
