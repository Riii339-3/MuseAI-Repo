package io.github.riiimc.shadercore.forge;

import io.github.riiimc.shadercore.core.ShaderEngine;
import io.github.riiimc.shadercore.platform.PlatformAdapter;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Forge entry point (Phase 1 scaffold: log only, no rendering).
 * Client-only is declared via {@code clientSideOnly=true} in mods.toml,
 * so this class is never loaded on a dedicated server.
 * Target: Minecraft 1.21.1 / Forge.
 */
@Mod("shadercore")
public final class ShaderCoreForge implements PlatformAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger("shadercore");

    public ShaderCoreForge(FMLJavaModLoadingContext context) {
        new ShaderEngine(this).initialize();
    }

    @Override
    public String loaderName() {
        return "Forge";
    }

    @Override
    public String minecraftVersion() {
        return "1.21.1";
    }

    @Override
    public void logInfo(String message) {
        LOGGER.info(message);
    }
}
