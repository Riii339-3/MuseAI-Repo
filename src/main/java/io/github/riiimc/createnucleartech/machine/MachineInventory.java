package io.github.riiimc.createnucleartech.machine;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.items.ItemStackHandler;

/**
 * Shared storage block for machines: item slots, fluid tanks and progress.
 *
 * <p>Used both by {@link MachineBlockEntity} (plain {@code BlockEntity}) and by
 * {@code KineticMachineBlockEntity} (Create's {@code KineticBlockEntity}), so the logic only exists once.
 */
public class MachineInventory {

    public final ItemStackHandler items;
    public final List<FluidTank> tanks = new ArrayList<>();
    private final List<Boolean> tankIsInput = new ArrayList<>();
    private final Runnable onChanged;
    private final IFluidHandler tankHandler = new MultiTankHandler();

    private int progress;
    private int maxProgress = 1;

    public MachineInventory(int slots, int[] tankCapacities, Runnable onChanged) {
        this(slots, tankCapacities, null, onChanged);
    }

    public MachineInventory(int slots, int[] tankCapacities, boolean[] inputTanks, Runnable onChanged) {
        this.onChanged = onChanged;
        this.items = new ItemStackHandler(slots) {
            @Override
            protected void onContentsChanged(int slot) {
                MachineInventory.this.changed();
            }
        };
        for (int i = 0; i < tankCapacities.length; i++) {
            if (tankCapacities[i] <= 0) {
                continue;
            }
            boolean input = inputTanks == null || i >= inputTanks.length || inputTanks[i];
            FluidTank tank = new FluidTank(tankCapacities[i]) {
                @Override
                protected void onContentsChanged() {
                    MachineInventory.this.changed();
                }
            };
            tanks.add(tank);
            tankIsInput.add(input);
        }
    }

    public void changed() {
        if (onChanged != null) {
            onChanged.run();
        }
    }

    // --- fluids -----------------------------------------------------------

    public void setTankFilter(int index, Predicate<FluidStack> filter) {
        if (index >= 0 && index < tanks.size()) {
            FluidTank old = tanks.get(index);
            FluidTank replacement = new FluidTank(old.getCapacity(), filter) {
                @Override
                protected void onContentsChanged() {
                    MachineInventory.this.changed();
                }
            };
            replacement.setFluid(old.getFluid().copy());
            tanks.set(index, replacement);
        }
    }

    public IFluidHandler tankHandler() {
        return tankHandler;
    }

    public FluidTank tank(int index) {
        return index >= 0 && index < tanks.size() ? tanks.get(index) : null;
    }

    public boolean isInputTank(int index) {
        return index >= 0 && index < tankIsInput.size() && tankIsInput.get(index);
    }

    /** Amount of the given fluid buffered across all tanks (ignores components). */
    public int amountOf(FluidStack stack) {
        int total = 0;
        for (FluidTank tank : tanks) {
            if (FluidStack.isSameFluidSameComponents(tank.getFluid(), stack)) {
                total += tank.getFluidAmount();
            }
        }
        return total;
    }

    /** Drains the given amount of a fluid from all tanks, returns the drained amount. */
    public int drain(FluidStack stack, int amount, boolean simulate) {
        int remaining = amount;
        for (FluidTank tank : tanks) {
            if (remaining <= 0) {
                break;
            }
            if (FluidStack.isSameFluidSameComponents(tank.getFluid(), stack)) {
                FluidStack drained = tank.drain(remaining, simulate ? IFluidHandler.FluidAction.SIMULATE
                        : IFluidHandler.FluidAction.EXECUTE);
                remaining -= drained.getAmount();
            }
        }
        return amount - remaining;
    }

    /** Fills the given fluid into the first compatible tank. */
    public int fill(FluidStack stack, boolean simulate) {
        for (int i = 0; i < tanks.size(); i++) {
            if (!tankIsInput.get(i)) {
                continue;
            }
            int filled = tanks.get(i).fill(stack, simulate ? IFluidHandler.FluidAction.SIMULATE
                    : IFluidHandler.FluidAction.EXECUTE);
            if (filled > 0) {
                return filled;
            }
        }
        return 0;
    }

    // --- items ------------------------------------------------------------

    public ItemStack getStack(int slot) {
        return items.getStackInSlot(slot);
    }

