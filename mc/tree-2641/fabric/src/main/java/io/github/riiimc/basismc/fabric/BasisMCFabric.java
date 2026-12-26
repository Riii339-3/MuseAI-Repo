package io.github.riiimc.basismc.fabric;

import io.github.riiimc.basismc.BasisMCMod;
import net.fabricmc.api.ModInitializer;

/**
 * Fabric 用の Loader Adapter。
 *
 * <p>ローダー固有 API はこのクラスの中だけに閉じ込め、共通側（{@code BasisMCMod}）へは
 * ローダー名だけを渡す。
 */
public final class BasisMCFabric implements ModInitializer {

    @Override
    public void onInitialize() {
        BasisMCMod.initialize("fabric");
    }
}
