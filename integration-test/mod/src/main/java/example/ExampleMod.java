package example;

import dev.nativebridge.NativeBridge;
import example.natives.NativeApiCheck;
import example.rust.RustCheck;
import java.util.UUID;
import java.util.concurrent.Callable;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Everything a mod needs on the Java side. */
public final class ExampleMod implements Callable<Integer> {
    static {
        NativeBridge.load(ExampleMod.class, "examplemod");
    }

    private static native int runTests(MinecraftServer server);

    private static native String fail(String message);

    @Override
    public Integer call() throws Exception {
        MinecraftServer server = new MinecraftServer();
        for (int i = 0; i < 3; i++) {
            server.getPlayerList().getPlayers().add(new ServerPlayer(new UUID(0, i)));
        }
        int failures = runTests(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.received.equals(java.util.List.of("Hello from C++ \u6771\uD83D\uDE00!"))) {
                System.err.println("wrong message: " + player.received);
                failures++;
            }
        }
        try {
            fail("boom");
            failures++;
        } catch (IllegalStateException e) {
            if (!"boom".equals(e.getMessage())) {
                failures++;
            }
        }
        try {
            fail("c++");
            failures++;
        } catch (RuntimeException e) {
            if (!"\u6771\uD83D\uDE00".equals(e.getMessage())) {
                System.err.println("wrong message: " + e.getMessage());
                failures++;
            }
        }
        return failures + new NativeApiCheck().run(server) + new RustCheck().run(server);
    }
}
