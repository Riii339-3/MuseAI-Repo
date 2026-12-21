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
 * RBMK controller: modular channel reactor. Every {@code rbmk_fuel_channel} within a 7x7x7 box adds
 * throughput; {@code rbmk_control_rod} blocks throttle it.
 *
 * <p>Long irradiation runs breed schrabidium (and, rarely, desh) - the endgame material.
 */
public class RbmkControllerBlockEntity extends AbstractReactorBlockEntity {

    public static final int FUEL_SLOTS = 4;
    private int channels;
    private int rods;
    private int irradiation;

    public RbmkControllerBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.RBMK_CONTROLLER.get(), pos, state);
    }

    public RbmkControllerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state, FUEL_SLOTS, 4);
    }

    @Override
    protected boolean checkStructure() {
        Level level = getLevel();
        if (level == null) {
            return false;
        }
        int foundChannels = 0;
        int foundRods = 0;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    BlockState state = level.getBlockState(worldPosition.offset(dx, dy, dz));
                    if (state.is(ModBlocks.RBMK_FUEL_CHANNEL.get())) {
                        foundChannels++;
                    } else if (state.is(ModBlocks.RBMK_CONTROL_ROD.get())) {
                        foundRods++;
                    }
                }
            }
        }
        channels = foundChannels;
        rods = foundRods;
        return foundChannels >= 8;
    }

    @Override
    protected float outputMultiplier() {
        float base = Math.min(3.0f, 0.5f + channels * 0.06f);
        return Math.max(0.2f, base - rods * 0.07f);
    }

    @Override
    protected void onFuelConsumed(io.github.riiimc.createnucleartech.data.FuelData.Fuel fuel) {
        irradiation++;
        // schrabidium breeding: slow, expensive, and only in a well tuned RBMK
        if (irradiation >= 3) {
            irradiation = 0;
            machine.insertInto(new ItemStack(ModItems.SCHRABIDIUM_NUGGET.get(), 1), outputStart(),
                    machine.items.getSlots());
            if (level != null && level.random.nextFloat() < 0.2f) {
                machine.insertInto(new ItemStack(ModItems.DESH_NUGGET.get(), 1), outputStart(),
                        machine.items.getSlots());
            }
        }
        machine.insertInto(new ItemStack(ModItems.PLUTONIUM_239_POWDER.get(), 1), outputStart(),
                machine.items.getSlots());
    }

    @Override
    public float getEmission() {
        return super.getEmission() * 1.5f;
    }

    @Override
    protected float meltdownTemperature() {
        return 1400.0f;
    }

    public int getChannels() {
        return channels;
    }
}
