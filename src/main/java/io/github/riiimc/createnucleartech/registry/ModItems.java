package io.github.riiimc.createnucleartech.registry;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.radiation.GeigerCounterItem;
import io.github.riiimc.createnucleartech.radiation.HazmatArmorItem;
import io.github.riiimc.createnucleartech.radiation.RadAwayItem;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {

    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, CNT.ID);

    public static final List<DeferredHolder<Item, ? extends Item>> CREATIVE_ORDER = new ArrayList<>();

    // --- phase 1: materials ----------------------------------------------
    public static final DeferredHolder<Item, Item> STEEL_INGOT = simple("steel_ingot");
    public static final DeferredHolder<Item, Item> STEEL_NUGGET = simple("steel_nugget");
    public static final DeferredHolder<Item, Item> STEEL_PLATE = simple("steel_plate");
    public static final DeferredHolder<Item, Item> LEAD_INGOT = simple("lead_ingot");
    public static final DeferredHolder<Item, Item> LEAD_NUGGET = simple("lead_nugget");
    public static final DeferredHolder<Item, Item> LEAD_PLATE = simple("lead_plate");
    public static final DeferredHolder<Item, Item> LEAD_DUST = simple("lead_dust");
    public static final DeferredHolder<Item, Item> GRAPHITE_DUST = simple("graphite_dust");
    public static final DeferredHolder<Item, Item> GRAPHITE_ROD = simple("graphite_rod");
    public static final DeferredHolder<Item, Item> FLUORITE_CRYSTAL = simple("fluorite_crystal");
    public static final DeferredHolder<Item, Item> FLUORITE_DUST = simple("fluorite_dust");
    public static final DeferredHolder<Item, Item> SULFUR_DUST = simple("sulfur_dust");

    // --- phase 2: uranium chemistry ---------------------------------------
    public static final DeferredHolder<Item, Item> URANIUM_POWDER = simple("uranium_powder");
    public static final DeferredHolder<Item, Item> URANIUM_INGOT = simple("uranium_ingot");
    public static final DeferredHolder<Item, Item> URANIUM_NUGGET = simple("uranium_nugget");
    public static final DeferredHolder<Item, Item> YELLOWCAKE = simple("yellowcake");
    public static final DeferredHolder<Item, Item> DEPLETED_URANIUM_POWDER = simple("depleted_uranium_powder");
    public static final DeferredHolder<Item, Item> DEPLETED_URANIUM_INGOT = simple("depleted_uranium_ingot");
    public static final DeferredHolder<Item, Item> TECHNETIUM_99_POWDER = simple("technetium_99_powder");

    // --- phase 4: plutonium ----------------------------------------------
    public static final DeferredHolder<Item, Item> PLUTONIUM_239_POWDER = simple("plutonium_239_powder");
    public static final DeferredHolder<Item, Item> PLUTONIUM_239_INGOT = simple("plutonium_239_ingot");
    public static final DeferredHolder<Item, Item> RTG_PELLET = simple("rtg_pellet");

    // --- phase 5: endgame ------------------------------------------------
    public static final DeferredHolder<Item, Item> DESH_INGOT = simple("desh_ingot");
    public static final DeferredHolder<Item, Item> DESH_NUGGET = simple("desh_nugget");
    public static final DeferredHolder<Item, Item> SCHRABIDIUM_CRYSTAL = simple("schrabidium_crystal");
    public static final DeferredHolder<Item, Item> SCHRABIDIUM_INGOT = simple("schrabidium_ingot");
    public static final DeferredHolder<Item, Item> SCHRABIDIUM_NUGGET = simple("schrabidium_nugget");

    // --- fuel -------------------------------------------------------------
    public static final DeferredHolder<Item, Item> URANIUM_FUEL_ROD = simple("uranium_fuel_rod");
    public static final DeferredHolder<Item, Item> ENRICHED_URANIUM_FUEL_ROD = simple("enriched_uranium_fuel_rod");
    public static final DeferredHolder<Item, Item> PLUTONIUM_FUEL_ROD = simple("plutonium_fuel_rod");
    public static final DeferredHolder<Item, Item> MOX_FUEL_ROD = simple("mox_fuel_rod");
    public static final DeferredHolder<Item, Item> DEPLETED_FUEL_ROD = simple("depleted_fuel_rod");
    public static final DeferredHolder<Item, Item> TRITIUM_CELL = simple("tritium_cell");
    public static final DeferredHolder<Item, Item> RADIOACTIVE_WASTE = simple("radioactive_waste");

    // --- tools / consumables ---------------------------------------------
    public static final DeferredHolder<Item, GeigerCounterItem> GEIGER_COUNTER = item("geiger_counter",
            () -> new GeigerCounterItem(new Item.Properties()));
    public static final DeferredHolder<Item, RadAwayItem> RAD_AWAY = item("rad_away",
            () -> new RadAwayItem(new Item.Properties()));
    public static final DeferredHolder<Item, Item> EXPLOSIVE_CHARGE = simple("explosive_charge");

    // --- hazmat suit ------------------------------------------------------
    public static final DeferredHolder<Item, HazmatArmorItem> HAZMAT_HELMET = armor("hazmat_helmet",
            ArmorItem.Type.HELMET);
    public static final DeferredHolder<Item, HazmatArmorItem> HAZMAT_CHESTPLATE = armor("hazmat_chestplate",
            ArmorItem.Type.CHESTPLATE);
    public static final DeferredHolder<Item, HazmatArmorItem> HAZMAT_LEGGINGS = armor("hazmat_leggings",
            ArmorItem.Type.LEGGINGS);
    public static final DeferredHolder<Item, HazmatArmorItem> HAZMAT_BOOTS = armor("hazmat_boots",
            ArmorItem.Type.BOOTS);

    // --- block items: materials -------------------------------------------
    public static final DeferredHolder<Item, BlockItem> STEEL_BLOCK = blockItem("steel_block", ModBlocks.STEEL_BLOCK);
    public static final DeferredHolder<Item, BlockItem> LEAD_BLOCK = blockItem("lead_block", ModBlocks.LEAD_BLOCK);
    public static final DeferredHolder<Item, BlockItem> URANIUM_BLOCK = blockItem("uranium_block", ModBlocks.URANIUM_BLOCK);
    public static final DeferredHolder<Item, BlockItem> GRAPHITE_BLOCK = blockItem("graphite_block", ModBlocks.GRAPHITE_BLOCK);
    public static final DeferredHolder<Item, BlockItem> FLUORITE_BLOCK = blockItem("fluorite_block", ModBlocks.FLUORITE_BLOCK);
    public static final DeferredHolder<Item, BlockItem> SULFUR_BLOCK = blockItem("sulfur_block", ModBlocks.SULFUR_BLOCK);
    public static final DeferredHolder<Item, BlockItem> DESH_BLOCK = blockItem("desh_block", ModBlocks.DESH_BLOCK);
    public static final DeferredHolder<Item, BlockItem> SCHRABIDIUM_BLOCK = blockItem("schrabidium_block", ModBlocks.SCHRABIDIUM_BLOCK);

    public static final DeferredHolder<Item, BlockItem> URANIUM_ORE = blockItem("uranium_ore", ModBlocks.URANIUM_ORE);
    public static final DeferredHolder<Item, BlockItem> DEEPSLATE_URANIUM_ORE = blockItem("deepslate_uranium_ore", ModBlocks.DEEPSLATE_URANIUM_ORE);
    public static final DeferredHolder<Item, BlockItem> FLUORITE_ORE = blockItem("fluorite_ore", ModBlocks.FLUORITE_ORE);
    public static final DeferredHolder<Item, BlockItem> DEEPSLATE_FLUORITE_ORE = blockItem("deepslate_fluorite_ore", ModBlocks.DEEPSLATE_FLUORITE_ORE);
    public static final DeferredHolder<Item, BlockItem> SULFUR_ORE = blockItem("sulfur_ore", ModBlocks.SULFUR_ORE);
    public static final DeferredHolder<Item, BlockItem> DEEPSLATE_SULFUR_ORE = blockItem("deepslate_sulfur_ore", ModBlocks.DEEPSLATE_SULFUR_ORE);
    public static final DeferredHolder<Item, BlockItem> LEAD_ORE = blockItem("lead_ore", ModBlocks.LEAD_ORE);
    public static final DeferredHolder<Item, BlockItem> DEEPSLATE_LEAD_ORE = blockItem("deepslate_lead_ore", ModBlocks.DEEPSLATE_LEAD_ORE);

    public static final DeferredHolder<Item, BlockItem> STEEL_CASING = blockItem("steel_casing", ModBlocks.STEEL_CASING);
    public static final DeferredHolder<Item, BlockItem> LEAD_LINED_CASING = blockItem("lead_lined_casing", ModBlocks.LEAD_LINED_CASING);
    public static final DeferredHolder<Item, BlockItem> HAZARD_CASING = blockItem("hazard_casing", ModBlocks.HAZARD_CASING);
    public static final DeferredHolder<Item, BlockItem> REACTOR_CASING = blockItem("reactor_casing", ModBlocks.REACTOR_CASING);
    public static final DeferredHolder<Item, BlockItem> RBMK_CASING = blockItem("rbmk_casing", ModBlocks.RBMK_CASING);

    // --- block items: machines --------------------------------------------
    public static final DeferredHolder<Item, BlockItem> KINETIC_CENTRIFUGE = blockItem("kinetic_centrifuge", ModBlocks.KINETIC_CENTRIFUGE);
    public static final DeferredHolder<Item, BlockItem> GAS_CENTRIFUGE = blockItem("gas_centrifuge", ModBlocks.GAS_CENTRIFUGE);
    public static final DeferredHolder<Item, BlockItem> STEAM_TURBINE = blockItem("steam_turbine", ModBlocks.STEAM_TURBINE);
    public static final DeferredHolder<Item, BlockItem> RTG = blockItem("rtg", ModBlocks.RTG);
    public static final DeferredHolder<Item, BlockItem> ZIRNOX = blockItem("zirnox", ModBlocks.ZIRNOX);
    public static final DeferredHolder<Item, BlockItem> CHICAGO_PILE = blockItem("chicago_pile_controller", ModBlocks.CHICAGO_PILE);
    public static final DeferredHolder<Item, BlockItem> GRAPHITE_MODERATOR = blockItem("graphite_moderator", ModBlocks.GRAPHITE_MODERATOR);
    public static final DeferredHolder<Item, BlockItem> CONTROL_ROD = blockItem("control_rod", ModBlocks.CONTROL_ROD);
    public static final DeferredHolder<Item, BlockItem> RBMK_CONTROLLER = blockItem("rbmk_controller", ModBlocks.RBMK_CONTROLLER);
    public static final DeferredHolder<Item, BlockItem> RBMK_FUEL_CHANNEL = blockItem("rbmk_fuel_channel", ModBlocks.RBMK_FUEL_CHANNEL);
    public static final DeferredHolder<Item, BlockItem> RBMK_CONTROL_ROD = blockItem("rbmk_control_rod", ModBlocks.RBMK_CONTROL_ROD);
    public static final DeferredHolder<Item, BlockItem> WASTE_BARREL = blockItem("waste_barrel", ModBlocks.WASTE_BARREL);
    public static final DeferredHolder<Item, BlockItem> DECONTAMINATION_SHOWER = blockItem("decontamination_shower", ModBlocks.DECONTAMINATION_SHOWER);
    public static final DeferredHolder<Item, BlockItem> REACTOR_ALARM = blockItem("reactor_alarm", ModBlocks.REACTOR_ALARM);
    public static final DeferredHolder<Item, BlockItem> NUKE_MK1 = blockItem("nuke_mk1", ModBlocks.NUKE_MK1);
    public static final DeferredHolder<Item, BlockItem> NUKE_MK2 = blockItem("nuke_mk2", ModBlocks.NUKE_MK2);
    public static final DeferredHolder<Item, BlockItem> CUSTOM_NUKE_FISSION = blockItem("custom_nuke_fission", ModBlocks.CUSTOM_NUKE_FISSION);
    public static final DeferredHolder<Item, BlockItem> CUSTOM_NUKE_THERMONUCLEAR = blockItem("custom_nuke_thermonuclear", ModBlocks.CUSTOM_NUKE_THERMONUCLEAR);
    public static final DeferredHolder<Item, BlockItem> CUSTOM_NUKE_SCHRABIDIUM = blockItem("custom_nuke_schrabidium", ModBlocks.CUSTOM_NUKE_SCHRABIDIUM);

    private ModItems() {
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    static DeferredHolder<Item, Item> simple(String name) {
        return item(name, () -> new Item(new Item.Properties()));
    }

    static <T extends Item> DeferredHolder<Item, T> item(String name, Supplier<T> supplier) {
        DeferredHolder<Item, T> holder = ITEMS.register(name, supplier);
        CREATIVE_ORDER.add(holder);
        return holder;
    }

    static DeferredHolder<Item, BlockItem> blockItem(String name, DeferredHolder<Block, ? extends Block> block) {
        DeferredHolder<Item, BlockItem> holder = ITEMS.register(name,
                () -> new BlockItem(block.get(), new Item.Properties()));
        CREATIVE_ORDER.add(holder);
        return holder;
    }

    private static DeferredHolder<Item, HazmatArmorItem> armor(String name, ArmorItem.Type type) {
        return item(name, () -> new HazmatArmorItem(ModArmorMaterials.HAZMAT, type,
                new Item.Properties().durability(type.getDurability(10))));
    }
}
