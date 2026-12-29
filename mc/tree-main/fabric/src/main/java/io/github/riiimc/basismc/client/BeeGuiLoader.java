//? if <26.1 {
package io.github.riiimc.basismc.client;

import io.github.riiimc.basismc.bee.BeeFile;
import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * BEE の復号と描画への受け渡し（画面は {@code BeeFileScreen} / {@code BeePasswordScreen}）。
 *
 * <p>Minecraft 実行時は AWT が headless になるため OS のファイルダイアログは使えず、
 * ゲーム内画面でパスとパスワードを受ける。パスワードは画面にもログにも出さず、
 * 読み込み後に保持しない。
 */
public final class BeeGuiLoader {

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");

    private BeeGuiLoader() {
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
