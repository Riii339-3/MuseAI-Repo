package io.github.riiimc.createnucleartech.content.turbine;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import io.github.riiimc.createnucleartech.machine.IMachineHost;
import io.github.riiimc.createnucleartech.machine.MachineInventory;
import io.github.riiimc.createnucleartech.machine.menu.MachineMenu;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import io.github.riiimc.createnucleartech.registry.ModFluids;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import org.jetbrains.annotations.Nullable;

/**
 * Steam Turbine: the only SU producer of the nuclear chain.
 *
 * <p>Steam pressure (three density tiers) decides both rotation speed and stress capacity. Steam is
 * consumed at a constant rate, so the reactor side has to keep up with a steady supply.
 */
public class SteamTurbineBlockEntity extends GeneratingKineticBlockEntity
        implements IMachineHost, MenuProvider {

    /** RPM per steam tier (low / dense / superheated). */
    public static final float[] RPM = {32.0f, 64.0f, 128.0f};
    /** Stress capacity per steam tier. */
    public static final float[] CAPACITY = {512.0f, 1024.0f, 2048.0f};
    /** Steam consumed per tick, per tier (low / dense / superheated). */
    public static final int[] STEAM_PER_TICK = {2, 5, 10};

    private final MachineInventory machine;
    private int tier = -1;

    public SteamTurbineBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.STEAM_TURBINE.get(), pos, state);
    }

    public SteamTurbineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        this.machine = new MachineInventory(0, new int[]{8000}, new boolean[]{true}, this::onContentsChanged);
    }

    @Override
    public void addBehaviours(List<com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour> behaviours) {
    }

    @Override
    public void initialize() {
        super.initialize();
        if (!hasSource() || getGeneratedSpeed() > getTheoreticalSpeed()) {
            updateGeneratedRotation();
        }
    }

    @Override
    public float getGeneratedSpeed() {
        return tier < 0 ? 0.0f : RPM[tier];
    }

    @Override
    public float calculateAddedStressCapacity() {
        float capacity = tier < 0 ? 0.0f : CAPACITY[tier];
        this.lastCapacityProvided = capacity;
        return capacity;
    }

    @Override
    public float calculateStressApplied() {
        return 0.0f;
    }

    @Override
    public void tick() {
        super.tick();
        if (level == null || level.isClientSide) {
            return;
        }
        FluidTank tank = machine.tank(0);
        int newTier = tierOf(tank);
        if (newTier >= 0) {
            int demand = STEAM_PER_TICK[newTier];
            if (tank.getFluidAmount() >= demand) {
                tank.drain(demand, IFluidHandler.FluidAction.EXECUTE);
            } else {
                newTier = -1;
            }
        }
        if (newTier != tier) {
            tier = newTier;
            updateGeneratedRotation();
        }
    }

    private int tierOf(FluidTank tank) {
        var fluid = tank.getFluid();
        if (fluid.isEmpty()) {
            return -1;
        }
        var set = ModFluids.setOf(fluid.getFluid());
        if (set == null) {
            return -1;
        }
        if (set == ModFluids.SUPERHEATED_STEAM) {
            return 2;
        }
        if (set == ModFluids.DENSE_STEAM) {
            return 1;
        }
        return set == ModFluids.STEAM ? 0 : -1;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        machine.save(registries, tag);
        tag.putInt("SteamTier", tier);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        machine.load(registries, tag);
        tier = tag.getInt("SteamTier");
    }

    private void onContentsChanged() {
        setChanged();
    }

    @Override
    public MachineInventory getMachine() {
        return machine;
    }

    @Override
    public int getInputSlots() {
        return 0;
    }

    @Override
    public Component getMachineTitle() {
        return Component.translatable(getBlockState().getBlock().getDescriptionId());
    }

    @Override
    public Component getDisplayName() {
        return getMachineTitle();
    }

    @Nullable
    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player) {
        return MachineMenu.createServer(containerId, playerInventory, this);
    }
}
