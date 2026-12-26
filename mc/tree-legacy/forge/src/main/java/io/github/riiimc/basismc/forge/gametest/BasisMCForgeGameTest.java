package io.github.riiimc.basismc.forge.gametest;

import io.github.riiimc.basismc.BasisMCMod;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraftforge.gametest.GameTestHolder;

/**
 * Forge 1.20.1 の GameTest（1.8）。
 *
 * <p>Fabric / NeoForge 側と同じ 2 件を、同じ検証内容で走らせる。テンプレートは自前の
 * {@code data/basismc/structure/empty.nbt}。
 *
 * <p>Forge 47.4.32（1.20.1）は {@code @GameTestHolder} に {@code namespace()} を持たず、
 * テンプレート名を「クラス名（小文字）＋ '.'」で必ず前置する。実測（CI）で決まった名前は
 * {@code basismc:basismcforgegametest.empty} なので、構造物ファイルは
 * {@code data/basismc/structures/basismcforgegametest.empty.nbt}
 * （1.20.1 のデータパックは {@code structures} と複数形。1.21 以降は {@code structure}）。
 *
 * <p>つまり <b>このクラス名を変えるとテンプレート名も変わる</b>。変えた場合はファイル名も
 * 併せて直すこと（CI の GameTest が「structure file が見つからない」で落ちて気づける）。
 * NeoForge 側は {@code @PrefixGameTestTemplate(false)} で前置を切っているので {@code empty.nbt}。
 */
@GameTestHolder("basismc")
public final class BasisMCForgeGameTest {

    /** サーバー起動時に共通初期化が走っていること。 */
    @GameTest(template = "empty")
    public void modIsInitialized(GameTestHelper helper) {
        if (!BasisMCMod.isInitialized()) {
            throw new AssertionError("BasisMC が初期化されていません（loader=forge）");
        }
        helper.succeed();
    }

    /** 共通側の値が壊れていないこと。 */
    @GameTest(template = "empty")
    public void modConstantsAreSane(GameTestHelper helper) {
        if (!"basismc".equals(BasisMCMod.MOD_ID)) {
            throw new AssertionError("MOD_ID が不正: " + BasisMCMod.MOD_ID);
        }
        if (BasisMCMod.MINECRAFT_VERSION == null || BasisMCMod.MINECRAFT_VERSION.isBlank()) {
            throw new AssertionError("MINECRAFT_VERSION が空です");
        }
        BasisMCMod.logger().info("GameTest (forge): {} ({})",
                BasisMCMod.MOD_NAME, BasisMCMod.MINECRAFT_VERSION);
        helper.succeed();
    }
}
