package io.github.riiimc.createnucleartech.radiation;

import io.github.riiimc.createnucleartech.machine.IAlarmSource;
import io.github.riiimc.createnucleartech.registry.ModAttachments;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Player radiation: accumulation, environmental dose, protection and symptoms.
 *
 * <p>All of this runs server side; the client only ever sees the resulting effects and chat feedback.
 */
public final class Radiation {

    public static final float MAX_DOSE = 1000.0f;
    /** Blocks scanned around the player when measuring the environment. */
    public static final int SCAN_RADIUS = 7;

    private static final Map<ResourceKey<Level>, Map<BlockPos, Field>> FIELDS = new HashMap<>();

    /** A temporary radiation cloud left behind by a meltdown / nuclear detonation. */
    public record Field(float dosePerSecond, long expiresAt) {
    }

    private Radiation() {
    }

    // --- dose -------------------------------------------------------------

    public static float get(Player player) {
        Float value = player.getData(ModAttachments.RADIATION.get());
        return value == null ? 0.0f : value;
    }

    public static void set(Player player, float dose) {
        player.setData(ModAttachments.RADIATION.get(), Mth.clamp(dose, 0.0f, MAX_DOSE));
    }

    public static void add(Player player, float dose) {
        if (dose <= 0) {
            return;
        }
        set(player, get(player) + dose);
    }

    public static void remove(Player player, float dose) {
        set(player, get(player) - dose);
    }

    // --- fields -----------------------------------------------------------

    public static void addField(Level level, BlockPos pos, float dosePerSecond, int seconds) {
        if (level.isClientSide) {
            return;
        }
        FIELDS.computeIfAbsent(level.dimension(), key -> new HashMap<>())
                .put(pos.immutable(), new Field(dosePerSecond, level.getGameTime() + seconds * 20L));
    }

    public static float fieldDose(Level level, Vec3 center) {
        Map<BlockPos, Field> fields = FIELDS.get(level.dimension());
        if (fields == null || fields.isEmpty()) {
            return 0.0f;
        }
        float total = 0.0f;
        long now = level.getGameTime();
        Iterator<Map.Entry<BlockPos, Field>> iterator = fields.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<BlockPos, Field> entry = iterator.next();
            if (entry.getValue().expiresAt() < now) {
                iterator.remove();
                continue;
            }
            double distance = Math.sqrt(center.distanceToSqr(Vec3.atCenterOf(entry.getKey())));
            if (distance < 24) {
                total += (float) (entry.getValue().dosePerSecond() / (1.0 + distance * distance * 0.06));
            }
        }
        return total;
    }

    // --- environment ------------------------------------------------------

    /** Ambient dose per second at the player's position (blocks + reactors + clouds). */
    public static float ambientDose(Level level, Player player) {
        if (level.isClientSide) {
            return 0.0f;
        }
        float total = fieldDose(level, player.position());
        BlockPos origin = player.blockPosition();
        for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx++) {
            for (int dy = -SCAN_RADIUS; dy <= SCAN_RADIUS; dy++) {
                for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) {
                        continue;
                    }
                    float emission = RadiationSources.blockEmission(state.getBlock());
                    if (emission > 0) {
                        double distance = Math.sqrt(player.position().distanceToSqr(Vec3.atCenterOf(pos)));
                        total += (float) (emission / (1.0 + distance * distance * 0.12));
                    }
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be instanceof IAlarmSource alarmSource) {
                        float reactorEmission = alarmSource.getEmission();
                        if (reactorEmission > 0) {
                            double distance = Math.sqrt(player.position().distanceToSqr(Vec3.atCenterOf(pos)));
                            total += (float) (reactorEmission / (1.0 + distance * distance * 0.08));
                        }
                    }
                }
            }
        }
        return total;
    }

    /** Dose per second from the player's inventory / hands. */
    public static float inventoryDose(Player player) {
        float total = 0.0f;
        for (ItemStack stack : player.getInventory().items) {
            total += RadiationSources.itemEmission(stack);
        }
        total += RadiationSources.itemEmission(player.getMainHandItem());
        total += RadiationSources.itemEmission(player.getOffhandItem());
        return total;
    }

    /** Fraction of incoming dose that is blocked by the worn suit (0..0.9). */
    public static float protection(Player player) {
        return RadiationSources.protection(player);
    }

    // --- symptoms ---------------------------------------------------------

    /** Applies stage symptoms; called once per second for every player. */
    public static void applySymptoms(ServerPlayer player) {
        float dose = get(player);
        if (dose >= 100) {
            player.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 80, 0, false, false, true));
        }
        if (dose >= 250) {
            player.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 100, 0, false, false, true));
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 0, false, false, true));
        }
        if (dose >= 450) {
            player.addEffect(new MobEffectInstance(MobEffects.POISON, 80, 0, false, false, true));
            player.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 120, 1, false, false, true));
        }
        if (dose >= 700) {
            player.addEffect(new MobEffectInstance(MobEffects.WITHER, 60, 0, false, false, true));
            player.hurt(player.damageSources().magic(), 1.0f);
        }
        if (dose >= 900) {
            player.hurt(player.damageSources().magic(), 3.0f);
        }
        // natural decay of the accumulated dose
        if (dose > 0) {
            remove(player, dose > 500 ? 0.2f : 0.5f);
        }
    }

    /** Radiation feedback for the geiger counter item. */
    public static String describe(Player player) {
        float dose = get(player);
        float ambient = ambientDose(player.level(), player) + inventoryDose(player);
        return String.format(java.util.Locale.ROOT, "%.0f RAD  |  %.2f RAD/s", dose, ambient);
    }

    public static void clearAll() {
        FIELDS.clear();
    }

}
