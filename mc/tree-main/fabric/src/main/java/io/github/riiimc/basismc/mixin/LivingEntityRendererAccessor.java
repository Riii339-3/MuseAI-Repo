//? if <26.1 {
package io.github.riiimc.basismc.mixin;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * `LivingEntityRenderer.model` へのアクセサ。
 *
 * <p>`model` は親クラスに宣言されている。`PlayerRenderer` の Mixin から `@Shadow` で直接触ると
 * 「対象クラスに無い」として失敗するため、親クラスに対するアクセサを使う（1.21.1 の実行時に確認した不具合）。
 */
@Mixin(LivingEntityRenderer.class)
public interface LivingEntityRendererAccessor {

    @Accessor("model")
    EntityModel<?> basismc$getModel();

    @Accessor("model")
    void basismc$setModel(EntityModel<?> model);
}
//?}
