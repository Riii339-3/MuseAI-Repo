package io.github.riiimc.basismc.neoforge;

import io.github.riiimc.basismc.BasisMCMod;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

/**
 * NeoForge 用の Loader Adapter。
 *
 * <p>ローダー固有 API はこのクラスの中だけに閉じ込め、共通側（{@code BasisMCMod}）へは
 * ローダー名だけを渡す。
 */
@Mod(BasisMCMod.MOD_ID)
public final class BasisMCNeoForge {

    public BasisMCNeoForge(IEventBus modEventBus) {
        BasisMCMod.initialize("neoforge");
    }
}
