//? if <26.1 {
package io.github.riiimc.basismc.mixin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Mixin 設定が読み込まれたことを示す入口（全バージョン共通）。
 *
 * <p>プレイヤーの描画は「誰かが描画されたとき」に初めて作られるので、起動試験（タイトル画面）では
 * モデル差し替えのログは出ない。設定の読み込みだけは起動時に必ず走るため、ここで印を出す。
 */
public final class BasisMixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");

    @Override
    public void onLoad(String mixinPackage) {
        LOGGER.info("BasisMC の Mixin 設定を読み込みました（{}）", mixinPackage);
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
            IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
            IMixinInfo mixinInfo) {
    }
}
//?}
