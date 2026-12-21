package io.github.riiimc.createnucleartech.radiation;

import io.github.riiimc.createnucleartech.CNT;
import io.github.riiimc.createnucleartech.registry.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * Drives radiation once per second for every player: ambient dose, suit protection, symptoms and the
 * schrabidium "dazzle" effect.
 */
@EventBusSubscriber(modid = CNT.ID)
public final class RadiationHandler {

    private RadiationHandler() {
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        Player player = event.getEntity();
        if (player.level().isClientSide || !(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        if (serverPlayer.tickCount % 20 != 0) {
            return;
        }

        // ambient + inventory dose, reduced by the suit
        float ambient = Radiation.ambientDose(player.level(), player) + Radiation.inventoryDose(player);
        float protection = Radiation.protection(player);
        Radiation.add(player, ambient * (1.0f - protection));

        Radiation.applySymptoms(serverPlayer);

        // schrabidium in hand: dazzling
        if (holdsSchrabidium(player)) {
            player.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 120, 1, false, false, true));
            if (player.level().random.nextFloat() < 0.25f) {
                player.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 60, 0, false, false, true));
            }
        }

        // repeated action bar warning while the dose is high
        float dose = Radiation.get(player);
        if (dose >= 200 && serverPlayer.tickCount % 100 == 0) {
            serverPlayer.displayClientMessage(Component.translatable("message." + CNT.ID + ".radiation_warning",
                    (int) dose).withStyle(ChatFormatting.GREEN), true);
        }
    }

    private static boolean holdsSchrabidium(Player player) {
        return isSchrabidium(player.getMainHandItem()) || isSchrabidium(player.getOffhandItem());
    }

    private static boolean isSchrabidium(ItemStack stack) {
        return stack.is(ModItems.SCHRABIDIUM_INGOT.get())
                || stack.is(ModItems.SCHRABIDIUM_CRYSTAL.get())
                || stack.is(ModItems.SCHRABIDIUM_NUGGET.get());
    }
}
