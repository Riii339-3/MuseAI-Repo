package io.github.riiimc.createnucleartech.content.waste;

import io.github.riiimc.createnucleartech.machine.IAlarmSource;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import io.github.riiimc.createnucleartech.registry.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Reactor alarm: scans the surrounding reactors and raises a redstone signal plus a klaxon when one of
 * them is overheating.
 */
public class ReactorAlarmBlockEntity extends BlockEntity {

    public static final int RADIUS = 12;

    private int alarmLevel;
    private int soundCooldown;

    public ReactorAlarmBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.REACTOR_ALARM.get(), pos, state);
    }

    public ReactorAlarmBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    private int ticks;

    public void tick() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (++ticks % 20 != 0) {
            return;
        }
        int found = 0;
        for (BlockPos pos : BlockPos.betweenClosed(worldPosition.offset(-RADIUS, -RADIUS, -RADIUS),
                worldPosition.offset(RADIUS, RADIUS, RADIUS))) {
            BlockEntity be = level.getBlockEntity(pos);
            if (be instanceof IAlarmSource source) {
                found = Math.max(found, source.getAlarmLevel());
            }
        }
        if (found != alarmLevel) {
            alarmLevel = found;
            setChanged();
            level.setBlock(worldPosition,
                    getBlockState().setValue(ReactorAlarmBlock.POWER, Math.min(15, found * 7)), 3);
        }
        if (alarmLevel > 0 && soundCooldown-- <= 0) {
            soundCooldown = alarmLevel > 1 ? 20 : 60;
            level.playSound(null, worldPosition, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.BLOCKS, 1.5f,
                    alarmLevel > 1 ? 0.6f : 1.0f);
        }
    }

    public int getAlarmLevel() {
        return alarmLevel;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Alarm", alarmLevel);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        alarmLevel = tag.getInt("Alarm");
    }

    public static boolean isAlarmBlock(BlockState state) {
        return state.is(ModBlocks.REACTOR_ALARM.get());
    }
}
