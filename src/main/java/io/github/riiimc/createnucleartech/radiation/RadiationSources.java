package io.github.riiimc.createnucleartech.radiation;

import io.github.riiimc.createnucleartech.registry.ModBlocks;
import io.github.riiimc.createnucleartech.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

/**
 * Emission table: how much RAD per second a block / item contributes.
 *
 * <p>Kept in code (not JSON) because it is tightly coupled to the content set and is read every second
 * for every player - a plain hash map is the cheapest option.
 */
public final class RadiationSources {

    private static final Map<Block, Float> BLOCKS = new HashMap<>();
    private static final Map<Item, Float> ITEMS = new HashMap<>();

    private RadiationSources() {
    }

    public static void bootstrap() {
        if (!BLOCKS.isEmpty()) {
            return;
        }
        // blocks (dose per second at point blank)
        BLOCKS.put(ModBlocks.URANIUM_ORE.get(), 0.20f);
        BLOCKS.put(ModBlocks.DEEPSLATE_URANIUM_ORE.get(), 0.25f);
        BLOCKS.put(ModBlocks.URANIUM_BLOCK.get(), 0.60f);
        BLOCKS.put(ModBlocks.SCHRABIDIUM_BLOCK.get(), 6.0f);
        BLOCKS.put(ModBlocks.DESH_BLOCK.get(), 0.35f);
        BLOCKS.put(ModBlocks.RTG.get(), 0.40f);
        BLOCKS.put(ModBlocks.WASTE_BARREL.get(), 1.20f);

        // items
        ITEMS.put(ModItems.URANIUM_INGOT.get(), 0.06f);
        ITEMS.put(ModItems.URANIUM_POWDER.get(), 0.10f);
        ITEMS.put(ModItems.YELLOWCAKE.get(), 0.12f);
        ITEMS.put(ModItems.DEPLETED_URANIUM_INGOT.get(), 0.03f);
        ITEMS.put(ModItems.PLUTONIUM_239_INGOT.get(), 0.80f);
        ITEMS.put(ModItems.PLUTONIUM_239_POWDER.get(), 0.90f);
        ITEMS.put(ModItems.RTG_PELLET.get(), 1.20f);
        ITEMS.put(ModItems.TECHNETIUM_99_POWDER.get(), 0.50f);
        ITEMS.put(ModItems.URANIUM_FUEL_ROD.get(), 0.20f);
        ITEMS.put(ModItems.ENRICHED_URANIUM_FUEL_ROD.get(), 0.60f);
        ITEMS.put(ModItems.PLUTONIUM_FUEL_ROD.get(), 1.00f);
        ITEMS.put(ModItems.MOX_FUEL_ROD.get(), 0.70f);
        ITEMS.put(ModItems.DEPLETED_FUEL_ROD.get(), 1.80f);
        ITEMS.put(ModItems.TRITIUM_CELL.get(), 1.50f);
        ITEMS.put(ModItems.RADIOACTIVE_WASTE.get(), 1.40f);
        ITEMS.put(ModItems.SCHRABIDIUM_CRYSTAL.get(), 3.00f);
        ITEMS.put(ModItems.SCHRABIDIUM_INGOT.get(), 3.50f);
        ITEMS.put(ModItems.SCHRABIDIUM_NUGGET.get(), 0.40f);
        ITEMS.put(ModItems.DESH_INGOT.get(), 0.08f);
    }

    public static float blockEmission(Block block) {
        return BLOCKS.getOrDefault(block, 0.0f);
    }

    public static float itemEmission(ItemStack stack) {
        if (stack.isEmpty()) {
            return 0.0f;
        }
        return ITEMS.getOrDefault(stack.getItem(), 0.0f) * stack.getCount() * 0.5f;
    }

    public static float protection(Player player) {
        float reduction = 0.0f;
        for (ItemStack armor : player.getArmorSlots()) {
            if (armor.getItem() instanceof HazmatArmorItem) {
                reduction += 0.225f;
            }
        }
        return Math.min(0.90f, reduction);
    }
}
