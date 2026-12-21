package io.github.riiimc.createnucleartech.gametest;

import io.github.riiimc.createnucleartech.CNT;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/**
 * Runs {@link CNTChecks} inside a real dedicated server and terminates with an exit code that CI can
 * read. Enabled by setting the environment variable {@code CNT_SELFTEST=1}; it is inert during
 * normal play.
 *
 * <p>Why a server instead of a plain unit test: almost everything worth checking (loot tables,
 * recipes, worldgen registries, block entity ticking, radiation attachments) only exists once the
 * game is actually running.
 */
@EventBusSubscriber(modid = CNT.ID)
public final class CNTSelfTest {

    private CNTSelfTest() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        if (System.getenv("CNT_SELFTEST") == null) {
            return;
        }
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();

        System.out.println("SELFTEST BEGIN");
        CNTChecks.Outcome outcome;
        try {
            outcome = CNTChecks.runAll(level);
        } catch (Throwable t) {
            t.printStackTrace();
            System.out.println("SELFTEST RESULT: FAIL (harness crashed: " + t + ")");
            System.out.flush();
            Runtime.getRuntime().halt(1);
            return;
        }

        for (String pass : outcome.passes()) {
            System.out.println("SELFTEST PASS " + pass);
        }
        for (String failure : outcome.failures()) {
            System.out.println("SELFTEST FAIL " + failure);
        }
        System.out.println(CNTChecks.summary(outcome));
        System.out.println("SELFTEST RESULT: " + (outcome.ok() ? "PASS" : "FAIL"));
        System.out.flush();
        System.err.flush();

        // Halt instead of shutting down gracefully: the harness must not modify the world and CI only
        // cares about the exit code.
        Runtime.getRuntime().halt(outcome.ok() ? 0 : 1);
    }

    /** Convenience for local debugging (never called by the mod itself). */
    static List<String> names() {
        return List.of("CNTChecks");
    }
}
