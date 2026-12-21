package io.github.riiimc.createnucleartech.content.bomb;

import io.github.riiimc.createnucleartech.radiation.Radiation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Spherical nuclear detonation: terrain removal, thermal damage, and a lingering radiation cloud.
 */
public final class NuclearExplosion {

    private NuclearExplosion() {
    }

    public static void explode(Level level, BlockPos center, NukeStage stage) {
        if (level.isClientSide) {
            return;
        }
        float radius = stage.getRadius();
        int r = (int) Math.ceil(radius);

        // terrain
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (distance > radius) {
                        continue;
                    }
                    BlockPos pos = center.offset(dx, dy, dz);
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) {
                        continue;
                    }
                    if (state.getDestroySpeed(level, pos) < 0) {
                        continue;
                    }
                    if (distance < radius * 0.35) {
                        level.setBlock(pos, Blocks.MAGMA_BLOCK.defaultBlockState(), 2);
                    } else if (distance < radius * 0.75) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    } else if (level.random.nextFloat() < 0.55f) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    } else if (level.random.nextFloat() < 0.1f) {
                        level.setBlock(pos, Blocks.GLASS.defaultBlockState(), 2);
                    }
                }
            }
        }

        // entities
        double damageRadius = radius * 1.6;
        AABB area = new AABB(center).inflate(damageRadius);
        for (Entity entity : level.getEntities(null, area)) {
            double distance = entity.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(center));
            if (distance > damageRadius) {
                continue;
            }
            float falloff = (float) (1.0 - distance / damageRadius);
            entity.hurt(level.damageSources().explosion(null, null), stage.getDamage() * falloff);
            entity.setRemainingFireTicks((int) (200 * falloff));
            if (entity instanceof net.minecraft.world.entity.player.Player player
                    && stage.getRadiation() > 0 && falloff > 0.2f) {
                Radiation.add(player, stage.getRadiation() * falloff * 4.0f);
            }
        }

        // radiation cloud: several overlapping fields
        if (stage.getRadiation() > 0) {
            int fields = 6;
            for (int i = 0; i < fields; i++) {
                double angle = (Math.PI * 2 / fields) * i;
                BlockPos offset = center.offset((int) (Math.cos(angle) * radius * 0.4), 0,
                        (int) (Math.sin(angle) * radius * 0.4));
                Radiation.addField(level, offset, stage.getRadiation() / 3.0f, stage.getRadiationSeconds());
            }
            Radiation.addField(level, center, stage.getRadiation(), stage.getRadiationSeconds());
        }

        // visuals
        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER,
                    center.getX() + 0.5, center.getY() + 0.5, center.getZ() + 0.5, 12, radius * 0.3,
                    radius * 0.3, radius * 0.3, 0.0);
            serverLevel.sendParticles(net.minecraft.core.particles.ParticleTypes.CAMPFIRE_COSY_SMOKE,
                    center.getX() + 0.5, center.getY() + 2.0, center.getZ() + 0.5, 200, radius * 0.5, 1.0,
                    radius * 0.5, 0.05);
            serverLevel.playSound(null, center, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value(),
                    net.minecraft.sounds.SoundSource.BLOCKS, 8.0f, 0.5f);
        }
    }
}
