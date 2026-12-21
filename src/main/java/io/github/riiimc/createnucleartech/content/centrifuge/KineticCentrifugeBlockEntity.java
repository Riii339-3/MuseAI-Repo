package io.github.riiimc.createnucleartech.content.centrifuge;

import io.github.riiimc.createnucleartech.data.MachineProcesses;
import io.github.riiimc.createnucleartech.machine.KineticMachineBlockEntity;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Kinetic Centrifuge: rotational speed separates solid mixtures (spent fuel reprocessing, dust
 * classification). Consumes stress; faster rotation means faster processing.
 */
public class KineticCentrifugeBlockEntity extends KineticMachineBlockEntity {

    public static final int SLOT_INPUT = 0;
    public static final int SLOTS = 4;

    public KineticCentrifugeBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.KINETIC_CENTRIFUGE.get(), pos, state);
    }

    public KineticCentrifugeBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state, SLOTS, new int[0]);
    }

    @Override
    protected int outputSlots() {
        return SLOTS - 1;
    }

    @Override
    public float calculateStressApplied() {
        float impact = 8.0f;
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
        ItemStack input = machine.getStack(SLOT_INPUT);
        MachineProcesses.KineticProcess process = MachineProcesses.findKinetic(input);
        if (process == null || !isOperational(process.minRpm())) {
            machine.resetProgress();
            return;
        }
        machine.setMaxProgress(process.time());
        machine.tickProgress();
        if (machine.getProgress() < machine.getMaxProgress()) {
            return;
        }
        // check output room
        for (ItemStack output : process.outputs()) {
            ItemStack copy = output.copy();
            for (int i = 1; i < SLOTS; i++) {
                copy = machine.items.insertItem(i, copy, true);
            }
            if (!copy.isEmpty()) {
                machine.resetProgress();
                return;
            }
        }
        input.shrink(process.inputCount());
        if (input.isEmpty()) {
            machine.setStack(SLOT_INPUT, ItemStack.EMPTY);
        } else {
            machine.setStack(SLOT_INPUT, input);
        }
        for (ItemStack output : process.outputs()) {
            machine.insertInto(output.copy(), 1, SLOTS);
        }
        machine.resetProgress();
        setChanged();
    }
}
