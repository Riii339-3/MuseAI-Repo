//? if <26.1 {
package io.github.riiimc.basismc.neoforge;

import io.github.riiimc.basismc.BasisMCMod;
import io.github.riiimc.basismc.client.SplitMeshSelfTest;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * NeoForge のクライアント初期化（1.21.1）。
 *
 * <p>tick イベントは「ワールドがある」前提で呼ばれるため、起動直後に確実に走るここで描画の自己診断を行う。
 */
@EventBusSubscriber(modid = BasisMCMod.MOD_ID, value = Dist.CLIENT,
        bus = EventBusSubscriber.Bus.MOD)
public final class BasisMCNeoForgeClientInit {

    private BasisMCNeoForgeClientInit() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(SplitMeshSelfTest::run);
    }
}
//?}
