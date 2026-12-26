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

    private final ClientAnimLoop loop = new ClientAnimLoop();

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> loop.tick(System.nanoTime()));
    }
}
