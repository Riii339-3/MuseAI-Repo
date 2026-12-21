package io.github.riiimc.createnucleartech.content.reactor;

import com.mojang.serialization.MapCodec;
import io.github.riiimc.createnucleartech.machine.FacingMachineBlock;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Controller block for the two multiblock reactors. The specific entity type is chosen by the subclass.
 */
public abstract class ReactorControllerBlock extends FacingMachineBlock {

    private final BiFunction<BlockPos, BlockState, AbstractReactorBlockEntity> factory;
    private final java.util.function.Supplier<BlockEntityType<?>> typeSupplier;

    protected ReactorControllerBlock(Properties properties,
            BiFunction<BlockPos, BlockState, AbstractReactorBlockEntity> factory,
            java.util.function.Supplier<BlockEntityType<?>> typeSupplier) {
        super(properties);
        this.factory = factory;
        this.typeSupplier = typeSupplier;
    }

    public static class Chicago extends ReactorControllerBlock {
        public static final MapCodec<Chicago> CODEC = simpleCodec(Chicago::new);

        public Chicago(Properties properties) {
            super(properties, ChicagoPileControllerBlockEntity::new,
                    () -> ModBlockEntities.CHICAGO_PILE.get());
        }

        @Override
        protected MapCodec<? extends BaseEntityBlock> codec() {
            return CODEC;
        }
    }

    public static class Rbmk extends ReactorControllerBlock {
        public static final MapCodec<Rbmk> CODEC = simpleCodec(Rbmk::new);

        public Rbmk(Properties properties) {
            super(properties, RbmkControllerBlockEntity::new, () -> ModBlockEntities.RBMK_CONTROLLER.get());
        }

        @Override
        protected MapCodec<? extends BaseEntityBlock> codec() {
            return CODEC;
        }
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return factory.apply(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
            BlockEntityType<T> type) {
        return level.isClientSide ? null : (lvl, pos, st, be) -> {
            if (be instanceof AbstractReactorBlockEntity reactor) {
                reactor.tick();
            }
        };
    }
}
