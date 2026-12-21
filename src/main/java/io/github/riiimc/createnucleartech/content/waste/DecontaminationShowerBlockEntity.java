package io.github.riiimc.createnucleartech.content.waste;

import io.github.riiimc.createnucleartech.machine.MachineBlockEntity;
import io.github.riiimc.createnucleartech.radiation.Radiation;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;

/** Decontamination shower: washes off RAD, consuming water. */
public class DecontaminationShowerBlockEntity extends MachineBlockEntity {

    public static final int WATER_PER_USE = 5;

    public DecontaminationShowerBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.DECONTAMINATION_SHOWER.get(), pos, state);
    }

    public DecontaminationShowerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state, 0, new int[]{4000}, new boolean[]{true});
    }

    @Override
    public int getInputSlots() {
        return 0;
    }

    @Override
    protected void serverTick(Level level, BlockPos pos, BlockState state) {
        if (runningTicks() % 10 != 0) {
            return;
        }
        FluidTank tank = machine.tank(0);
        if (tank == null || tank.getFluidAmount() < WATER_PER_USE) {
            return;
        }
        List<Player> players = level.getEntitiesOfClass(Player.class, new AABB(pos).inflate(1.5));
        for (Player player : players) {
            tank.drain(WATER_PER_USE, IFluidHandler.FluidAction.EXECUTE);
            Radiation.remove(player, 8.0f);
            if (level instanceof ServerLevel serverLevel && level.random.nextFloat() < 0.4f) {
                serverLevel.sendParticles(ParticleTypes.SPLASH, pos.getX() + 0.5, pos.getY() + 1.0,
                        pos.getZ() + 0.5, 6, 0.3, 0.3, 0.3, 0.02);
            }
        }
    }
}
