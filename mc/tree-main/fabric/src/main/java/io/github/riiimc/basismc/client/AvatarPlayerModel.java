//? if <26.1 {
package io.github.riiimc.basismc.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.riiimc.basismc.avatar.AvatarDisplayMode;
import io.github.riiimc.basismc.avatar.RenderMesh;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;

/**
 * プレイヤーの描画を切り替えるモデル（要件 3.10〜3.12）。
 *
 * <p>表示モードと読み込み状態で描くものを選ぶ（毎フレーム、再起動なし）:
 * <ul>
 *   <li>`vanilla`: 元のバニラモデルをそのまま描く</li>
 *   <li>`avatar` かつ読み込み済み: バニラの形は<b>描かず</b>、GLB のメッシュだけを描く</li>
 *   <li>それ以外（`split`、または `avatar` の読込中・失敗）: 分割モデル（バニラと同じ形）</li>
 * </ul>
 * メッシュは頂点配列をそのまま流す（読み込み時に作った配列を、毎フレームのアロケーション無しで書く）。
 */
@Environment(EnvType.CLIENT)
public final class AvatarPlayerModel extends SplitPlayerModel {

    private final PlayerModel<AbstractClientPlayer> vanilla;

    /**
     * @param root    分割モデルの部位（分割・読込中の表示に使う）
     * @param vanilla 元のバニラモデル（`vanilla` モードで使う。姿勢も一緒に更新する）
     */
    public AvatarPlayerModel(ModelPart root, boolean slim, PlayerModel<AbstractClientPlayer> vanilla) {
        super(root, slim);
        this.vanilla = vanilla;
    }

    @Override
    public void setupAnim(AbstractClientPlayer entity, float limbSwing, float limbSwingAmount,
            float ageInTicks, float netHeadYaw, float headPitch) {
        super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
        vanilla.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
    }

    @Override
    public void renderToBuffer(PoseStack poseStack, VertexConsumer buffer, int light, int overlay, int color) {
        AvatarDisplayMode mode = ClientSettings.displayMode();
        if (mode == AvatarDisplayMode.VANILLA) {
            vanilla.renderToBuffer(poseStack, buffer, light, overlay, color);
            return;
        }
        if (mode == AvatarDisplayMode.AVATAR) {
            RenderMesh mesh = AvatarRuntime.mesh();
            if (mesh != null) {
                emit(mesh, poseStack.last(), buffer, light, overlay, color);
                return;
            }
        }
        super.renderToBuffer(poseStack, buffer, light, overlay, color);
    }

    /** 頂点を書く（三角形の順に、法線・UV・ライトを付ける）。 */
    static void emit(RenderMesh mesh, PoseStack.Pose pose, VertexConsumer out, int light, int overlay,
            int color) {
        float[] p = mesh.positions();
        float[] n = mesh.normals();
        float[] uv = mesh.uvs();
        int[] idx = mesh.indices();
        for (int i = 0; i < idx.length; i++) {
            int v = idx[i];
            int o3 = 3 * v;
            int o2 = 2 * v;
            out.addVertex(pose, p[o3], p[o3 + 1], p[o3 + 2])
                    .setColor(color)
                    .setUv(uv[o2], uv[o2 + 1])
                    .setOverlay(overlay)
                    .setLight(light)
                    .setNormal(pose, n[o3], n[o3 + 1], n[o3 + 2]);
        }
    }
}
//?}
