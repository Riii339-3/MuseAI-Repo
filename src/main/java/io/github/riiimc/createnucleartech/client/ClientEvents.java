package io.github.riiimc.createnucleartech.client;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.machine.client.MachineScreen;
import io.github.riiimc.createnucleartech.registry.ModMenuTypes;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid = CNT.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientEvents {

    private ClientEvents() {
    }

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(ModMenuTypes.MACHINE.get(), MachineScreen::new);
    }
}
