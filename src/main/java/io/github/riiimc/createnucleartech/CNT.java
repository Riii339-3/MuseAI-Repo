package io.github.riiimc.createnucleartech;

import net.minecraft.resources.ResourceLocation;

/**
 * Mod-wide constants and small helpers.
 * <p>
 * Everything in this mod is registered through plain {@code DeferredRegister}s (see
 * {@code io.github.riiimc.createnucleartech.registry}) - Registrate is intentionally unused.
 */
public final class CNT {

    /** Mod id, must match {@code neoforge.mods.toml} and the {@code @Mod} annotation. */
    public static final String ID = "createnucleartech";

    private CNT() {
    }

    /** {@code createnucleartech:<path>} */
    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ID, path);
    }

    /** Translation key helper. */
    public static String langKey(String category, String path) {
        return category + "." + ID + "." + path;
    }
}
