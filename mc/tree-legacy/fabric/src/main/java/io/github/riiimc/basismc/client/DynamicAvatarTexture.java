package io.github.riiimc.basismc.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/**
 * アバターのテクスチャを実行時に登録する（Phase 3）。
 *
 * <p>バニラの `TextureManager` に `DynamicTexture` を登録するだけなので、loader を問わず同じ手順で動く。
 * 名前は内容から作る（同じ画像を何度登録しても増えない）。
 */
public final class DynamicAvatarTexture {

    /** 名前空間。 */
    public static final String NAMESPACE = "basismc";

    private DynamicAvatarTexture() {
    }

    /** 何も描いていないテクスチャを登録する（自己診断・仮表示用）。失敗したら `null`。 */
    public static ResourceLocation registerBlank(String key, int width, int height, int argb) {
        try {
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, false);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    image.setPixelRGBA(x, y, argb);
                }
            }
            DynamicTexture texture = new DynamicTexture(image);
            texture.setFilter(false, false);
            ResourceLocation id = idFor(key);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            return id;
        } catch (Throwable error) {
            return null;
        }
    }

    /** 識別子（`basismc:avatar/<key>`）。 */
    public static ResourceLocation idFor(String key) {
        // 1.20.1 はコンストラクタで作る（`fromNamespaceAndPath` は 1.21 以降）。
        return new ResourceLocation(NAMESPACE, "avatar/" + sanitize(key));
    }

    /** 名前に使えない文字を落とす（`[a-z0-9_/.-]` 以外は `_`）。 */
    static String sanitize(String key) {
        if (key == null || key.isBlank()) {
            return "unnamed";
        }
        StringBuilder builder = new StringBuilder(key.length());
        for (char c : key.toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '/' || c == '.' || c == '-';
            builder.append(ok ? c : '_');
        }
        return builder.toString();
    }
}
