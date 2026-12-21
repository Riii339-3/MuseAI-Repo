package io.github.riiimc.createnucleartech.machine.menu;

import io.github.riiimc.createnucleartech.machine.IMachineHost;
import io.github.riiimc.createnucleartech.registry.ModMenuTypes;
import io.github.riiimc.createnucleartech.util.ItemHandlerContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;

/**
 * One shared menu for every machine of the mod.
 *
 * <p>Layout: left tank gauge, 3x3 input grid, progress arrow, 3x3 output grid. Machines without items or
 * fluids simply pass zero slots / tanks.
 */
public class MachineMenu extends AbstractContainerMenu {

    public static final int DATA_COUNT = 8;
    private static final int INPUT_X = 35;
    private static final int INPUT_Y = 17;
    private static final int OUTPUT_X = 120;
    private static final int OUTPUT_Y = 17;

    private final BlockPos pos;
    private final int slotCount;
    private final int inputSlots;
    private final int tankCount;
    private final Inventory playerInventory;
    private final int[] clientData = new int[DATA_COUNT];

    private final ContainerData data = new ContainerData() {
        @Override
        public int get(int index) {
            return readServerData(index);
        }

        @Override
        public void set(int index, int value) {
            if (index >= 0 && index < DATA_COUNT) {
                clientData[index] = value;
            }
        }

        @Override
        public int getCount() {
            return DATA_COUNT;
        }
    };

    public MachineMenu(int containerId, Inventory playerInventory, BlockPos pos, int slotCount, int inputSlots,
            int tankCount) {
        super(ModMenuTypes.MACHINE.get(), containerId);
        this.pos = pos;
        this.slotCount = slotCount;
        this.inputSlots = Math.min(inputSlots, slotCount);
        this.tankCount = tankCount;
        this.playerInventory = playerInventory;

        ItemHandlerContainer container = new ItemHandlerContainer(this::resolveHandler, slotCount);

        for (int i = 0; i < this.inputSlots; i++) {
            addSlot(new Slot(container, i, INPUT_X + (i % 3) * 18, INPUT_Y + (i / 3) * 18));
        }
        for (int i = this.inputSlots; i < slotCount; i++) {
            int j = i - this.inputSlots;
            addSlot(new Slot(container, i, OUTPUT_X + (j % 3) * 18, OUTPUT_Y + (j / 3) * 18) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return false;
                }
            });
        }

        // player inventory
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInventory, col + row * 9 + 9, 8 + col * 18, 84 + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(playerInventory, col, 8 + col * 18, 142));
        }

        addDataSlots(data);
    }

    public static MachineMenu createServer(int containerId, Inventory inventory, IMachineHost host) {
        BlockPos pos = host instanceof BlockEntity be ? be.getBlockPos() : BlockPos.ZERO;
        return new MachineMenu(containerId, inventory, pos,
                host.getItemHandler() == null ? 0 : host.getItemHandler().getSlots(),
                host.getInputSlots(),
                host.getMachine().tanks.size());
    }

    public static MachineMenu createClient(int containerId, Inventory inventory, RegistryFriendlyByteBuf buffer) {
        BlockPos pos = buffer.readBlockPos();
        int slots = buffer.readVarInt();
        int inputs = buffer.readVarInt();
        int tanks = buffer.readVarInt();
        return new MachineMenu(containerId, inventory, pos, slots, inputs, tanks);
    }

    /** Opens the shared machine GUI for the given host. */
    public static void open(Player player, IMachineHost host) {
        if (!(host instanceof BlockEntity be) || be.getLevel() == null || be.getLevel().isClientSide) {
            return;
        }
        int slots = host.getItemHandler() == null ? 0 : host.getItemHandler().getSlots();
        int inputs = host.getInputSlots();
        int tanks = host.getMachine().tanks.size();
        BlockPos pos = be.getBlockPos();
        player.openMenu(host instanceof net.minecraft.world.MenuProvider provider ? provider : null,
                buf -> {
                    buf.writeBlockPos(pos);
                    buf.writeVarInt(slots);
                    buf.writeVarInt(inputs);
                    buf.writeVarInt(tanks);
                });
    }

    private net.neoforged.neoforge.items.IItemHandlerModifiable resolveHandler() {
        IMachineHost host = resolveHost();
        return host == null ? null : host.getItemHandler();
    }

    private IMachineHost resolveHost() {
        if (playerInventory == null || playerInventory.player == null) {
            return null;
        }
        if (playerInventory.player.level() == null) {
            return null;
        }
        BlockEntity be = playerInventory.player.level().getBlockEntity(pos);
        return be instanceof IMachineHost host ? host : null;
    }

    // --- sync -------------------------------------------------------------

    private int readServerData(int index) {
        IMachineHost host = resolveHost();
        if (host == null) {
            return 0;
        }
        return switch (index) {
            case 0 -> host.getMachine().getProgress();
            case 1 -> host.getMachine().getMaxProgress();
            default -> readTankData(host, index);
        };
    }

    private int readTankData(IMachineHost host, int index) {
        // 2/3 = tank 0 amount/id, 4/5 = tank 1 amount/id, 6 = running, 7 = spare
        if (index == 6) {
            return host.getMachine().isRunning() ? 1 : 0;
        }
        if (index == 7) {
            return 0;
        }
        int tankIndex = (index - 2) / 2;
        boolean isAmount = (index - 2) % 2 == 0;
        FluidTank tank = host.getMachine().tank(tankIndex);
        if (tank == null) {
            return 0;
        }
        if (isAmount) {
            return tank.getFluidAmount();
        }
        Fluid fluid = tank.getFluid().getFluid();
        if (fluid == null || tank.getFluid().isEmpty()) {
            return 0;
        }
        return BuiltInRegistries.FLUID.getId(fluid) + 1;
    }

    public int getData(int index) {
        if (playerInventory.player.level() != null && playerInventory.player.level().isClientSide) {
            return clientData[Math.max(0, Math.min(DATA_COUNT - 1, index))];
        }
        return readServerData(index);
    }

    public int getProgress() {
        return getData(0);
    }

    public int getMaxProgress() {
        return Math.max(1, getData(1));
    }

    public boolean isRunning() {
        return getData(6) != 0;
    }

    public int getTankCount() {
        return tankCount;
    }

    public FluidStack getTankFluid(int index) {
        int fluidId = getData(2 + index * 2 + 1);
        if (fluidId <= 0) {
            return FluidStack.EMPTY;
        }
        Fluid fluid = BuiltInRegistries.FLUID.byId(fluidId - 1);
        int amount = getData(2 + index * 2);
        return fluid == null || amount <= 0 ? FluidStack.EMPTY : new FluidStack(fluid, amount);
    }

    @Override
    public boolean stillValid(Player player) {
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (slot == null || !slot.hasItem()) {
            return result;
        }
        ItemStack stack = slot.getItem();
        result = stack.copy();
        int machineSlots = slotCount;
        int playerStart = machineSlots;
        int playerEnd = machineSlots + 36;
        if (index < machineSlots) {
            if (!moveItemStackTo(stack, playerStart, playerEnd, true)) {
                return ItemStack.EMPTY;
            }
        } else {
            if (inputSlots > 0) {
                if (!moveItemStackTo(stack, 0, inputSlots, false)) {
                    return ItemStack.EMPTY;
                }
            } else {
                return ItemStack.EMPTY;
            }
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return result;
    }
}
