//? if <26.1 {
package io.github.riiimc.basismc.neoforge.gametest;

import io.github.riiimc.basismc.BasisMCMod;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;

/**
 * NeoForge の GameTest（1.8）。
 *
 * <p>Fabric 側（{@code fabric.gametest.BasisMCGameTest}）と同じ 2 件を、同じ検証内容で走らせる。
 * ローダーが違っても「サーバーが起動し、共通初期化が走っている」ことを確かめるのが目的。
 *
 * <p>テンプレートは自前の {@code data/basismc/structure/empty.nbt}（1x1x1 の空）。
 * 名前空間を明示するため {@code basismc:empty} とフルパスで書く
 * （Forge / NeoForge はテンプレート名をクラス名などで前置するため、フルパス指定が確実）。
 *
 * <p>26.1 以降は GameTest まわりの API が変わっているため、1.21.x のみで有効にする
 * （Fabric 側と同じ扱い。バージョン差は Stonecutter の条件で吸収する）。
 */
@GameTestHolder("basismc")
public final class BasisMCNeoForgeGameTest {

    /** サーバー起動時に共通初期化が走っていること。 */
    @GameTest(template = "basismc:empty")
    public void modIsInitialized(GameTestHelper helper) {
        if (!BasisMCMod.isInitialized()) {
            throw new AssertionError("BasisMC が初期化されていません（loader=neoforge）");
        }
        helper.succeed();
    }

    /** 共通側の値が壊れていないこと。 */
    @GameTest(template = "basismc:empty")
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
