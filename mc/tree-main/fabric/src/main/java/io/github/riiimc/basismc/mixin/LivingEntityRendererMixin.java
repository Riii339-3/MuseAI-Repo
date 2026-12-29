//? if <26.1 {
package io.github.riiimc.basismc.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.riiimc.basismc.avatar.AvatarDisplayMode;
import io.github.riiimc.basismc.client.AvatarRuntime;
import io.github.riiimc.basismc.client.ClientSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * アバターの読込中・失敗時に、頭の上へ小さく状態の文字（「読み込み中」「失敗」）を出す。
 *
 * <p>形はバニラのまま（{@link io.github.riiimc.basismc.client.AvatarPlayerModel} が分割モデルを描く）。
 * 文字は `render` の末尾で、エンティティの原点（足元）を基準に描く。読込完了後・アバター以外のモードでは何も描かない。
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {

    @Inject(method = "render", at = @At("RETURN"))
    private void basismc$avatarLabel(LivingEntity entity, float yaw, float partialTick, PoseStack poseStack,
            MultiBufferSource buffer, int light, CallbackInfo ci) {
        if (!((Object) this instanceof PlayerRenderer) || !(entity instanceof AbstractClientPlayer)) {
            return;
        }
        if (ClientSettings.displayMode() != AvatarDisplayMode.AVATAR) {
            return;
        }
        Component label = switch (AvatarRuntime.state()) {
            case LOADING -> Component.translatable("screen.basismc.label.loading");
            case FAILED -> Component.translatable("screen.basismc.label.failed");
            default -> null;
        };
        if (label == null) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        poseStack.pushPose();
        poseStack.translate(0.0, entity.getBbHeight() + 0.5, 0.0);
        poseStack.mulPose(Minecraft.getInstance().getEntityRenderDispatcher().cameraOrientation());
        poseStack.scale(-0.025f, -0.025f, 0.025f);
        float x = -font.width(label) / 2f;
        font.drawInBatch(label, x, 0f, 0xFFFFFFFF, false, poseStack.last().pose(), buffer,
                Font.DisplayMode.NORMAL, 0, light);
        poseStack.popPose();
    }
}
//?}
