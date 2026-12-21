package io.github.riiimc.createnucleartech.data;

import io.github.riiimc.createnucleartech.registry.ModFluids;
import io.github.riiimc.createnucleartech.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * In-code processing tables for the mod's own machines.
 *
 * <p>Only Create's standard recipe JSON types are data driven (see docs/DESIGN.md); the centrifuge and
 * reactor tables live here so that no custom recipe type has to be registered.
 */
public final class MachineProcesses {

    private MachineProcesses() {
    }

    // --- kinetic centrifuge ----------------------------------------------

    /** item in -> items out, gated by rotation speed. */
    public record KineticProcess(Item input, int inputCount, int minRpm, int time, List<ItemStack> outputs) {
    }

    private static final List<KineticProcess> KINETIC = new ArrayList<>();

    private static void kinetic(Item input, int count, int minRpm, int time, ItemStack... outputs) {
        KINETIC.add(new KineticProcess(input, count, minRpm, time, List.of(outputs)));
    }

    public static KineticProcess findKinetic(ItemStack stack) {
        for (KineticProcess process : KINETIC) {
            if (stack.is(process.input()) && stack.getCount() >= process.inputCount()) {
                return process;
            }
        }
        return null;
    }

    public static List<KineticProcess> kineticProcesses() {
        return KINETIC;
    }

    // --- gas centrifuge --------------------------------------------------

    /** fluid in -> fluids + items out, gated by rotation speed. */
    public record GasProcess(Fluid input, int inputAmount, int minRpm, int time,
            List<FluidStack> fluidOutputs, List<ItemStack> itemOutputs) {
    }

    private static final List<GasProcess> GAS = new ArrayList<>();

    private static void gas(Fluid input, int amount, int minRpm, int time, List<FluidStack> fluids,
            ItemStack... items) {
        GAS.add(new GasProcess(input, amount, minRpm, time, fluids, List.of(items)));
    }

    public static GasProcess findGas(FluidStack stack) {
        for (GasProcess process : GAS) {
            if (stack.getFluid() == process.input() && stack.getAmount() >= process.inputAmount()) {
                return process;
            }
        }
        return null;
    }

    /** Filled during common setup, once items are available. */
    public static void bootstrap() {
        if (!KINETIC.isEmpty()) {
            return;
        }

        // wipe output, keep it simple: spent fuel reprocessing
        kinetic(ModItems.DEPLETED_FUEL_ROD.get(), 1, 96, 240,
                new ItemStack(ModItems.URANIUM_POWDER.get(), 2),
                new ItemStack(ModItems.PLUTONIUM_239_POWDER.get(), 1),
                new ItemStack(ModItems.DEPLETED_URANIUM_POWDER.get(), 1));
        kinetic(ModItems.RADIOACTIVE_WASTE.get(), 1, 128, 200,
                new ItemStack(ModItems.TECHNETIUM_99_POWDER.get(), 1),
                new ItemStack(ModItems.URANIUM_POWDER.get(), 1));
        kinetic(ModItems.MOX_FUEL_ROD.get(), 1, 128, 300,
                new ItemStack(ModItems.PLUTONIUM_239_POWDER.get(), 2),
                new ItemStack(ModItems.URANIUM_POWDER.get(), 2));
        kinetic(ModItems.URANIUM_POWDER.get(), 1, 160, 260,
                new ItemStack(ModItems.DEPLETED_URANIUM_POWDER.get(), 1),
                new ItemStack(ModItems.URANIUM_POWDER.get(), 1));
        kinetic(ModItems.YELLOWCAKE.get(), 1, 96, 160,
                new ItemStack(ModItems.URANIUM_POWDER.get(), 2));
        kinetic(ModItems.SCHRABIDIUM_CRYSTAL.get(), 1, 192, 400,
                new ItemStack(ModItems.SCHRABIDIUM_NUGGET.get(), 6),
                new ItemStack(ModItems.DESH_NUGGET.get(), 1));

        // gas separation (cascade: one stage only enriches a little)
        gas(ModFluids.UF6.still.get(), 1000, 128, 200,
                List.of(new FluidStack(ModFluids.UF6_ENRICHED.still.get(), 100),
                        new FluidStack(ModFluids.UF6_DEPLETED.still.get(), 900)));
        gas(ModFluids.UF6_DEPLETED.still.get(), 1000, 128, 200,
                List.of(new FluidStack(ModFluids.UF6.still.get(), 150),
                        new FluidStack(ModFluids.SULFURIC_ACID.still.get(), 50)));
        gas(ModFluids.PUF6.still.get(), 1000, 160, 240,
                List.of(new FluidStack(ModFluids.UF6_DEPLETED.still.get(), 400)),
                new ItemStack(ModItems.PLUTONIUM_239_POWDER.get(), 2));
        gas(Fluids.WATER, 1000, 128, 300,
                List.of(new FluidStack(ModFluids.HEAVY_WATER.still.get(), 100)));
        gas(ModFluids.HEAVY_WATER.still.get(), 1000, 160, 300,
                List.of(new FluidStack(ModFluids.TRITIUM.still.get(), 100),
                        new FluidStack(Fluids.WATER, 800)));
    }
}
