package com.example.nbexample;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Runs in a real server: ./gradlew -p examples/neoforge-mod runGameTestServer */
@GameTestHolder("nbexample")
@PrefixGameTestTemplate(false)
public final class NbExampleTests {
    @GameTest(template = "empty")
    @SuppressWarnings("removal")
    public static void cppSeesPlayers(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        helper.assertTrue(NbExample.countPlayers(server) == server.getPlayerList().getPlayers().size()
                && NbExample.countPlayers(server) > 0, "wrong number of players");
        NbExample.onPlayerJoined(server, player); // throws if anything on the C++ side goes wrong
        helper.succeed();
    }
}
