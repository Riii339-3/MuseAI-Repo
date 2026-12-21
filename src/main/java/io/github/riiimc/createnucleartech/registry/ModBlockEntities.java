package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.content.bomb.NukeBlockEntity;
import io.github.riiimc.createnucleartech.content.centrifuge.GasCentrifugeBlockEntity;
import io.github.riiimc.createnucleartech.content.centrifuge.KineticCentrifugeBlockEntity;
import io.github.riiimc.createnucleartech.content.reactor.ChicagoPileControllerBlockEntity;
import io.github.riiimc.createnucleartech.content.reactor.RTGBlockEntity;
import io.github.riiimc.createnucleartech.content.reactor.RbmkControllerBlockEntity;
import io.github.riiimc.createnucleartech.content.reactor.ZirnoxBlockEntity;
import io.github.riiimc.createnucleartech.content.turbine.SteamTurbineBlockEntity;
import io.github.riiimc.createnucleartech.content.waste.DecontaminationShowerBlockEntity;
import io.github.riiimc.createnucleartech.content.waste.ReactorAlarmBlockEntity;
import io.github.riiimc.createnucleartech.content.waste.WasteBarrelBlockEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlockEntities {

    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, CNT.ID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<KineticCentrifugeBlockEntity>>
            KINETIC_CENTRIFUGE = BLOCK_ENTITIES.register("kinetic_centrifuge",
                    () -> BlockEntityType.Builder.of(KineticCentrifugeBlockEntity::new,
                            ModBlocks.KINETIC_CENTRIFUGE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<GasCentrifugeBlockEntity>>
            GAS_CENTRIFUGE = BLOCK_ENTITIES.register("gas_centrifuge",
                    () -> BlockEntityType.Builder.of(GasCentrifugeBlockEntity::new,
                            ModBlocks.GAS_CENTRIFUGE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SteamTurbineBlockEntity>>
            STEAM_TURBINE = BLOCK_ENTITIES.register("steam_turbine",
                    () -> BlockEntityType.Builder.of(SteamTurbineBlockEntity::new,
                            ModBlocks.STEAM_TURBINE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RTGBlockEntity>> RTG =
            BLOCK_ENTITIES.register("rtg", () -> BlockEntityType.Builder.of(RTGBlockEntity::new,
                    ModBlocks.RTG.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ZirnoxBlockEntity>> ZIRNOX =
            BLOCK_ENTITIES.register("zirnox", () -> BlockEntityType.Builder.of(ZirnoxBlockEntity::new,
                    ModBlocks.ZIRNOX.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ChicagoPileControllerBlockEntity>>
            CHICAGO_PILE = BLOCK_ENTITIES.register("chicago_pile",
                    () -> BlockEntityType.Builder.of(ChicagoPileControllerBlockEntity::new,
                            ModBlocks.CHICAGO_PILE.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RbmkControllerBlockEntity>>
            RBMK_CONTROLLER = BLOCK_ENTITIES.register("rbmk_controller",
                    () -> BlockEntityType.Builder.of(RbmkControllerBlockEntity::new,
                            ModBlocks.RBMK_CONTROLLER.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<WasteBarrelBlockEntity>>
            WASTE_BARREL = BLOCK_ENTITIES.register("waste_barrel",
                    () -> BlockEntityType.Builder.of(WasteBarrelBlockEntity::new,
                            ModBlocks.WASTE_BARREL.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DecontaminationShowerBlockEntity>>
            DECONTAMINATION_SHOWER = BLOCK_ENTITIES.register("decontamination_shower",
                    () -> BlockEntityType.Builder.of(DecontaminationShowerBlockEntity::new,
                            ModBlocks.DECONTAMINATION_SHOWER.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ReactorAlarmBlockEntity>>
            REACTOR_ALARM = BLOCK_ENTITIES.register("reactor_alarm",
                    () -> BlockEntityType.Builder.of(ReactorAlarmBlockEntity::new,
                            ModBlocks.REACTOR_ALARM.get()).build(null));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NukeBlockEntity>> NUKE =
            BLOCK_ENTITIES.register("nuke", () -> BlockEntityType.Builder.of(NukeBlockEntity::new,
                    ModBlocks.NUKE_MK1.get(), ModBlocks.NUKE_MK2.get(), ModBlocks.CUSTOM_NUKE_FISSION.get(),
                    ModBlocks.CUSTOM_NUKE_THERMONUCLEAR.get(), ModBlocks.CUSTOM_NUKE_SCHRABIDIUM.get())
                    .build(null));

    private ModBlockEntities() {
    }
}
