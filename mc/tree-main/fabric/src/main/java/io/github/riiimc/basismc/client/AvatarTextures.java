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

    /**
     * 復号済みの PNG を登録し、表示用のテクスチャにする（Phase 3）。
     *
     * <p>寸法は `BeeImage` で先に調べる（PNG でない・大きすぎるものは<b>描画を諦める</b>）。
     * 展開に失敗しても例外は出さず `null` を返す（クライアントを落とさない）。
     */
    public static net.minecraft.resources.ResourceLocation setFromBytes(byte[] png, String key) {
        var info = io.github.riiimc.basismc.bee.BeeImage.inspect(png);
        if (!info.ok()) {
            return null;
        }
        try (java.io.ByteArrayInputStream in = new java.io.ByteArrayInputStream(png)) {
            com.mojang.blaze3d.platform.NativeImage image = com.mojang.blaze3d.platform.NativeImage.read(in);
            net.minecraft.client.renderer.texture.DynamicTexture texture =
                    new net.minecraft.client.renderer.texture.DynamicTexture(image);
            texture.setFilter(false, false);
            net.minecraft.resources.ResourceLocation id = DynamicAvatarTexture.idFor(key);
            net.minecraft.client.Minecraft.getInstance().getTextureManager().register(id, texture);
            current = id;
            return id;
        } catch (Throwable error) {
            return null;
        }
    }

    /** 表示に使うテクスチャ（未準備なら `null`）。 */
    public static ResourceLocation current() {
        return current;
    }
}
//?}
