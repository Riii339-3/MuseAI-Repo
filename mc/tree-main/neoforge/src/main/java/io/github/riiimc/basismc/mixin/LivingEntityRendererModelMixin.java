//? if <26.1 {
package io.github.riiimc.basismc.mixin;

import io.github.riiimc.basismc.client.ModelHolder;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

/**
 * {@code LivingEntityRenderer.model}（宣言はこのクラスにある）を差し替えるためのミックスイン。
 *
 * <p>{@code PlayerRendererMixin} から {@code PlayerRenderer} に向けて {@code @Shadow} しても、
 * フィールドの宣言場所が親クラスであるため Mixin に見つけられない
 * （`was not located in the target class`）。差し替え自体はここで行い、
 * 呼び出し側は {@link ModelHolder} 経由で使う。
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererModelMixin<T extends LivingEntity, M extends EntityModel<T>>
        implements ModelHolder<T, M> {

    @Shadow
    @Final
    @Mutable
    protected M model;

    @Override
    public void basismc$setModel(M newModel) {
        this.model = newModel;
    }
}
//?}
