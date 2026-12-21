package io.github.riiimc.createnucleartech.content.centrifuge;

import io.github.riiimc.createnucleartech.data.MachineProcesses;
import io.github.riiimc.createnucleartech.machine.KineticMachineBlockEntity;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;

/**
 * Gas Centrifuge: isotope separation of UF6 / PuF6 / heavy water.
 *
 * <p>One stage enriches very little (see {@link MachineProcesses}), which forces players to build a
 * cascade of several centrifuges - the intended progression gate for HEU.
 */
public class GasCentrifugeBlockEntity extends KineticMachineBlockEntity {

    public static final int TANK_INPUT = 0;
    public static final int TANK_ENRICHED = 1;
    public static final int TANK_DEPLETED = 2;

    public GasCentrifugeBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.GAS_CENTRIFUGE.get(), pos, state);
    }

    public GasCentrifugeBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state, 2, new int[]{8000, 4000, 8000}, new boolean[]{true, false, false});
    }

    @Override
    protected int outputSlots() {
        return 1;
    }

    @Override
    public float calculateStressApplied() {
        float impact = 16.0f;
        this.lastStressApplied = impact;
        return impact;
    }

    @Override
    public void tick() {
        super.tick();
        if (level == null || level.isClientSide) {
            return;
        }
        process();
    }

    /**
     * One processing step. Called from {@link #tick()} and directly by the test harness, which drives
     * the machine without a kinetic network.
     */
    public void process() {
        FluidTank input = machine.tank(TANK_INPUT);
        if (input == null) {
            return;
        }
        FluidStack stack = input.getFluid();
        MachineProcesses.GasProcess process = MachineProcesses.findGas(stack);
        if (process == null || !isOperational(process.minRpm())) {
            machine.resetProgress();
            return;
        }
        if (!canOutput(process)) {
            machine.resetProgress();
            return;
        }
        machine.setMaxProgress(process.time());
        machine.tickProgress();
        if (machine.getProgress() < machine.getMaxProgress()) {
            return;
        }
        input.drain(process.inputAmount(), IFluidHandler.FluidAction.EXECUTE);
        int index = 1;
        for (FluidStack fluidOutput : process.fluidOutputs()) {
            FluidTank tank = machine.tank(index);
            if (tank != null) {
                tank.fill(fluidOutput, IFluidHandler.FluidAction.EXECUTE);
            }
            index++;
        }
        for (ItemStack itemOutput : process.itemOutputs()) {
            machine.insertInto(itemOutput.copy(), 0, machine.items.getSlots());
        }
        machine.resetProgress();
        setChanged();
    }

    private boolean canOutput(MachineProcesses.GasProcess process) {
        int index = 1;
        for (FluidStack fluidOutput : process.fluidOutputs()) {
            FluidTank tank = machine.tank(index);
            if (tank != null && tank.fill(fluidOutput, IFluidHandler.FluidAction.SIMULATE) <= 0) {
                return false;
            }
            index++;
        }
        for (ItemStack itemOutput : process.itemOutputs()) {
            ItemStack copy = itemOutput.copy();
            for (int i = 0; i < machine.items.getSlots(); i++) {
                copy = machine.items.insertItem(i, copy, true);
            }
            if (!copy.isEmpty()) {
                return false;
            }
        }
        return true;
    }
}
