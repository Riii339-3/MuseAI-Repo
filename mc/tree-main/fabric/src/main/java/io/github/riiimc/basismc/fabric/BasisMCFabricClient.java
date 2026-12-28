package io.github.riiimc.basismc.fabric;

import io.github.riiimc.basismc.anim.ClientAnimLoop;
import io.github.riiimc.basismc.anim.DebugTargets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Fabric のクライアント側（1.21.1）。
 *
 * <p>クライアント tick の末尾で毎フレーム駆動を回す。描画経路（部位の組み替え）は次の段階。
 * ここでは「クライアントが立ち上がり、毎フレーム回り続け、例外で落ちない」ことを担保する。
 */
public final class BasisMCFabricClient implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("basismc");
    private static final ClientAnimLoop LOOP = new ClientAnimLoop();
    /** デバッグ入力（`-Dbasismc.input=debug`）で IK の目標を毎フレーム与える。 */
    private static final boolean DEBUG_INPUT =
            "debug".equalsIgnoreCase(System.getProperty("basismc.input"));
    private static boolean announced;

    /** 描画側から状態を見るための入口。 */
    public static ClientAnimLoop loop() {
        return LOOP;
    }

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            long ticks = client.level == null ? 0L : client.level.getGameTime();
            LOOP.setTargets(DEBUG_INPUT ? DebugTargets.hands(ticks) : DebugTargets.none());
            LOOP.tick(System.nanoTime());
//? if <26.1 {
            // テクスチャは GL の準備後（最初の tick）に登録する。起動初期だと GL が無く落ちる。
            try {
                io.github.riiimc.basismc.client.SplitMeshSelfTest.runTextureOnce();
                io.github.riiimc.basismc.client.AvatarTextures.ensure();
            } catch (Throwable ignored) {
                // 診断の失敗でクライアントを落とさない。
            }
//?}
            if (!announced) {
                announced = true;
                LOGGER.info("BasisMC 駆動: 状態={}（目標={}, 入力={}）",
                        LOOP.state(), LOOP.hasTargets() ? "あり" : "なし", DEBUG_INPUT ? "debug" : "なし");
            }
        });
        // 起動時に 1 度だけ描画経路を診断する（プレイヤーを描かなくても入口の健全性が分かる）。
//? if <26.1 {
        io.github.riiimc.basismc.client.SplitMeshSelfTest.run();
//?}
    }
}
