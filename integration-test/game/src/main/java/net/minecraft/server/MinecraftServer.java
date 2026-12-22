package net.minecraft.server;

import net.minecraft.server.players.PlayerList;

public class MinecraftServer {
    private final PlayerList playerList = new PlayerList() {
        @Override
        public int getMaxPlayers() {
            return 20;
        }
    };

    public PlayerList getPlayerList() {
        return playerList;
    }

    /** Runs the task on the calling thread, enough for the test. */
    public void execute(Runnable task) {
        task.run();
    }
}
