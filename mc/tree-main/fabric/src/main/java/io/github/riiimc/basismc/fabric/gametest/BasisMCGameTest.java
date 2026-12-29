package io.github.riiimc.basismc.fabric.gametest;

import io.github.riiimc.basismc.BasisMCMod;
import net.minecraft.gametest.framework.GameTestHelper;

// Fabric API のゲームテスト API は 26.1 で作りが変わっている（実際に CI のコンパイル失敗で確認した）。
//   〜1.21.x: net.fabricmc.fabric.api.gametest.v1.FabricGameTest を implements し、
//             テスト注釈は net.minecraft.gametest.framework.GameTest（template 指定が必須）
//   26.1〜   : implements 不要。テスト注釈は net.fabricmc.fabric.api.gametest.v1.GameTest
// バージョン差は Stonecutter の条件で吸収する（検証内容は両者で同一）。
//? if <26.1 {
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.gametest.framework.GameTest;

public class BasisMCGameTest implements FabricGameTest {

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void modIsInitialized(GameTestHelper helper) {
        GameTestChecks.assertInitialized();
        helper.succeed();
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void modConstantsAreSane(GameTestHelper helper) {
        GameTestChecks.assertConstants();
        helper.succeed();
    }

    /** 分割モデルの面の向きと、左腕の UV の範囲（数値検査）。 */
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void splitMeshGeometryIsSane(GameTestHelper helper) {
        SplitMeshGeometryChecks.run();
        helper.succeed();
    }
}
//?} else {
/*import net.fabricmc.fabric.api.gametest.v1.GameTest;

public class BasisMCGameTest {

    @GameTest
    public void modIsInitialized(GameTestHelper helper) {
        GameTestChecks.assertInitialized();
        helper.succeed();
    }

    @GameTest
    public void modConstantsAreSane(GameTestHelper helper) {
        GameTestChecks.assertConstants();
        helper.succeed();
    }
}
*///?}

/**
 * 検証内容の本体。バージョンによってクラス宣言だけが変わるので、中身はここに集約する。
 */
final class GameTestChecks {

    private GameTestChecks() {
    }

    /** サーバー起動時に共通初期化が走っていること。 */
    static void assertInitialized() {
        if (!BasisMCMod.isInitialized()) {
            throw new AssertionError("BasisMC が初期化されていません");
        }
    }

    /** 共通側の値が壊れていないこと。 */
    static void assertConstants() {
        if (!"basismc".equals(BasisMCMod.MOD_ID)) {
            throw new AssertionError("MOD_ID が不正: " + BasisMCMod.MOD_ID);
        }
        if (BasisMCMod.MINECRAFT_VERSION == null || BasisMCMod.MINECRAFT_VERSION.isBlank()) {
            throw new AssertionError("MINECRAFT_VERSION が空です");
        }
        BasisMCMod.logger().info("GameTest: {} ({})", BasisMCMod.MOD_NAME, BasisMCMod.MINECRAFT_VERSION);
    }
}
