package io.github.riiimc.basismc.fabric;

import io.github.riiimc.basismc.anim.ClientAnimLoop;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Fabric のクライアント側（1.20.1）。
 *
 * <p>クライアント tick の末尾で毎フレーム駆動を回す。描画経路（部位の組み替え）は次の段階。
 */
public final class BasisMCFabricClient implements ClientModInitializer {

    private static final ClientAnimLoop LOOP = new ClientAnimLoop();

    /** 描画側から状態を見るための入口。 */
    public static ClientAnimLoop loop() {
        return LOOP;
    }

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            LOOP.tick(System.nanoTime());
//? if <26.1 {
            // テクスチャは GL の準備後（最初の tick）に登録する。起動初期だと GL が無く落ちる。
            try {
                io.github.riiimc.basismc.client.SplitMeshSelfTest.runTextureOnce();
            } catch (Throwable ignored) {
                // 診断の失敗でクライアントを落とさない。
            }
//?}
        });
        io.github.riiimc.basismc.client.SplitMeshSelfTest.run();
    }
}
