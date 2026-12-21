package io.github.riiimc.createnucleartech.content.centrifuge;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.kinetics.base.KineticBlock;
import com.simibubi.create.foundation.block.IBE;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import io.github.riiimc.createnucleartech.machine.menu.MachineMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.fluids.FluidUtil;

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
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
            Player player, InteractionHand hand, BlockHitResult hitResult) {
        if (!stack.isEmpty()) {
            GasCentrifugeBlockEntity be = getBlockEntity(level, pos);
            if (be != null && FluidUtil.interactWithFluidHandler(player, hand, be.getMachine().tankHandler())) {
                return ItemInteractionResult.SUCCESS;
            }
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
            BlockHitResult hitResult) {
        GasCentrifugeBlockEntity be = getBlockEntity(level, pos);
        if (be != null) {
            if (!level.isClientSide) {
                MachineMenu.open(player, be);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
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
