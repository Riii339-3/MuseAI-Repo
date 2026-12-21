package io.github.riiimc.createnucleartech.machine;

import io.github.riiimc.createnucleartech.machine.menu.MachineMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Base for every non-kinetic machine of the mod.
 *
 * <p>Provides item slots, fluid tanks, progress, client sync (block entity update packet) and a menu.
 */
public abstract class MachineBlockEntity extends BlockEntity implements IMachineHost, MenuProvider {

    protected final MachineInventory machine;
    private int ticks;

    /** Ticks this block entity has been running; used by machines whose logic runs once per second. */
    protected int runningTicks() {
        return ticks;
    }

    protected MachineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        this(type, pos, state, 0, new int[0]);
    }

    protected MachineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, int slots, int[] tanks) {
        this(type, pos, state, slots, tanks, null);
    }

    protected MachineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, int slots, int[] tanks,
            boolean[] inputTanks) {
        super(type, pos, state);
        this.machine = new MachineInventory(slots, tanks, inputTanks, this::onContentsChanged);
    }

    protected void onContentsChanged() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    @Override
    public MachineInventory getMachine() {
        return machine;
    }

    @Override
    public int getInputSlots() {
        return machine.items.getSlots();
    }

    @Override
    public Component getMachineTitle() {
        return Component.translatable(getBlockState().getBlock().getDescriptionId());
    }

    /** Server side tick. */
    protected void serverTick(Level level, BlockPos pos, BlockState state) {
    }

    /** Client side tick. */
    protected void clientTick(Level level, BlockPos pos, BlockState state) {
    }

    public final void tick() {
        if (level == null) {
            return;
        }
        if (level.isClientSide) {
            clientTick(level, worldPosition, getBlockState());
        } else {
            ticks++;
            serverTick(level, worldPosition, getBlockState());
        }
    }

    public int getTicks() {
        return ticks;
    }

    public static <T extends BlockEntity> BlockEntityTicker<T> ticker() {
        return (level, pos, state, be) -> {
            if (be instanceof MachineBlockEntity machine) {
                machine.tick();
            }
        };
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

    // --- persistence / sync -----------------------------------------------

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        machine.save(registries, tag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        machine.load(registries, tag);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        machine.save(registries, tag);
        return tag;
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
    }

    /** Called by the block when it is broken; drops inventory contents. */
    public void dropContents() {
        if (level != null) {
            io.github.riiimc.createnucleartech.util.CNTUtil.dropContents(level, worldPosition, machine.items);
        }
    }
}