    public void setStack(int slot, ItemStack stack) {
        items.setStackInSlot(slot, stack);
    }

    /** Inserts into the given output slot range, merging stacks; returns the remainder. */
    public ItemStack insertInto(ItemStack stack, int fromSlot, int toSlot) {
        ItemStack remaining = stack;
        for (int i = fromSlot; i < toSlot && !remaining.isEmpty(); i++) {
            remaining = items.insertItem(i, remaining, false);
        }
        return remaining;
    }

    // --- progress ---------------------------------------------------------

    public int getProgress() {
        return progress;
    }

    public int getMaxProgress() {
        return maxProgress;
    }

    public void setMaxProgress(int maxProgress) {
        this.maxProgress = Math.max(1, maxProgress);
    }

    public void setProgress(int progress) {
        this.progress = progress;
    }

    public void tickProgress() {
        this.progress++;
    }

    public void resetProgress() {
        this.progress = 0;
    }

    public boolean isRunning() {
        return progress > 0;
    }

    // --- serialisation ----------------------------------------------------

    public void save(HolderLookup.Provider registries, CompoundTag tag) {
        tag.put("Inventory", items.serializeNBT(registries));
        ListTag tanksTag = new ListTag();
        for (FluidTank tank : tanks) {
            CompoundTag tankTag = new CompoundTag();
            tank.writeToNBT(registries, tankTag);
            tanksTag.add(tankTag);
        }
        tag.put("Tanks", tanksTag);
        tag.putInt("Progress", progress);
        tag.putInt("MaxProgress", maxProgress);
    }

    public void load(HolderLookup.Provider registries, CompoundTag tag) {
        if (tag.contains("Inventory")) {
            items.deserializeNBT(registries, tag.getCompound("Inventory"));
        }
        if (tag.contains("Tanks")) {
            ListTag tanksTag = tag.getList("Tanks", Tag.TAG_COMPOUND);
            for (int i = 0; i < Math.min(tanksTag.size(), tanks.size()); i++) {
                tanks.get(i).readFromNBT(registries, tanksTag.getCompound(i));
            }
        }
        progress = tag.getInt("Progress");
        maxProgress = Math.max(1, tag.getInt("MaxProgress"));
    }

    /** Combined capability view: fills go to input tanks, drains come from output tanks. */
    private final class MultiTankHandler implements IFluidHandler {

        @Override
        public int getTanks() {
            return tanks.size();
        }

        @Override
        public FluidStack getFluidInTank(int tank) {
            return tank >= 0 && tank < tanks.size() ? tanks.get(tank).getFluid() : FluidStack.EMPTY;
        }

        @Override
        public int getTankCapacity(int tank) {
            return tank >= 0 && tank < tanks.size() ? tanks.get(tank).getCapacity() : 0;
        }

        @Override
        public boolean isFluidValid(int tank, FluidStack stack) {
            return tank >= 0 && tank < tanks.size() && tankIsInput.get(tank)
                    && tanks.get(tank).isFluidValid(stack);
        }

        @Override
        public int fill(FluidStack resource, FluidAction action) {
            if (resource.isEmpty()) {
                return 0;
            }
            for (int i = 0; i < tanks.size(); i++) {
                if (!tankIsInput.get(i)) {
                    continue;
                }
                int filled = tanks.get(i).fill(resource, action);
                if (filled > 0) {
                    return filled;
                }
            }
            return 0;
        }

        @Override
        public FluidStack drain(FluidStack resource, FluidAction action) {
            if (resource.isEmpty()) {
                return FluidStack.EMPTY;
            }
            for (int i = 0; i < tanks.size(); i++) {
                if (tankIsInput.get(i)) {
                    continue;
                }
                if (FluidStack.isSameFluidSameComponents(tanks.get(i).getFluid(), resource)) {
                    return tanks.get(i).drain(resource.getAmount(), action);
                }
            }
            return FluidStack.EMPTY;
        }

        @Override
        public FluidStack drain(int maxDrain, FluidAction action) {
            for (int i = 0; i < tanks.size(); i++) {
                if (tankIsInput.get(i) || tanks.get(i).getFluid().isEmpty()) {
                    continue;
                }
                return tanks.get(i).drain(maxDrain, action);
            }
            return FluidStack.EMPTY;
        }
    }
}
