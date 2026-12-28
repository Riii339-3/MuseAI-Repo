package io.github.riiimc.basismc.avatar;

/**
 * プレイヤーの見た目の切り替え（Phase 3 / P3-6）。
 *
 * <p>設定値は文字列 1 つで受ける。未知の値・空は<b>安全側</b>（`SPLIT`＝従来どおり）に落とす。
 * `VANILLA` は「何もしない」＝完全にバニラのモデル。
 */
public enum AvatarDisplayMode {

    /** 何もしない（バニラのモデル）。 */
    VANILLA("vanilla"),
    /** 分割メッシュ（Phase 2 の到達点）。既定。 */
    SPLIT("split"),
    /** アバター（BEE の骨格・見た目を使う）。 */
    AVATAR("avatar");

    private final String key;

    AvatarDisplayMode(String key) {
        this.key = key;
    }

    /** 設定ファイル・システムプロパティに書く値。 */
    public String key() {
        return key;
    }

    /** 文字列 → モード。未知・null・空は `SPLIT`。 */
    public static AvatarDisplayMode resolve(String value) {
        if (value == null) {
            return SPLIT;
        }
        String trimmed = value.trim().toLowerCase(java.util.Locale.ROOT);
        for (AvatarDisplayMode mode : values()) {
            if (mode.key.equals(trimmed)) {
                return mode;
            }
        }
        return SPLIT;
    }
}
