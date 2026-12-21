package io.github.riiimc.createnucleartech.util;

import java.util.function.Supplier;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;

/**
 * Adapts a NeoForge {@link IItemHandler} to the vanilla {@link Container} interface so that
 * {@link net.minecraft.world.inventory.Slot}s can be built on top of it.
 *
 * <p>The handler is looked up lazily through a supplier: the client screen may be created before the block
 * entity is available, in which case the container simply reports empty slots.
 */
public class ItemHandlerContainer implements Container {

    private final Supplier<? extends IItemHandler> handler;
    private final int size;

    public ItemHandlerContainer(Supplier<? extends IItemHandler> handler, int size) {
        this.handler = handler;
        this.size = size;
    }

    public static ItemHandlerContainer of(ItemStackHandler handler) {
        return new ItemHandlerContainer(() -> handler, handler.getSlots());
    }

    private IItemHandler handler() {
        IItemHandler h = handler.get();
        return h == null ? new ItemStackHandler(0) : h;
    }

    @Override
    public int getContainerSize() {
        return size;
    }

    @Override
    public boolean isEmpty() {
        for (int i = 0; i < size; i++) {
            if (!getItem(i).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public ItemStack getItem(int slot) {
        IItemHandler h = handler();
        return slot < h.getSlots() ? h.getStackInSlot(slot) : ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        IItemHandler h = handler();
        if (slot >= h.getSlots()) {
            return ItemStack.EMPTY;
        }
        ItemStack extracted = h.extractItem(slot, amount, false);
        return extracted;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        IItemHandler h = handler();
        if (slot >= h.getSlots()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = h.getStackInSlot(slot);
        h.setStackInSlot(slot, ItemStack.EMPTY);
        return stack;
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        IItemHandler h = handler();
        if (slot < h.getSlots()) {
            h.setStackInSlot(slot, stack);
        }
    }

    @Override
    public void setChanged() {
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public void clearContent() {
        IItemHandler h = handler();
        for (int i = 0; i < h.getSlots(); i++) {
            h.setStackInSlot(i, ItemStack.EMPTY);
        }
    }
}
