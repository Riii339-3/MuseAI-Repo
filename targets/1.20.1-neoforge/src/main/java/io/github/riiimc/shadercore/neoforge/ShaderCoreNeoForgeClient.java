package io.github.riiimc.shadercore.neoforge;

import io.github.riiimc.shadercore.core.ShaderEngine;
import io.github.riiimc.shadercore.platform.PlatformAdapter;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * NeoForge 1.20.1 entry point (Phase 1 scaffold: log only, no rendering).
 * NeoForge 1.20.1 is a Forge fork: packages stay {@code net.minecraftforge.*}
 * and the official constructor form is no-arg. Client-only behaviour comes
 * from {@code displayTest="IGNORE_ALL_VERSION"} in mods.toml.
 * Target: Minecraft 1.20.1 / NeoForge 47.1.106.
 */
@Mod("shadercore")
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
        return "1.20.1";
    }

    @Override
    public void logInfo(String message) {
        LOGGER.info(message);
    }
}
