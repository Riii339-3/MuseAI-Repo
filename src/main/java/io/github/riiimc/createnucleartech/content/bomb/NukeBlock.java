package io.github.riiimc.createnucleartech.content.bomb;

import com.mojang.serialization.MapCodec;
import io.github.riiimc.createnucleartech.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;

/**
 * A bomb block. Right click with flint and steel / an explosive charge to prime it; the fuse is 10 s.
 */
public class NukeBlock extends BaseEntityBlock {

    private final NukeStage stage;
    private final MapCodec<NukeBlock> codec;

    public NukeBlock(Properties properties, NukeStage stage) {
        super(properties);
        this.stage = stage;
        this.codec = simpleCodec(p -> new NukeBlock(p, stage));
    }

    public static Function<Properties, NukeBlock> factory(NukeStage stage) {
        return properties -> new NukeBlock(properties, stage);
    }

    public NukeStage getStage() {
        return stage;
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return codec;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new NukeBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
            BlockEntityType<T> type) {
        return level.isClientSide ? null : (lvl, pos, st, be) -> {
            if (be instanceof NukeBlockEntity nuke) {
                nuke.tick();
            }
        };
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
            Player player, InteractionHand hand, BlockHitResult hitResult) {
        boolean igniter = stack.is(Items.FLINT_AND_STEEL) || stack.is(ModItems.EXPLOSIVE_CHARGE.get())
                || stack.is(Items.FIRE_CHARGE) || stack.is(ModItems.RAD_AWAY.get());
        if (!igniter) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof NukeBlockEntity nuke) {
            nuke.setStage(stage);
            nuke.prime();
            if (stack.is(Items.FLINT_AND_STEEL)) {
                stack.hurtAndBreak(1, player, net.minecraft.world.entity.EquipmentSlot.MAINHAND);
            } else if (!player.getAbilities().instabuild) {
                stack.shrink(1);
            }
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hitResult) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof NukeBlockEntity nuke) {
            nuke.setStage(stage);
            nuke.prime();
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, net.minecraft.world.level.block.Block block,
            BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (!level.isClientSide && level.hasNeighborSignal(pos)
                && level.getBlockEntity(pos) instanceof NukeBlockEntity nuke) {
            nuke.setStage(stage);
            nuke.prime();
        }
    }
}
