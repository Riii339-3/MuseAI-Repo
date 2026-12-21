package io.github.riiimc.createnucleartech.content.reactor;

import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * ZIRNOX: single block gas cooled reactor. Cheap entry into nuclear power, prone to meltdown if the
 * water feed stops - it is the tutorial reactor.
 */
public class ZirnoxBlockEntity extends AbstractReactorBlockEntity {

    public ZirnoxBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.ZIRNOX.get(), pos, state);
    }

    public ZirnoxBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state, 2, 2);
    }

    @Override
    protected int waterPerSecond(int activeFuel) {
        return 30 * activeFuel;
    }

    @Override
    protected float meltdownTemperature() {
        return 900.0f;
    }
}
