package com.example.nbexample;

import dev.nativebridge.NativeBridge;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

@Mod("nbexample")
public final class NbExample {
    static {
        NativeBridge.load(NbExample.class, "nbexample"); // the C++ library
        NativeBridge.loader(NbExample.class, "nbexample").library("nbexample_rust").load();
    }

    public NbExample() {
        NeoForge.EVENT_BUS.addListener(NbExample::onLogin);
    }

    private static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            NbNatives.onPlayerJoined(player.server, player);
            RustNatives.onPlayerJoined(player.server, player);
        }
    }
}
