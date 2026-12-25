package io.github.riiimc.shadercore.platform;

/**
 * Loader/version adapter boundary (design doc sections 2.1-2.3).
 *
 * <p>Each target (Minecraft version x loader) provides one implementation in
 * its own entry-point class. Rendering hooks will be added here in later
 * phases, only after the corresponding loader/Minecraft APIs have been
 * verified against official sources (design doc section 12.1).
 */
public interface PlatformAdapter {

    /** Loader display name, e.g. "Fabric", "NeoForge", "Forge". */
    String loaderName();

    /** Minecraft version this target is built for, e.g. "1.21.1". */
    String minecraftVersion();

    /** Loader-appropriate info logging. */
    void logInfo(String message);
}
