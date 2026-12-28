//? if <26.1 {
package io.github.riiimc.basismc.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import io.github.riiimc.basismc.client.BeeAvatarMesh;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 読み込んだ BEE の GLB をローカルプレイヤーに描く入口。
 *
 * <p>描画の先頭で差し替え、バニラのモデル描画は行わない。姿勢は体の向きだけを合わせる
 * （寝ている・泳いでいる・鞘で飛んでいる場合はバニラに譲る）。スキニングは未適用のため、
 * メッシュはバインドポーズのまま剛体として付く。
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityBeeMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private <T extends LivingEntity> void basismc$beeAvatar(T entity, float entityYaw,
            float partialTicks, PoseStack poseStack, MultiBufferSource bufferSource,
            int packedLight, CallbackInfo ci) {
        if (!(entity instanceof AbstractClientPlayer) || !BeeAvatarMesh.isActive()) {
            return;
        }
        if (Minecraft.getInstance().player != entity || entity.isSleeping()
                || entity.isFallFlying() || entity.isSwimming()) {
            return;
        }
        float bodyYaw = Mth.rotLerp(partialTicks, entity.yBodyRotO, entity.yBodyRot);
        poseStack.pushPose();
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - bodyYaw));
        float scale = entity.getScale();
        if (scale != 1.0F) {
            poseStack.scale(scale, scale, scale);
        }
        BeeAvatarMesh.renderCurrent(poseStack, bufferSource, packedLight);
        poseStack.popPose();
        ci.cancel();
    }
}
//?}
