//? if <26.1 {
package io.github.riiimc.basismc.neoforge;

import io.github.riiimc.basismc.BasisMCMod;
import io.github.riiimc.basismc.anim.ClientAnimLoop;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * NeoForge のクライアント側（1.21.1）。
 *
 * <p>クライアント tick の後で毎フレーム駆動を回す。描画経路（部位の組み替え）は次の段階。
 * 26.1 以降は Stonecutter の条件で外している（イベントの形が違うため、対応時に書き分ける）。
 */
@EventBusSubscriber(modid = BasisMCMod.MOD_ID, value = Dist.CLIENT,
        bus = EventBusSubscriber.Bus.GAME)
public final class BasisMCNeoForgeClient {

    private static final ClientAnimLoop LOOP = new ClientAnimLoop();

    /** 描画側から状態を見るための入口。 */
    public static ClientAnimLoop loop() {
        return LOOP;
    }

    private BasisMCNeoForgeClient() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        LOOP.tick(System.nanoTime());
        io.github.riiimc.basismc.client.SplitMeshSelfTest.run();
    }
}
//?}
