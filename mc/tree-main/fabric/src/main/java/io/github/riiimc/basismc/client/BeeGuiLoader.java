//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.bee.BeeFile;
import java.awt.FileDialog;
import java.awt.Frame;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * タイトル画面のボタンから BEE を選んで読み込む入口（GUI ファイル選択）。
 *
 * <p>ファイル選択は OS のダイアログ、パスワードはパスワード欄で聞く。
 * パスワードは画面にもログにも出さず、読み込み後に保持しない。
 * 復号結果は GLB の場合だけ描画対象にし、Unity AssetBundle 等は描画できない旨をログに残す。
 * 例外でクライアントを落とさない（失敗はログのみ）。
 */
public final class BeeGuiLoader {

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");

    private BeeGuiLoader() {
    }

    /** ファイル選択から読み込みまでを行う（クライアントスレッドから呼ぶ）。 */
    public static void open() {
        LOGGER.info("BasisMC BEE読み込み: ファイル選択を開きます");
        // 所有者なしのダイアログはゲーム画面の後ろに開いてしまうことがあるため、
        // 常に最前面の所有フレームを付けて開く。
        Frame owner = new Frame("BasisMC");
        owner.setAlwaysOnTop(true);
        try {
            FileDialog dialog = new FileDialog(owner, "BEEファイルを選択してください",
                    FileDialog.LOAD);
            dialog.setFilenameFilter((dir, name) ->
                    name.toLowerCase(Locale.ROOT).endsWith(".bee"));
            dialog.setAlwaysOnTop(true);
            dialog.setVisible(true);
            String fileName = dialog.getFile();
            String directory = dialog.getDirectory();
            dialog.dispose();
            if (fileName == null || directory == null) {
                LOGGER.info("BasisMC BEE読み込み: キャンセルされました");
                return;
            }

            char[] passwordChars = promptPassword(owner);
            if (passwordChars == null) {
                return;
            }
            String password = new String(passwordChars);
            Arrays.fill(passwordChars, '\0');
            try {
                byte[] fileBytes = Files.readAllBytes(Path.of(directory, fileName));
                try {
                    load(fileBytes, password);
                } finally {
                    Arrays.fill(fileBytes, (byte) 0);
                }
            } finally {
                password = null;
            }
        } catch (Throwable error) {
            LOGGER.error("BasisMC BEE読み込み: NG（{}: {}）",
                    error.getClass().getName(), error.getMessage());
        } finally {
            owner.dispose();
        }
    }

    private static char[] promptPassword(Frame owner) {
        JPasswordField field = new JPasswordField(24);
        int choice = JOptionPane.showConfirmDialog(owner, field, "BEEファイルのパスワード",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return choice == JOptionPane.OK_OPTION ? field.getPassword() : null;
    }

    /** BEE バイト列を復号し、GLB なら描画対象にする。 */
    static void load(byte[] fileBytes, String password) {
        BeeFile.Loaded loaded = BeeFile.loadSelected(fileBytes, password,
                List.of("Minecraft", "Generic"));
        if (!loaded.ok()) {
            LOGGER.error("BasisMC BEE読み込み: NG（コード={}, {}）", loaded.code(), loaded.message());
            return;
        }
        var section = loaded.connector().sections().get(loaded.sectionIndex());
        byte[] plain = loaded.plain();
        try {
            if (BeeFile.verifyAssetBundleCrc(section, plain) != BeeFile.OK) {
                LOGGER.error("BasisMC BEE読み込み: NG（CRC32 が一致しません）");
                return;
            }
            boolean isGlb = plain.length >= 4
                    && plain[0] == 'g' && plain[1] == 'l' && plain[2] == 'T' && plain[3] == 'F';
            if (!isGlb) {
                LOGGER.error("BasisMC BEE読み込み: NG（プラットフォーム={} / モード={} の"
                                + "Section は GLB ではないため描画できません）",
                        section.platform(), section.assetMode());
                return;
            }
            if (!BeeAvatarMesh.load(plain)) {
                LOGGER.error("BasisMC BEE読み込み: NG（GLB を解析できませんでした）");
                return;
            }
            LOGGER.info("BasisMC BEE読み込み: OK（プラットフォーム={}, モード={}, 三角形={}）",
                    section.platform(), section.assetMode(), BeeAvatarMesh.currentTriangles());
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }
}
//?}
