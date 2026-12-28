package io.github.riiimc.basismc.avatar;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 表示モードの解決（Phase 3 / P3-6）。 */
class AvatarDisplayModeTest {

    @Test
    void resolvesKnownKeys() {
        assertEquals(AvatarDisplayMode.VANILLA, AvatarDisplayMode.resolve("vanilla"));
        assertEquals(AvatarDisplayMode.SPLIT, AvatarDisplayMode.resolve("split"));
        assertEquals(AvatarDisplayMode.AVATAR, AvatarDisplayMode.resolve("avatar"));
        // 前後の空白・大文字も許す。
        assertEquals(AvatarDisplayMode.AVATAR, AvatarDisplayMode.resolve("  AVATAR "));
    }

    @Test
    void fallsBackToSplit() {
        assertEquals(AvatarDisplayMode.SPLIT, AvatarDisplayMode.resolve(null));
        assertEquals(AvatarDisplayMode.SPLIT, AvatarDisplayMode.resolve(""));
        assertEquals(AvatarDisplayMode.SPLIT, AvatarDisplayMode.resolve("avatarx"));
        assertEquals(AvatarDisplayMode.SPLIT, AvatarDisplayMode.resolve("バニラ"));
    }

    @Test
    void keysRoundTrip() {
        for (AvatarDisplayMode mode : AvatarDisplayMode.values()) {
            assertEquals(mode, AvatarDisplayMode.resolve(mode.key()));
        }
    }
}
