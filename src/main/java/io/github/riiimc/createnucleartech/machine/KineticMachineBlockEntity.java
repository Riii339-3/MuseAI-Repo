package io.github.riiimc.createnucleartech.machine;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import io.github.riiimc.createnucleartech.machine.menu.MachineMenu;
import io.github.riiimc.createnucleartech.util.CNTUtil;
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
import org.jetbrains.annotations.Nullable;

/**
 * Base for machines that are driven by Create's kinetic network (SU).
 *
 * <p>Inherits {@link KineticBlockEntity} so that rotation propagation, stress and goggle info come from
 * Create itself; storage and the menu are provided by {@link MachineInventory}.
 */
public abstract class KineticMachineBlockEntity extends KineticBlockEntity implements IMachineHost, MenuProvider {

    protected final MachineInventory machine;

    protected KineticMachineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, int slots,
            int[] tanks) {
        this(type, pos, state, slots, tanks, null);
    }

    protected KineticMachineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, int slots,
            int[] tanks, boolean[] inputTanks) {
        super(type, pos, state);
        this.machine = new MachineInventory(slots, tanks, inputTanks, this::onContentsChanged);
        setLazyTickRate(20);
    }

    protected void onContentsChanged() {
        setChanged();
        if (level != null && !level.isClientSide) {
            sendData();
        }
    }

    @Override
    public MachineInventory getMachine() {
        return machine;
    }

    @Override
    public int getInputSlots() {
        return Math.max(1, machine.items.getSlots() - outputSlots());
    }

    /** Number of trailing slots that are outputs. */
    protected int outputSlots() {
        return Math.max(0, machine.items.getSlots() - 1);
    }

    @Override
    public Component getMachineTitle() {
        return Component.translatable(getBlockState().getBlock().getDescriptionId());
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        // no Create behaviours required
    }

    /** True when the machine is turning fast enough and not overstressed. */
    public boolean isOperational(float minRpm) {
        return Math.abs(getSpeed()) >= minRpm && !isOverStressed();
    }

    /** 0..1 progress scaling with rotation speed, used for processing speed. */
    public float speedFactor(float minRpm, float optimumRpm) {
        float speed = Math.abs(getSpeed());
        if (speed < minRpm) {
            return 0;
        }
        return Math.min(2.0f, speed / Math.max(1.0f, optimumRpm));
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        machine.save(registries, tag);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        machine.load(registries, tag);
    }

    @Override
    public void destroy() {
        if (level != null) {
            CNTUtil.dropContents(level, worldPosition, machine.items);
        }
        super.destroy();
    }

    // --- menu -------------------------------------------------------------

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
