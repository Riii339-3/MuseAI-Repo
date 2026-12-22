package net.minecraft.server.players;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;

public abstract class PlayerList {
    private final List<ServerPlayer> players = new ArrayList<>();

    public List<ServerPlayer> getPlayers() {
        return players;
    }

    public abstract int getMaxPlayers();
}
