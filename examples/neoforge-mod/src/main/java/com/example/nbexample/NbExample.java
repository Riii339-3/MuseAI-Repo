package com.example.nbexample;

import dev.nativebridge.NativeBridge;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

@Mod("nbexample")
public final class NbExample {
    static {
        NativeBridge.load(NbExample.class, "nbexample");
    }

    public NbExample() {
        NeoForge.EVENT_BUS.addListener(NbExample::onLogin);
    }

    private static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            onPlayerJoined(player.server, player);
        }
    }

    static native void onPlayerJoined(MinecraftServer server, ServerPlayer player);

    static native int countPlayers(MinecraftServer server);
}
