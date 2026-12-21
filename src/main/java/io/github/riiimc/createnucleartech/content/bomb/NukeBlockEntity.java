package io.github.riiimc.createnucleartech.content.bomb;

import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** Bomb block entity: fuse countdown and detonation. */
public class NukeBlockEntity extends BlockEntity {

    private static final int FUSE_TICKS = 200;

    private int fuse = -1;
    private NukeStage stage = NukeStage.MK1;

    public NukeBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.NUKE.get(), pos, state);
    }

    public NukeBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public void setStage(NukeStage stage) {
        this.stage = stage;
        setChanged();
    }

    public NukeStage getStage() {
        return stage;
    }

    public boolean isPrimed() {
        return fuse >= 0;
    }

    public void prime() {
        if (fuse < 0) {
            fuse = FUSE_TICKS;
            setChanged();
            Level level = getLevel();
            if (level != null) {
                level.playSound(null, worldPosition, SoundEvents.TNT_PRIMED, SoundSource.BLOCKS, 2.0f, 0.7f);
            }
        }
    }

    public void tick() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (fuse < 0) {
            return;
        }
        fuse--;
        if (fuse % 20 == 0 && fuse > 0) {
            level.playSound(null, worldPosition, SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.BLOCKS, 1.2f,
                    1.4f);
        }
        if (fuse <= 0) {
            level.setBlock(worldPosition, Blocks.AIR.defaultBlockState(), 3);
            NuclearExplosion.explode(level, worldPosition, stage);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Fuse", fuse);
        tag.putString("Stage", stage.name());
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        fuse = tag.getInt("Fuse");
        stage = NukeStage.valueOf(tag.getString("Stage").isEmpty() ? "MK1" : tag.getString("Stage"));
    }
}
