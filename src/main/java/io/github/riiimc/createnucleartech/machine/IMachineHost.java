package io.github.riiimc.createnucleartech.machine;

import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import org.jetbrains.annotations.Nullable;

/**
 * Everything the shared machine GUI / automation needs to know about a machine.
 */
public interface IMachineHost {

    MachineInventory getMachine();

    /** First {@code getInputSlots()} slots are inputs, the rest are outputs. */
    int getInputSlots();

    Component getMachineTitle();

    default ItemStackHandler getItemHandler() {
        return getMachine().items;
    }

    @Nullable
    default IFluidHandler getFluidHandler() {
        return getMachine().tanks.isEmpty() ? null : getMachine().tankHandler();
    }
}
