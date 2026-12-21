package io.github.riiimc.createnucleartech.content.reactor;

import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import io.github.riiimc.createnucleartech.registry.ModBlocks;
import io.github.riiimc.createnucleartech.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Chicago Pile: a 3x3x3 graphite stack around the controller. Graphite moderates, control rods throttle.
 * Burning natural uranium here breeds weapons grade plutonium - the graphite pile is the only source of
 * Pu-239 in the early game.
 */
public class ChicagoPileControllerBlockEntity extends AbstractReactorBlockEntity {

    public static final int FUEL_SLOTS = 6;

    public ChicagoPileControllerBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.CHICAGO_PILE.get(), pos, state);
    }

    public ChicagoPileControllerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state, FUEL_SLOTS, 3);
    }

    @Override
    protected boolean checkStructure() {
        Level level = getLevel();
        if (level == null) {
            return false;
        }
        int moderators = 0;
        int rods = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    BlockState state = level.getBlockState(worldPosition.offset(dx, dy, dz));
                    if (state.is(ModBlocks.GRAPHITE_MODERATOR.get())) {
                        moderators++;
                    } else if (state.is(ModBlocks.CONTROL_ROD.get())) {
                        rods++;
                    } else {
                        return false;
                    }
                }
            }
        }
        controlRods = rods;
        return moderators + rods >= 26;
    }

    private int controlRods;

    public int getControlRods() {
        return controlRods;
    }

    @Override
    protected float outputMultiplier() {
        // control rods soak neutrons: more rods -> less output (and less heat)
        return Math.max(0.25f, 1.0f - controlRods * 0.09f);
    }

    @Override
    protected void onFuelConsumed(io.github.riiimc.createnucleartech.data.FuelData.Fuel fuel) {
        // breeding: natural uranium leaves plutonium behind
        machine.insertInto(new ItemStack(ModItems.PLUTONIUM_239_POWDER.get(), 1), outputStart(),
                machine.items.getSlots());
        if (level != null && level.random.nextFloat() < 0.15f) {
            machine.insertInto(new ItemStack(ModItems.TECHNETIUM_99_POWDER.get(), 1), outputStart(),
                    machine.items.getSlots());
        }
    }

    @Override
    protected float meltdownTemperature() {
        return 1200.0f;
    }
}
