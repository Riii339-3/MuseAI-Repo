package io.github.riiimc.basismc.forge;

import io.github.riiimc.basismc.BasisMCMod;
import net.minecraftforge.fml.common.Mod;

/**
 * Forge 用の Loader Adapter（1.20.1）。
 *
 * <p>ローダー固有 API はこのクラスの中だけに閉じ込め、共通側（{@code BasisMCMod}）へは
 * ローダー名だけを渡す。
 */
@Mod(BasisMCMod.MOD_ID)
public final class BasisMCForge {

    public BasisMCForge() {
        BasisMCMod.initialize("forge");
    }
}
