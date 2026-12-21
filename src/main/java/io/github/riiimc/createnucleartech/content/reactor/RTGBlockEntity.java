package io.github.riiimc.createnucleartech.content.reactor;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import io.github.riiimc.createnucleartech.machine.IMachineHost;
import io.github.riiimc.createnucleartech.machine.MachineInventory;
import io.github.riiimc.createnucleartech.machine.menu.MachineMenu;
import io.github.riiimc.createnucleartech.registry.ModBlockEntities;
import io.github.riiimc.createnucleartech.registry.ModItems;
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
 * Radioisotope thermoelectric generator: a Pu-238 pellet is converted into a small constant rotation.
 * No steam, no water - the "always on" baseline generator for outposts.
 */
public class RTGBlockEntity extends GeneratingKineticBlockEntity implements IMachineHost, MenuProvider {

    public static final float SPEED = 16.0f;
    public static final float CAPACITY = 64.0f;
    /** One pellet lasts 20 minutes. */
    public static final int PELLET_TICKS = 24000;

    private final MachineInventory machine;
    private int remaining;

    public RTGBlockEntity(BlockPos pos, BlockState state) {
        this(ModBlockEntities.RTG.get(), pos, state);
    }

    public RTGBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
        this.machine = new MachineInventory(1, new int[0], this::onContentsChanged);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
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
        return remaining > 0 ? SPEED : 0.0f;
    }

    @Override
    public float calculateAddedStressCapacity() {
        this.lastCapacityProvided = remaining > 0 ? CAPACITY : 0.0f;
        return remaining > 0 ? CAPACITY : 0.0f;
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
        boolean changed = false;
        if (remaining > 0) {
            remaining--;
            if (remaining == 0) {
                changed = true;
            }
        }
        if (remaining == 0) {
            net.minecraft.world.item.ItemStack pellet = machine.getStack(0);
            if (pellet.is(ModItems.RTG_PELLET.get())) {
                pellet.shrink(1);
                machine.setStack(0, pellet.isEmpty() ? net.minecraft.world.item.ItemStack.EMPTY : pellet);
                remaining = PELLET_TICKS;
                changed = true;
            }
        }
        if (changed) {
            updateGeneratedRotation();
            setChanged();
        }
    }

    private void onContentsChanged() {
        setChanged();
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        machine.save(registries, tag);
        tag.putInt("Remaining", remaining);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        machine.load(registries, tag);
        remaining = tag.getInt("Remaining");
    }

    @Override
    public MachineInventory getMachine() {
        return machine;
    }

    @Override
    public int getInputSlots() {
        return 1;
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
