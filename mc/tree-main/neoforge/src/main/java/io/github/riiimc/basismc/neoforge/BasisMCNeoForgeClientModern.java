//? if >=26.1 {
package io.github.riiimc.basismc.neoforge;

import io.github.riiimc.basismc.BasisMCMod;
import io.github.riiimc.basismc.anim.ClientAnimLoop;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * NeoForge のクライアント側（26.1 以降）。
 *
 * <p>1.21.1 と同じ形で書けるかを確かめる版。イベントの形が違えばこのファイルだけ直す。
 */
@EventBusSubscriber(modid = BasisMCMod.MOD_ID, value = Dist.CLIENT,
        bus = EventBusSubscriber.Bus.GAME)
public final class BasisMCNeoForgeClientModern {

    private static ClientAnimLoop loop;

    private BasisMCNeoForgeClientModern() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (loop == null) {
            loop = new ClientAnimLoop();
        }
        loop.tick(System.nanoTime());
    }
}
//?}
