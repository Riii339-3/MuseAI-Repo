//? if <26.1 {
package io.github.riiimc.basismc.neoforge.gametest;

import io.github.riiimc.basismc.BasisMCMod;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * NeoForge の GameTest（1.8）。
 *
 * <p>Fabric 側（{@code fabric.gametest.BasisMCGameTest}）と同じ 2 件を、同じ検証内容で走らせる。
 * ローダーが違っても「サーバーが起動し、共通初期化が走っている」ことを確かめるのが目的。
 *
 * <p>テンプレートは自前の {@code data/basismc/structure/empty.nbt}（1x1x1 の空）。
 * NeoForge は既定でテンプレート名にクラス名を前置する（{@code basismcneoforgegametest.empty} に
 * なってしまう）ので、{@code @PrefixGameTestTemplate(false)} で切って {@code basismc:empty} を使う。
 * CI で実際に {@code basismc:basismcneoforgegametest.basismc:empty} という不正な名前になって
 * 落ちたのを確認して直した。
 *
 * <p>26.1 以降は GameTest まわりの API が変わっているため、1.21.x のみで有効にする
 * （Fabric 側と同じ扱い。バージョン差は Stonecutter の条件で吸収する）。
 */
@GameTestHolder("basismc")
@PrefixGameTestTemplate(false)
public final class BasisMCNeoForgeGameTest {

    /** サーバー起動時に共通初期化が走っていること。 */
    @GameTest(template = "empty")
    public void modIsInitialized(GameTestHelper helper) {
        if (!BasisMCMod.isInitialized()) {
            throw new AssertionError("BasisMC が初期化されていません（loader=neoforge）");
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
        BasisMCMod.logger().info("GameTest (neoforge): {} ({})",
                BasisMCMod.MOD_NAME, BasisMCMod.MINECRAFT_VERSION);
        helper.succeed();
    }
}
//?}
