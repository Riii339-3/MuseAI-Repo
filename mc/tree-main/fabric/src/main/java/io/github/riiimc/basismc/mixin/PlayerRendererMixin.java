//? if <26.1 {
package io.github.riiimc.basismc.mixin;

import io.github.riiimc.basismc.client.SplitHumanoidMesh;
import io.github.riiimc.basismc.client.AvatarPlayerModel;
import io.github.riiimc.basismc.client.ClientSettings;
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
 * 切り替えは {@link AvatarPlayerModel} が行う。
 */
@Mixin(PlayerRenderer.class)
public abstract class PlayerRendererMixin {

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");
    private static boolean announced;

    /**
     * アバター表示で、メッシュが読み込み済みのときだけ、登録したテクスチャへ差し替える。
     * 読込中・失敗時はバニラのスキンのまま（表示が消えないように）。
     */
    @Inject(method = "getTextureLocation", at = @At("HEAD"), cancellable = true)
    private void basismc$avatarTexture(AbstractClientPlayer player,
            CallbackInfoReturnable<net.minecraft.resources.ResourceLocation> cir) {
        if (io.github.riiimc.basismc.client.ClientSettings.displayMode()
                != io.github.riiimc.basismc.avatar.AvatarDisplayMode.AVATAR) {
            return;
        }
        if (io.github.riiimc.basismc.client.AvatarRuntime.mesh() == null) {
            return;
        }
        var id = io.github.riiimc.basismc.client.AvatarTextures.current();
        if (id != null) {
            cir.setReturnValue(id);
        }
    }

    /**
     * 描画モデルを差し替える。元のバニラモデルは `vanilla` として残し、表示モードごとに描き分ける
     * （切り替えは毎フレーム。再起動は要らない）。
     */
    @Inject(method = "<init>", at = @At("RETURN"))
    private void basismc$swapModel(EntityRendererProvider.Context context, boolean slim,
            CallbackInfo ci) {
        var root = SplitHumanoidMesh.definition().bakeRoot();
        // model は親クラス（LivingEntityRenderer）のフィールド。アクセサ経由で読み書きする。
        var accessor = (LivingEntityRendererAccessor) (Object) this;
        @SuppressWarnings("unchecked")
        PlayerModel<AbstractClientPlayer> vanilla = (PlayerModel<AbstractClientPlayer>) accessor.basismc$getModel();
        accessor.basismc$setModel(new AvatarPlayerModel(root, slim, vanilla));
        if (!announced) {
            announced = true;
            LOGGER.info("BasisMC のモデルを適用しました（既定モード={}）",
                    ClientSettings.displayMode().key());
        }
    }
}
//?}
