//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.avatar.AvatarDisplayMode;

/**
 * クライアント側の最小設定（Phase 3 / P3-6）。
 *
 * <p>今はシステムプロパティ `-Dbasismc.display=vanilla|split|avatar` だけで切り替える。
 * 設定画面は後続（P3-7 の入力と一緒に作る）。
 */
public final class ClientSettings {

    /** システムプロパティ名。 */
    public static final String DISPLAY_PROPERTY = "basismc.display";

    private ClientSettings() {
    }

    /** 現在の表示モード（未知の値は `SPLIT`）。 */
    public static AvatarDisplayMode displayMode() {
        return AvatarDisplayMode.resolve(System.getProperty(DISPLAY_PROPERTY));
    }
}
//?}
