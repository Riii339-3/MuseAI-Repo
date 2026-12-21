package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.machine.MachineBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;

/** Exposes item / fluid handlers to hoppers, Create funnels, pipes and pumps. */
@EventBusSubscriber(modid = CNT.ID, bus = EventBusSubscriber.Bus.MOD)
public final class ModCapabilities {

    private ModCapabilities() {
    }

    @SubscribeEvent
    public static void register(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ModBlockEntities.KINETIC_CENTRIFUGE.get(),
                (be, side) -> be.getItemHandler());
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ModBlockEntities.GAS_CENTRIFUGE.get(),
                (be, side) -> be.getItemHandler());
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, ModBlockEntities.GAS_CENTRIFUGE.get(),
                (be, side) -> be.getFluidHandler());
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, ModBlockEntities.STEAM_TURBINE.get(),
                (be, side) -> be.getFluidHandler());
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, ModBlockEntities.RTG.get(),
                (be, side) -> be.getItemHandler());

        itemAndFluid(event, ModBlockEntities.ZIRNOX.get());
        itemAndFluid(event, ModBlockEntities.CHICAGO_PILE.get());
        itemAndFluid(event, ModBlockEntities.RBMK_CONTROLLER.get());
        itemAndFluid(event, ModBlockEntities.WASTE_BARREL.get());
        itemAndFluid(event, ModBlockEntities.DECONTAMINATION_SHOWER.get());
    }

    private static <T extends MachineBlockEntity> void itemAndFluid(RegisterCapabilitiesEvent event,
            net.minecraft.world.level.block.entity.BlockEntityType<T> type) {
        event.registerBlockEntity(Capabilities.ItemHandler.BLOCK, type, (be, side) -> be.getItemHandler());
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, type, (be, side) -> be.getFluidHandler());
    }
}
