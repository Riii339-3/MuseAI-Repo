package io.github.riiimc.createnucleartech.content.reactor;

import io.github.riiimc.createnucleartech.data.FuelData;
import io.github.riiimc.createnucleartech.machine.IAlarmSource;
import io.github.riiimc.createnucleartech.machine.MachineBlockEntity;
import io.github.riiimc.createnucleartech.radiation.Radiation;
import io.github.riiimc.createnucleartech.registry.ModFluids;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;

/**
 * Shared reactor behaviour: fuel burn-up, water to steam conversion, temperature, meltdown, alarm and
 * radiation emission.
 *
 * <p>Tanks: 0 = water in, 1 = low pressure steam, 2 = dense steam, 3 = superheated steam.
 */
public abstract class AbstractReactorBlockEntity extends MachineBlockEntity implements IAlarmSource {

    public static final int TANK_WATER = 0;
    public static final int TANK_STEAM = 1;
    public static final int TANK_DENSE = 2;
    public static final int TANK_SUPERHEATED = 3;

    protected final int fuelSlots;
    protected final int[] burn;
    protected float temperature = 20.0f;
    protected boolean formed;
    private int meltdowns;

    protected AbstractReactorBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state, int fuelSlots,
            int outputSlots) {
        super(type, pos, state, fuelSlots + outputSlots,
                new int[]{8000, 16000, 16000, 16000}, new boolean[]{true, false, false, false});
        this.fuelSlots = fuelSlots;
        this.burn = new int[fuelSlots];
    }

    @Override
    public int getInputSlots() {
        return fuelSlots;
    }

    protected int outputStart() {
        return fuelSlots;
    }

    /** Structure check, run once per second. */
    protected boolean checkStructure() {
        return true;
    }

    /** Throughput multiplier from the structure (1.0 = nominal). */
    protected float outputMultiplier() {
        return 1.0f;
    }

    protected float meltdownTemperature() {
        return 1000.0f;
    }

    protected int waterPerSecond(int activeFuel) {
        return 20 * activeFuel;
    }

    protected float steamFactor() {
        return 0.5f;
    }

    public float getTemperature() {
        return temperature;
    }

    @Override
    public void serverTick(Level level, BlockPos pos, BlockState state) {
        // The reactor logic runs once per second. Using the block entity's own tick counter (instead
        // of level.getGameTime()) keeps it deterministic and testable.
        if (runningTicks() % 20 != 0) {
            return;
        }
        if (runningTicks() % 100 == 0) {
            formed = checkStructure();
        }

        int activeFuel = 0;
        float heatTarget = 20.0f;
        for (int i = 0; i < fuelSlots; i++) {
            ItemStack stack = machine.getStack(i);
            FuelData.Fuel fuel = FuelData.get(stack);
            if (fuel == null) {
                continue;
            }
            activeFuel++;
            heatTarget = Math.max(heatTarget, fuel.heat());
            burn[i]++;
            if (burn[i] >= fuel.burnSeconds()) {
                burn[i] = 0;
                machine.setStack(i, ItemStack.EMPTY);
                ItemStack spent = fuel.spent().copy();
                machine.insertInto(spent, outputStart(), machine.items.getSlots());
                onFuelConsumed(fuel);
            }
        }

        FluidTank water = machine.tank(TANK_WATER);
        boolean hasWater = water != null && water.getFluidAmount() > 0;

        if (activeFuel > 0 && formed && hasWater) {
            int need = waterPerSecond(activeFuel);
            int drained = water.drain(need, IFluidHandler.FluidAction.EXECUTE).getAmount();
            float efficiency = need == 0 ? 1.0f : (float) drained / need;
            temperature += (heatTarget * outputMultiplier() - temperature) * 0.02f * efficiency;
            produceSteam();
        } else {
            temperature += (20.0f - temperature) * 0.01f;
        }

        if (temperature >= meltdownTemperature()) {
            meltdown(level, pos);
        }
    }

    protected void produceSteam() {
        int amount = (int) Math.max(0, temperature * steamFactor() * outputMultiplier());
        if (amount <= 0) {
            return;
        }
        int tankIndex = temperature >= 600 ? TANK_SUPERHEATED : temperature >= 300 ? TANK_DENSE : TANK_STEAM;
        FluidTank tank = machine.tank(tankIndex);
        if (tank == null) {
            return;
        }
        tank.fill(new FluidStack(ModFluids.STEAM_TIERS.get(tankIndex - 1).still.get(), amount),
                IFluidHandler.FluidAction.EXECUTE);
    }

    /** Hook for breeding (plutonium / schrabidium). */
    protected void onFuelConsumed(FuelData.Fuel fuel) {
    }

    protected void meltdown(Level level, BlockPos pos) {
        meltdowns++;
        level.explode(null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 7.0f,
                Level.ExplosionInteraction.TNT);
        Radiation.addField(level, pos, 12.0f, 180);
        for (int i = 0; i < fuelSlots; i++) {
            machine.setStack(i, ItemStack.EMPTY);
            burn[i] = 0;
        }
        temperature = 400.0f;
        setChanged();
    }

    @Override
    public int getAlarmLevel() {
        if (temperature >= meltdownTemperature() * 0.85f) {
            return 2;
        }
        if (temperature >= meltdownTemperature() * 0.6f) {
            return 1;
        }
        return 0;
    }

    @Override
    public String getStatusKey() {
        return formed ? "gui.createnucleartech.reactor.formed" : "gui.createnucleartech.reactor.unformed";
    }

    @Override
    public float getEmission() {
        float active = temperature > 40 ? temperature / 200.0f : 0.0f;
        return active + (formed ? 0.3f : 0.1f);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putFloat("Temperature", temperature);
        tag.putBoolean("Formed", formed);
        tag.putInt("Meltdowns", meltdowns);
        CompoundTag burnTag = new CompoundTag();
        for (int i = 0; i < burn.length; i++) {
            burnTag.putInt("b" + i, burn[i]);
        }
        tag.put("Burn", burnTag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        temperature = tag.getFloat("Temperature");
        formed = tag.getBoolean("Formed");
        meltdowns = tag.getInt("Meltdowns");
        CompoundTag burnTag = tag.getCompound("Burn");
        for (int i = 0; i < burn.length; i++) {
            burn[i] = burnTag.getInt("b" + i);
        }
    }

    public int getMeltdowns() {
        return meltdowns;
    }

    @Override
    public Component getMachineTitle() {
        return Component.translatable(getBlockState().getBlock().getDescriptionId());
    }

    /** Water tank helper used by GUI tooltips. */
    public int getWaterAmount() {
        FluidTank tank = machine.tank(TANK_WATER);
        return tank == null ? 0 : tank.getFluidAmount();
    }

    public boolean hasWater() {
        FluidTank tank = machine.tank(TANK_WATER);
        return tank != null && tank.getFluid().getFluid() == Fluids.WATER;
    }
}
