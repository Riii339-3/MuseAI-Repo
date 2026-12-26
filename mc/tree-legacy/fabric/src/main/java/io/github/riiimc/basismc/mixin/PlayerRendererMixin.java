package io.github.riiimc.basismc.mixin;

import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * プレイヤーの描画に割り込む入口（1.20.1・U-17 / P2-5 / Phase 2.7）。
 *
 * <p>いまは仕込みだけ（Mixin が実際に効くことの確認）。次に分割したモデルを差し込む。
 */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void basismc$afterInit(CallbackInfo ci) {
        // 何もしない（配線確認用）。
    }
}
