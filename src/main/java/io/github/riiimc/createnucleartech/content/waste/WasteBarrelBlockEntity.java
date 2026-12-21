package io.github.riiimc.createnucleartech.content.waste;

import io.github.riiimc.createnucleartech.machine.MachineBlockEntity;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** Concrete waste barrel: stores up to 27 stacks of highly radioactive junk. */
public class WasteBarrelBlockEntity extends MachineBlockEntity {

    public static final int SLOTS = 27;

    public WasteBarrelBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.WASTE_BARREL.get(), pos, state);
    }

    public WasteBarrelBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state, SLOTS, new int[0]);
    }

    @Override
    public int getInputSlots() {
        return SLOTS;
    }
}
