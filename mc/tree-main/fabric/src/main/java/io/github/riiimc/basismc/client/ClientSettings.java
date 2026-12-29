//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.avatar.AvatarDisplayMode;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * クライアントの設定（GUI から変えられる。要件 3.12）。
 *
 * <p>保存先は `config/basismc-client.properties`。値（アバターの場所）はログへ出さない。
 * システムプロパティ `-Dbasismc.display=vanilla|split|avatar` は GUI より優先する（開発・CI 用）。
 */
@Environment(EnvType.CLIENT)
public final class ClientSettings {

    /** システムプロパティ名（開発・CI 用の上書き）。 */
    public static final String DISPLAY_PROPERTY = "basismc.display";

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");
    private static final String FILE_NAME = "basismc-client.properties";
    private static final String KEY_MODE = "display.mode";
    private static final String KEY_SOURCE = "avatar.source";
    private static final AvatarDisplayMode OVERRIDE = System.getProperty(DISPLAY_PROPERTY) == null
            ? null
            : AvatarDisplayMode.resolve(System.getProperty(DISPLAY_PROPERTY));

    private static volatile AvatarDisplayMode mode = AvatarDisplayMode.SPLIT;
    private static volatile String source = "";

    private ClientSettings() {
    }

    /** 起動時に 1 度呼ぶ。設定ファイルが無い・壊れている場合は既定値のまま。 */
    public static void load() {
        Path file = configFile();
        if (!Files.isRegularFile(file)) {
            return;
        }
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(reader);
        } catch (IOException | IllegalArgumentException error) {
            LOGGER.warn("BasisMC の設定ファイルを読めませんでした（既定値を使います）");
            return;
        }
        mode = AvatarDisplayMode.resolve(props.getProperty(KEY_MODE));
        source = props.getProperty(KEY_SOURCE, "");
    }

    /** 実際に使う表示モード（システムプロパティがあればそれを優先）。描画が毎フレーム読むので軽く保つ。 */
    public static AvatarDisplayMode displayMode() {
        return OVERRIDE != null ? OVERRIDE : mode;
    }

    /** 設定画面で選んだ表示モード（システムプロパティの上書きは含まない）。 */
    public static AvatarDisplayMode configuredMode() {
        return mode;
    }

    /** 設定画面で入力したアバターの場所（空なら未設定）。 */
    public static String source() {
        return source;
    }

    /** 設定を変えて保存する。 */
    public static void update(AvatarDisplayMode newMode, String newSource) {
        mode = newMode;
        source = newSource == null ? "" : newSource.trim();
        save();
    }

    private static void save() {
        Properties props = new Properties();
        props.setProperty(KEY_MODE, mode.key());
        props.setProperty(KEY_SOURCE, source);
        Path file = configFile();
        try {
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                props.store(writer, "BasisMC クライアント設定");
            }
        } catch (IOException error) {
            LOGGER.warn("BasisMC の設定を保存できませんでした（今回の変更はこの起動の間だけ有効です）");
        }
    }

    private static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }
}
//?}
