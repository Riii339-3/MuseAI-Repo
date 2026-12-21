package io.github.riiimc.createnucleartech.content.centrifuge;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.kinetics.base.KineticBlock;
import com.simibubi.create.foundation.block.IBE;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** Vertical-axis gas centrifuge; stack them in a cascade to enrich uranium. */
public class GasCentrifugeBlock extends KineticBlock implements IBE<GasCentrifugeBlockEntity> {

    public static final MapCodec<GasCentrifugeBlock> CODEC = simpleCodec(GasCentrifugeBlock::new);

    public GasCentrifugeBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends KineticBlock> codec() {
        return CODEC;
    }

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return Direction.Axis.Y;
    }

    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction face) {
        return face.getAxis() == Direction.Axis.Y;
    }

    @Override
    public Class<GasCentrifugeBlockEntity> getBlockEntityClass() {
        return GasCentrifugeBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends GasCentrifugeBlockEntity> getBlockEntityType() {
        return ModBlockEntities.GAS_CENTRIFUGE.get();
    }
}
