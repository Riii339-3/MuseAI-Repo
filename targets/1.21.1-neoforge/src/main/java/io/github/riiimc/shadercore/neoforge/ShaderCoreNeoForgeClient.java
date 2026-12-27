package io.github.riiimc.shadercore.neoforge;

import io.github.riiimc.shadercore.core.ShaderEngine;
import io.github.riiimc.shadercore.platform.PlatformAdapter;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * NeoForge client entry point (Phase 1 scaffold: log only, no rendering).
 * Client-only is declared via {@code dist = Dist.CLIENT} (official pattern;
 * NeoForge has no displayTest/clientSideOnly toml property).
 * Target: Minecraft 1.21.1 / NeoForge.
 */
@Mod(value = "shadercore", dist = Dist.CLIENT)
public final class ShaderCoreNeoForgeClient implements PlatformAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger("shadercore");

    public ShaderCoreNeoForgeClient() {
        new ShaderEngine(this).initialize();
    }

    @Override
    public String loaderName() {
        return "NeoForge";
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
