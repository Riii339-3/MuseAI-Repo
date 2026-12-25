package io.github.riiimc.shadercore.fabric;

import io.github.riiimc.shadercore.core.ShaderEngine;
import io.github.riiimc.shadercore.platform.PlatformAdapter;
import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fabric client entry point (Phase 1 scaffold: log only, no rendering).
 * Target: Minecraft 26.1.2 / Fabric.
 */
public final class ShaderCoreFabricClient implements ClientModInitializer, PlatformAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger("shadercore");

    @Override
    public void onInitializeClient() {
        new ShaderEngine(this).initialize();
    }

    @Override
    public String loaderName() {
        return "Fabric";
    }

    @Override
    public String minecraftVersion() {
        return "26.1.2";
    }

    @Override
    public void logInfo(String message) {
        LOGGER.info(message);
    }
}
