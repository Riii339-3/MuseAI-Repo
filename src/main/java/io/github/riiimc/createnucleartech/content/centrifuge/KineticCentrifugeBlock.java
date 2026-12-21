package io.github.riiimc.createnucleartech.content.centrifuge;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.kinetics.base.HorizontalKineticBlock;
import com.simibubi.create.foundation.block.IBE;
import io.github.riiimc.createnucleartech.machine.menu.MachineMenu;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public class KineticCentrifugeBlock extends HorizontalKineticBlock
        implements IBE<KineticCentrifugeBlockEntity> {

    public static final MapCodec<KineticCentrifugeBlock> CODEC = simpleCodec(KineticCentrifugeBlock::new);

    public KineticCentrifugeBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends HorizontalKineticBlock> codec() {
        return CODEC;
    }

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(HORIZONTAL_FACING).getAxis();
    }

    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction face) {
        return face.getAxis() == getRotationAxis(state);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hitResult) {
        KineticCentrifugeBlockEntity be = getBlockEntity(level, pos);
        if (be != null) {
            if (!level.isClientSide) {
                MachineMenu.open(player, be);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    @Override
    public Class<KineticCentrifugeBlockEntity> getBlockEntityClass() {
        return KineticCentrifugeBlockEntity.class;
    }

    @Override
    public BlockEntityType<? extends KineticCentrifugeBlockEntity> getBlockEntityType() {
        return ModBlockEntities.KINETIC_CENTRIFUGE.get();
    }
}
