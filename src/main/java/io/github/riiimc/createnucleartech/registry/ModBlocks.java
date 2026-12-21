package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.content.bomb.NukeBlock;
import io.github.riiimc.createnucleartech.content.bomb.NukeStage;
import io.github.riiimc.createnucleartech.content.centrifuge.GasCentrifugeBlock;
import io.github.riiimc.createnucleartech.content.centrifuge.KineticCentrifugeBlock;
import io.github.riiimc.createnucleartech.content.reactor.ReactorControllerBlock;
import io.github.riiimc.createnucleartech.content.reactor.RTGBlock;
import io.github.riiimc.createnucleartech.content.reactor.StructuralBlocks;
import io.github.riiimc.createnucleartech.content.reactor.ZirnoxBlock;
import io.github.riiimc.createnucleartech.content.turbine.SteamTurbineBlock;
import io.github.riiimc.createnucleartech.content.waste.DecontaminationShowerBlock;
import io.github.riiimc.createnucleartech.content.waste.ReactorAlarmBlock;
import io.github.riiimc.createnucleartech.content.waste.WasteBarrelBlock;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * All block registrations (classic {@link DeferredRegister}, no Registrate).
 */
public final class ModBlocks {

    public static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, CNT.ID);

    // --- phase 1: materials ----------------------------------------------
    public static final DeferredHolder<Block, Block> STEEL_BLOCK = metal("steel_block", MapColor.METAL, 5.0f, 6.0f);
    public static final DeferredHolder<Block, Block> LEAD_BLOCK = metal("lead_block", MapColor.COLOR_GRAY, 5.0f, 6.0f);
    public static final DeferredHolder<Block, Block> URANIUM_BLOCK = metal("uranium_block", MapColor.COLOR_GREEN, 5.0f, 6.0f);
    public static final DeferredHolder<Block, Block> GRAPHITE_BLOCK = metal("graphite_block", MapColor.COLOR_BLACK, 4.0f, 5.0f);
    public static final DeferredHolder<Block, Block> FLUORITE_BLOCK = metal("fluorite_block", MapColor.COLOR_CYAN, 3.0f, 4.0f);
    public static final DeferredHolder<Block, Block> SULFUR_BLOCK = metal("sulfur_block", MapColor.COLOR_YELLOW, 3.0f, 4.0f);
    public static final DeferredHolder<Block, Block> DESH_BLOCK = metal("desh_block", MapColor.TERRACOTTA_ORANGE, 5.0f, 7.0f);
    public static final DeferredHolder<Block, Block> SCHRABIDIUM_BLOCK = metal("schrabidium_block", MapColor.COLOR_LIGHT_GREEN, 6.0f, 8.0f);

    public static final DeferredHolder<Block, Block> URANIUM_ORE = ore("uranium_ore", MapColor.STONE, 3.0f);
    public static final DeferredHolder<Block, Block> DEEPSLATE_URANIUM_ORE = ore("deepslate_uranium_ore", MapColor.DEEPSLATE, 4.5f);
    public static final DeferredHolder<Block, Block> FLUORITE_ORE = ore("fluorite_ore", MapColor.STONE, 3.0f);
    public static final DeferredHolder<Block, Block> DEEPSLATE_FLUORITE_ORE = ore("deepslate_fluorite_ore", MapColor.DEEPSLATE, 4.5f);
    public static final DeferredHolder<Block, Block> SULFUR_ORE = ore("sulfur_ore", MapColor.STONE, 3.0f);
    public static final DeferredHolder<Block, Block> DEEPSLATE_SULFUR_ORE = ore("deepslate_sulfur_ore", MapColor.DEEPSLATE, 4.5f);
    public static final DeferredHolder<Block, Block> LEAD_ORE = ore("lead_ore", MapColor.STONE, 3.0f);
    public static final DeferredHolder<Block, Block> DEEPSLATE_LEAD_ORE = ore("deepslate_lead_ore", MapColor.DEEPSLATE, 4.5f);

    public static final DeferredHolder<Block, Block> STEEL_CASING = casing("steel_casing", MapColor.METAL);
    public static final DeferredHolder<Block, Block> LEAD_LINED_CASING = casing("lead_lined_casing", MapColor.COLOR_GRAY);
    public static final DeferredHolder<Block, Block> HAZARD_CASING = casing("hazard_casing", MapColor.COLOR_YELLOW);
    public static final DeferredHolder<Block, Block> REACTOR_CASING = casing("reactor_casing", MapColor.COLOR_GREEN);
    public static final DeferredHolder<Block, Block> RBMK_CASING = casing("rbmk_casing", MapColor.COLOR_BLACK);

    // --- phase 2/3: kinetic machines -------------------------------------
    public static final DeferredHolder<Block, KineticCentrifugeBlock> KINETIC_CENTRIFUGE = BLOCKS.register(
            "kinetic_centrifuge", () -> new KineticCentrifugeBlock(machineProps()));
    public static final DeferredHolder<Block, GasCentrifugeBlock> GAS_CENTRIFUGE = BLOCKS.register(
            "gas_centrifuge", () -> new GasCentrifugeBlock(machineProps()));
    public static final DeferredHolder<Block, SteamTurbineBlock> STEAM_TURBINE = BLOCKS.register(
            "steam_turbine", () -> new SteamTurbineBlock(machineProps()));
    public static final DeferredHolder<Block, RTGBlock> RTG = BLOCKS.register("rtg",
            () -> new RTGBlock(machineProps().lightLevel(state -> 8)));

    // --- phase 4/5: reactors ---------------------------------------------
    public static final DeferredHolder<Block, ZirnoxBlock> ZIRNOX = BLOCKS.register("zirnox",
            () -> new ZirnoxBlock(machineProps()));
    public static final DeferredHolder<Block, ReactorControllerBlock.Chicago> CHICAGO_PILE = BLOCKS.register(
            "chicago_pile_controller", () -> new ReactorControllerBlock.Chicago(machineProps()));
    public static final DeferredHolder<Block, StructuralBlocks.Moderator> GRAPHITE_MODERATOR = BLOCKS.register(
            "graphite_moderator", () -> new StructuralBlocks.Moderator(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK).strength(3.0f, 6.0f).requiresCorrectToolForDrops()));
    public static final DeferredHolder<Block, StructuralBlocks.ControlRod> CONTROL_ROD = BLOCKS.register(
            "control_rod", () -> new StructuralBlocks.ControlRod(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL).strength(4.0f, 8.0f).requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)));
    public static final DeferredHolder<Block, ReactorControllerBlock.Rbmk> RBMK_CONTROLLER = BLOCKS.register(
            "rbmk_controller", () -> new ReactorControllerBlock.Rbmk(machineProps()));
    public static final DeferredHolder<Block, StructuralBlocks.FuelChannel> RBMK_FUEL_CHANNEL = BLOCKS.register(
            "rbmk_fuel_channel", () -> new StructuralBlocks.FuelChannel(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK).strength(4.0f, 9.0f).requiresCorrectToolForDrops()));
    public static final DeferredHolder<Block, StructuralBlocks.ControlRod> RBMK_CONTROL_ROD = BLOCKS.register(
            "rbmk_control_rod", () -> new StructuralBlocks.ControlRod(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_GRAY).strength(4.0f, 9.0f).requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)));

    // --- phase 4: waste handling ------------------------------------------
    public static final DeferredHolder<Block, WasteBarrelBlock> WASTE_BARREL = BLOCKS.register(
            "waste_barrel", () -> new WasteBarrelBlock(machineProps()));
    public static final DeferredHolder<Block, DecontaminationShowerBlock> DECONTAMINATION_SHOWER = BLOCKS.register(
            "decontamination_shower", () -> new DecontaminationShowerBlock(machineProps()));
    public static final DeferredHolder<Block, ReactorAlarmBlock> REACTOR_ALARM = BLOCKS.register(
            "reactor_alarm", () -> new ReactorAlarmBlock(machineProps()));

    // --- phase 6: ordnance ------------------------------------------------
    public static final DeferredHolder<Block, NukeBlock> NUKE_MK1 = BLOCKS.register("nuke_mk1",
            () -> new NukeBlock(bombProps(), NukeStage.MK1));
    public static final DeferredHolder<Block, NukeBlock> NUKE_MK2 = BLOCKS.register("nuke_mk2",
            () -> new NukeBlock(bombProps(), NukeStage.MK2));
    public static final DeferredHolder<Block, NukeBlock> CUSTOM_NUKE_FISSION = BLOCKS.register(
            "custom_nuke_fission", () -> new NukeBlock(bombProps(), NukeStage.FISSION));
    public static final DeferredHolder<Block, NukeBlock> CUSTOM_NUKE_THERMONUCLEAR = BLOCKS.register(
            "custom_nuke_thermonuclear", () -> new NukeBlock(bombProps(), NukeStage.THERMONUCLEAR));
    public static final DeferredHolder<Block, NukeBlock> CUSTOM_NUKE_SCHRABIDIUM = BLOCKS.register(
            "custom_nuke_schrabidium", () -> new NukeBlock(bombProps(), NukeStage.SCHRABIDIUM));

    private ModBlocks() {
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    private static BlockBehaviour.Properties metalProps(MapColor color, float hardness, float resistance) {
        return BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(hardness, resistance)
                .requiresCorrectToolForDrops()
                .sound(SoundType.METAL);
    }

    private static DeferredHolder<Block, Block> metal(String name, MapColor color, float hardness,
            float resistance) {
        return BLOCKS.register(name, () -> new Block(metalProps(color, hardness, resistance)));
    }

    private static DeferredHolder<Block, Block> ore(String name, MapColor color, float hardness) {
        return BLOCKS.register(name, () -> new Block(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(hardness, 3.0f)
                .requiresCorrectToolForDrops()
                .sound(SoundType.STONE)));
    }

    private static DeferredHolder<Block, Block> casing(String name, MapColor color) {
        return BLOCKS.register(name, () -> new Block(BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(4.0f, 8.0f)
                .requiresCorrectToolForDrops()
                .sound(SoundType.METAL)));
    }

    private static BlockBehaviour.Properties machineProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(5.0f, 9.0f)
                .requiresCorrectToolForDrops()
                .sound(SoundType.METAL);
    }

    private static BlockBehaviour.Properties bombProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_GREEN)
                .strength(2.0f, 30.0f)
                .sound(SoundType.METAL);
    }
}
