package io.github.riiimc.basismc.fabric.gametest;

import io.github.riiimc.basismc.BasisMCMod;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * GameTest（Fabric）。
 *
 * <p>Phase 1 の合格条件は「初期化して動き続けられること」なので、ここでは
 * 共通初期化が済んでいることと、共通側の値が壊れていないことだけを確認する。
 * VR・描画・ネットワークの検証は以降のフェーズ。
 *
 * <p>実行方法は {@code .github/workflows/mod.yml} を参照（{@code -Dfabric-api.gametest}）。
 */
public class BasisMCGameTest implements FabricGameTest {

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void modIsInitialized(GameTestHelper helper) {
        if (!BasisMCMod.isInitialized()) {
            throw new AssertionError("BasisMC が初期化されていません");
        }
        helper.succeed();
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE)
    public void modConstantsAreSane(GameTestHelper helper) {
        if (!"basismc".equals(BasisMCMod.MOD_ID)) {
            throw new AssertionError("MOD_ID が不正: " + BasisMCMod.MOD_ID);
        }
        if (BasisMCMod.MINECRAFT_VERSION.isBlank()) {
            throw new AssertionError("MINECRAFT_VERSION が空です");
        }
        // ログに秘密情報を出さない方針の確認（現時点では秘密を持つ機能が無いことの表明）
        BasisMCMod.logger().info("GameTest: {} ({})", BasisMCMod.MOD_NAME, BasisMCMod.MINECRAFT_VERSION);
        helper.succeed();
    }
}
