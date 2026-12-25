package io.github.riiimc.shadercore.core;

import io.github.riiimc.shadercore.platform.PlatformAdapter;

/**
 * Shader Engine Core skeleton (design doc section 2.2).
 *
 * <p>The core must not know concrete Minecraft classes. Everything
 * version- or loader-specific reaches it through {@link PlatformAdapter}
 * implementations supplied by the per-target entry points.
 *
 * <p>Phase 1: lifecycle hooks only, no rendering.
 */
public final class ShaderEngine {

    private final PlatformAdapter platform;
    private boolean initialized;

    public ShaderEngine(PlatformAdapter platform) {
        this.platform = platform;
    }

    /** Called once from the loader-specific client entry point. */
    public void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;
        platform.logInfo("Shader Core (Phase 1 scaffold) initialized on "
                + platform.loaderName() + " / Minecraft " + platform.minecraftVersion());
    }

    public PlatformAdapter platform() {
        return platform;
    }

    public boolean isInitialized() {
        return initialized;
    }
}
