package io.github.riiimc.basismc.mixin;

import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** プレイヤーの描画に割り込む入口（1.20.1）。いまは配線確認のみ。 */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void basismc$afterInit(CallbackInfo ci) {
        // 何もしない（Mixin の配線確認用）。
    }
}
