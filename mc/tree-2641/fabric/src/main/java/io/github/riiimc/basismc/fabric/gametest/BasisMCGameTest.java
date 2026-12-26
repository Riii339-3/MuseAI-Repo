package io.github.riiimc.basismc.fabric.gametest;

import io.github.riiimc.basismc.BasisMCMod;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * Fabric 26.4.1 の GameTest（1.8）。
 *
 * <p>26.1 以降の Fabric API のゲームテストは「注釈だけ」で登録される
 * （1.21.x のように {@code FabricGameTest} を implements しない）。
 * 検証内容は 1.21.1 / NeoForge / Forge と同一。
 */
public class BasisMCGameTest {

    /** サーバー起動時に共通初期化が走っていること。 */
    @GameTest
    public void modIsInitialized(GameTestHelper helper) {
        if (!BasisMCMod.isInitialized()) {
            throw new AssertionError("BasisMC が初期化されていません（loader=fabric, 26.4.1）");
        }
        helper.succeed();
    }

    /** 共通側の値が壊れていないこと。 */
    @GameTest
    public void modConstantsAreSane(GameTestHelper helper) {
        if (!"basismc".equals(BasisMCMod.MOD_ID)) {
            throw new AssertionError("MOD_ID が不正: " + BasisMCMod.MOD_ID);
        }
        if (BasisMCMod.MINECRAFT_VERSION == null || BasisMCMod.MINECRAFT_VERSION.isBlank()) {
            throw new AssertionError("MINECRAFT_VERSION が空です");
        }
        BasisMCMod.logger().info("GameTest (fabric 26.4.1): {} ({})",
                BasisMCMod.MOD_NAME, BasisMCMod.MINECRAFT_VERSION);
        helper.succeed();
    }
}
