package io.github.riiimc.createnucleartech.util;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.items.ItemStackHandler;

/** Small shared helpers. */
public final class CNTUtil {

    private CNTUtil() {
    }

    public static Component text(String key, Object... args) {
        return Component.translatable(key, args);
    }

    public static Component styled(String key, ChatFormatting color, Object... args) {
        return Component.translatable(key, args).withStyle(color);
    }

    /** Drops every stack of the given handler into the world. */
    public static void dropContents(Level level, BlockPos pos, ItemStackHandler handler) {
        if (level.isClientSide || handler == null) {
            return;
        }
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack stack = handler.getStackInSlot(i);
            if (!stack.isEmpty()) {
                Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
                handler.setStackInSlot(i, ItemStack.EMPTY);
            }
        }
    }

    public static CompoundTag saveHandler(ItemStackHandler handler, HolderLookup.Provider registries) {
        return handler.serializeNBT(registries);
    }

    public static void loadHandler(ItemStackHandler handler, CompoundTag tag, HolderLookup.Provider registries) {
        handler.deserializeNBT(registries, tag);
    }

    /** True when the given tank content matches one of the stacks. */
    public static boolean containsFluid(List<FluidStack> stacks, FluidStack stack) {
        for (FluidStack candidate : stacks) {
            if (FluidStack.isSameFluidSameComponents(candidate, stack)) {
                return true;
            }
        }
        return false;
    }

    public static <T extends BlockEntity> T find(Level level, BlockPos pos, Class<T> type) {
        BlockEntity be = level.getBlockEntity(pos);
        return type.isInstance(be) ? type.cast(be) : null;
    }

    /** Direction-agnostic horizontal offset helper used by structure scans. */
    public static BlockPos offset(BlockPos origin, int dx, int dy, int dz) {
        return origin.offset(dx, dy, dz);
    }
}
