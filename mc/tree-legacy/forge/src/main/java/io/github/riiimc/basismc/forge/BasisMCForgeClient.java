package io.github.riiimc.basismc.forge;

import io.github.riiimc.basismc.BasisMCMod;
import io.github.riiimc.basismc.anim.ClientAnimLoop;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Forge のクライアント側（1.20.1）。
 *
 * <p>クライアント tick から毎フレームの駆動を回す。描画経路（部位の組み替え）は次の段階。
 * ここでは「クライアントが立ち上がり、毎フレーム回り続け、例外で落ちない」ことを担保する。
 */
@Mod.EventBusSubscriber(modid = BasisMCMod.MOD_ID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class BasisMCForgeClient {

    private static ClientAnimLoop loop;

    private BasisMCForgeClient() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (loop == null) {
            loop = new ClientAnimLoop();
        }
        loop.tick(System.nanoTime());
    }
}
