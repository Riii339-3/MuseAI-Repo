//? if <26.1 {
package io.github.riiimc.basismc.client;

import net.minecraft.client.model.EntityModel;
import net.minecraft.world.entity.LivingEntity;

/**
 * {@code LivingEntityRenderer} の {@code model} を差し替えるための受け口。
 * 実装はミックスイン（{@code LivingEntityRendererModelMixin}）側が持つ。
 */
public interface ModelHolder<T extends LivingEntity, M extends EntityModel<T>> {

    /** 現在のモデルを差し替える。 */
    void basismc$setModel(M model);
}
//?}
