package io.github.riiimc.basismc.mixin;

import io.github.riiimc.basismc.client.SplitHumanoidMesh;
import io.github.riiimc.basismc.client.SplitPlayerModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Final;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * プレイヤーのモデルを分割版へ差し替える入口（1.20.1・U-17 / P2-5 / Phase 2.7）。
 *
 * <p>`LivingEntityRenderer` の `model` を、`SplitHumanoidMesh` から焼いた分割モデルへ置き換える。
 * 焼いた部位は `SplitPlayerModel.part(BoneSlot)` で取れる。
 */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");
    private static boolean announced;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void basismc$swapModel(EntityRendererProvider.Context context, boolean slim,
            CallbackInfo ci) {
        var root = SplitHumanoidMesh.definition().bakeRoot();
        var split = new SplitPlayerModel(root, slim);
        // model の差し替えは宣言クラス側のミックスイン経由（PlayerRenderer への @Shadow では見つからない）。
        ((ModelHolder<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>) (Object) this)
                .basismc$setModel(split);
        if (!announced) {
            announced = true;
            LOGGER.info("BasisMC の分割モデルを適用しました（部位数={}）", split.partCount());
        }
    }
}
