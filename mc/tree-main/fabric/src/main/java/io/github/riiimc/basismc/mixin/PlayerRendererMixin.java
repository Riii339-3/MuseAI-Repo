//? if <26.1 {
package io.github.riiimc.basismc.mixin;

import io.github.riiimc.basismc.client.ModelHolder;
import io.github.riiimc.basismc.client.SplitHumanoidMesh;
import io.github.riiimc.basismc.client.SplitPlayerModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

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

    /**
     * アバター表示のときだけ、登録したテクスチャへ差し替える（Phase 3）。
     * 未準備・`split`/`vanilla` モードでは何もしない（＝バニラのスキンのまま）。
     */
    @Inject(method = "getTextureLocation", at = @At("HEAD"), cancellable = true)
    private void basismc$avatarTexture(AbstractClientPlayer player,
            CallbackInfoReturnable<net.minecraft.resources.ResourceLocation> cir) {
        if (io.github.riiimc.basismc.client.ClientSettings.displayMode()
                != io.github.riiimc.basismc.avatar.AvatarDisplayMode.AVATAR) {
            return;
        }
        var id = io.github.riiimc.basismc.client.AvatarTextures.current();
        if (id != null) {
            cir.setReturnValue(id);
        }
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void basismc$swapModel(EntityRendererProvider.Context context, boolean slim,
            CallbackInfo ci) {
        var mode = io.github.riiimc.basismc.client.ClientSettings.displayMode();
        if (mode == io.github.riiimc.basismc.avatar.AvatarDisplayMode.VANILLA) {
            // 何もしない = 完全にバニラのモデル。
            return;
        }
        var root = SplitHumanoidMesh.definition().bakeRoot();
        var split = new SplitPlayerModel(root, slim);
        // model の差し替えは宣言クラス側のミックスイン経由（PlayerRenderer への @Shadow では見つからない）。
        ((ModelHolder<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>) (Object) this)
                .basismc$setModel(split);
        if (!announced) {
            announced = true;
            LOGGER.info("BasisMC のモデルを適用しました（モード={}, 部位数={}）",
                    mode.key(), split.partCount());
        }
    }
}
//?}
