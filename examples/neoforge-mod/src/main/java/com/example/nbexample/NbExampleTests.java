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
        helper.assertTrue(NbNatives.countPlayers(server) == server.getPlayerList().getPlayers().size()
                && NbNatives.countPlayers(server) > 0, "wrong number of players");
        NbNatives.onPlayerJoined(server, player); // throws if anything on the C++ side goes wrong
        helper.succeed();
    }

    @GameTest(template = "empty")
    @SuppressWarnings("removal")
    public static void rustSeesPlayers(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        helper.assertTrue(RustNatives.countPlayers(server) == server.getPlayerList().getPlayers().size()
                && RustNatives.countPlayers(server) > 0, "wrong number of players");
        RustNatives.onPlayerJoined(server, player); // throws if anything on the Rust side goes wrong
        helper.succeed();
    }

    @GameTest(template = "empty")
    @SuppressWarnings("removal")
    public static void rustUsesFields(GameTestHelper helper) {
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.tickCount = 1;
        helper.assertTrue(RustNatives.updateFields(player) && player.tickCount == 101 && player.fallDistance == 1.5f, "wrong fields");
        helper.succeed();
    }
}
