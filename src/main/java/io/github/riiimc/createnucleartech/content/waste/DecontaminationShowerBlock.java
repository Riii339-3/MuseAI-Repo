package io.github.riiimc.createnucleartech.content.waste;

import com.mojang.serialization.MapCodec;
import io.github.riiimc.createnucleartech.machine.FacingMachineBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

public class DecontaminationShowerBlock extends FacingMachineBlock {

    public static final MapCodec<DecontaminationShowerBlock> CODEC =
            simpleCodec(DecontaminationShowerBlock::new);

    public DecontaminationShowerBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DecontaminationShowerBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
            BlockEntityType<T> type) {
        return level.isClientSide ? null : (lvl, pos, st, be) -> {
            if (be instanceof DecontaminationShowerBlockEntity shower) {
                shower.tick();
            }
        };
    }
}
