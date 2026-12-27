package io.github.riiimc.basismc.fabric;

import io.github.riiimc.basismc.anim.ClientAnimLoop;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Fabric のクライアント側（1.21.1）。
 *
 * <p>クライアント tick の末尾で毎フレーム駆動を回す。描画経路（部位の組み替え）は次の段階。
 * ここでは「クライアントが立ち上がり、毎フレーム回り続け、例外で落ちない」ことを担保する。
 */
public final class BasisMCFabricClient implements ClientModInitializer {

    private static final ClientAnimLoop LOOP = new ClientAnimLoop();

    /** 描画側から状態を見るための入口。 */
    public static ClientAnimLoop loop() {
        return LOOP;
    }

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> LOOP.tick(System.nanoTime()));
        // 起動時に 1 度だけ描画経路を診断する（プレイヤーを描かなくても入口の健全性が分かる）。
//? if <26.1 {
        io.github.riiimc.basismc.client.SplitMeshSelfTest.run();
//?}
    }
}
