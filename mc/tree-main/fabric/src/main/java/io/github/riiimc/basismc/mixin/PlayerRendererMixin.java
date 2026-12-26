package io.github.riiimc.basismc.mixin;

import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * プレイヤーの描画に割り込む入口（U-17 / P2-5 / Phase 2.7）。
 *
 * <p>いまは **仕込みだけ**（Mixin の配線が実際に効くことの確認）。ここに
 * 分割した部位（`HumanoidSplit`）のモデルを差し込む処理を足していく。
 */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void basismc$afterInit(CallbackInfo ci) {
        // 何もしない（Mixin の配線確認用）。
    }
}
