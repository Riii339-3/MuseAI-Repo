//? if <26.1 {
package io.github.riiimc.basismc.client;

import net.minecraft.resources.ResourceLocation;

/**
 * アバターのテクスチャの置き場（Phase 3）。
 *
 * <p>今は仮の 1 枚（自己診断で登録するもの）を返す。BEE から読んだ画像を貼るのは次の段で、
 * ここに差し替えるだけで描画側（`PlayerRenderer` の差し替え）は変えずに済む。
 */
public final class AvatarTextures {

    private static volatile ResourceLocation current;

    private AvatarTextures() {
    }

    /** 最初の tick で 1 度だけ用意する（GL の準備後でないと落ちる）。 */
    public static void ensure() {
        if (current != null) {
            return;
        }
        ResourceLocation id = DynamicAvatarTexture.registerBlank("default", 64, 64, 0xFFFFFFFF);
        if (id != null) {
            current = id;
        }
    }

    /** 表示に使うテクスチャ（未準備なら `null`）。 */
    public static ResourceLocation current() {
        return current;
    }
}
//?}
