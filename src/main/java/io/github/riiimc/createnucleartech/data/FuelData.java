package io.github.riiimc.createnucleartech.data;

import io.github.riiimc.createnucleartech.registry.ModItems;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Reactor fuel table. A fuel rod is a single use item: it burns for {@code burnTicks} and leaves
 * {@code spent} behind.
 */
public final class FuelData {

    public record Fuel(int burnTicks, int heat, ItemStack spent) {
    }

    private static final Map<Item, Fuel> FUELS = new LinkedHashMap<>();

    private FuelData() {
    }

    public static void bootstrap() {
        if (!FUELS.isEmpty()) {
            return;
        }
        FUELS.put(ModItems.URANIUM_FUEL_ROD.get(),
                new Fuel(4800, 120, new ItemStack(ModItems.DEPLETED_FUEL_ROD.get())));
        FUELS.put(ModItems.ENRICHED_URANIUM_FUEL_ROD.get(),
                new Fuel(6000, 320, new ItemStack(ModItems.DEPLETED_FUEL_ROD.get(), 2)));
        FUELS.put(ModItems.PLUTONIUM_FUEL_ROD.get(),
                new Fuel(4800, 520, new ItemStack(ModItems.DEPLETED_FUEL_ROD.get(), 2)));
        FUELS.put(ModItems.MOX_FUEL_ROD.get(),
                new Fuel(7200, 420, new ItemStack(ModItems.DEPLETED_FUEL_ROD.get(), 2)));
        FUELS.put(ModItems.TRITIUM_CELL.get(),
                new Fuel(2400, 700, new ItemStack(ModItems.RADIOACTIVE_WASTE.get())));
    }

    public static Fuel get(ItemStack stack) {
        return stack.isEmpty() ? null : FUELS.get(stack.getItem());
    }

    public static boolean isFuel(ItemStack stack) {
        return get(stack) != null;
    }

    public static Map<Item, Fuel> all() {
        return FUELS;
    }
}
