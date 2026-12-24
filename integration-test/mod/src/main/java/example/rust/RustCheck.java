package example.rust;

import dev.nativebridge.NativeBridge;
import example.ExampleMod;
import java.util.Arrays;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Calls the classes generated from natives.rs. The library is loaded next to the one written in C++. */
public final class RustCheck {
    static {
        NativeBridge.loader(ExampleMod.class, "examplemod").library("examplemod_rust").load();
    }

    private int failures;

    private void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.err.println("FAILED: " + what);
        }
    }

    private void checkThrows(Class<? extends Throwable> type, String message, Runnable call) {
        try {
            call.run();
            check(false, "nothing thrown instead of " + message);
        } catch (RuntimeException e) {
            check(e.getClass() == type && String.valueOf(e.getMessage()).contains(message), "wrong exception " + e);
        }
    }

    public int run(MinecraftServer server) throws Exception {
        failures += RustMath.runChecks(server);
        failures = Math.max(failures, RustMath.checkFields());
        check(RustMath.nextChar('\uFFFE') == '\uFFFF' && Arrays.equals(RustMath.chars(new char[] {'a', 'b'}), new char[] {'b', 'a'}), "JavaChar");
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            check(player.received.contains("Hello from Rust \u6771\uD83D\uDE00!"), "message " + player.received);
        }

        check(RustMath.addNumbers(40, 2) == 42, "add");
        check(!RustMath.flip(true) && RustMath.flip(false), "boolean");
        check(RustMath.echo((byte) -128) == -128 && RustMath.echo((short) -32768) == -32768 && RustMath.echo('\uFFFF') == '\uFFFF', "small numbers");
        check(RustMath.echo(Long.MIN_VALUE) == Long.MIN_VALUE && RustMath.echo(0.1f) == 0.1f && RustMath.echo(0.1) == 0.1, "large numbers");

        check(RustMath.greet("\u6771\uD83D\uDE00\0").equals("Hello \u6771\uD83D\uDE00\0"), "string");
        check(RustMath.nullable(null) == null && RustMath.nullable("a").equals("A"), "Option");
        checkThrows(NullPointerException.class, "name of greet is null", () -> RustMath.greet(null));

        check(Arrays.equals(RustMath.squares(new int[] {1, -2, 1 << 20}), new long[] {1, 4, 1L << 40}), "slice");
        check(RustMath.squares(new int[0]).length == 0, "empty slice");
        check(Arrays.equals(RustMath.invert(new boolean[] {true, false}), new boolean[] {false, true}), "Vec<bool>");
        check(Arrays.deepEquals(RustMath.transpose(new String[][] {{"a", "b"}, {"c", "d"}}), new String[][] {{"a", "c"}, {"b", "d"}}), "Vec<Vec<String>>");
        check(Arrays.equals(RustMath.lengths(new String[] {"abc", null, ""}), new int[] {3, -1, 0}), "Vec<Option<String>>");
        checkThrows(NullPointerException.class, "element 0", () -> RustMath.transpose(new String[][] {null}));
        double[] doubles = {1};
        check(RustMath.same(doubles) == doubles, "JavaArray");

        List<ServerPlayer> players = RustMath.players(server);
        check(players == server.getPlayerList().getPlayers(), "List");
        ServerPlayer[] reversed = RustMath.reversed(players.toArray(new ServerPlayer[0]));
        check(reversed.length == 3 && reversed[0] == players.get(2) && reversed[2] == players.get(0), "Vec of objects");
        check(RustMath.typeOf("") == String.class, "Class");

        checkThrows(RuntimeException.class, "\u6771\uD83D\uDE00", () -> RustMath.throwing("error"));
        checkThrows(UnsupportedOperationException.class, "chosen", () -> RustMath.throwing("class"));
        checkThrows(RuntimeException.class, "invalid digit", () -> RustMath.throwing("std"));
        checkThrows(RuntimeException.class, "Rust panic: \u6771 panic", () -> RustMath.throwing("panic"));
        checkThrows(RuntimeException.class, "index out of bounds", () -> RustMath.throwing("index"));
        IllegalStateException original = new IllegalStateException("from Java");
        try {
            RustMath.runTask(() -> { throw original; });
            check(false, "exception lost");
        } catch (IllegalStateException e) {
            check(e == original, "another exception");
        }

        objects();
        return failures;
    }

    private void objects() throws Exception {
        RustCounter outside;
        try (RustCounter a = new RustCounter(1); RustCounter b = new RustCounter(10); RustCounter sum = new RustCounter(a, b)) {
            check(a.next() == 2 && a.get() == 2 && b.get() == 10 && sum.get() == 11, "objects are independent");
            a.addTo(b);
            check(b.get() == 12, "native object as an argument");
            check(RustCounter.alive() == 3, "three objects");
            outside = a;
            checkThrows(NullPointerException.class, "other of addTo is null", () -> a.addTo(null));
            checkThrows(IllegalStateException.class, "already in use", () -> a.addTo(a));
            checkThrows(IllegalStateException.class, "already in use", () -> b.during(b::get));
            sum.during(a::next);
            check(a.get() == 3 && sum.get() == 111, "another object may be used in between");

            Thread[] threads = new Thread[4];
            for (int i = 0; i < threads.length; i++) {
                threads[i] = new Thread(() -> {
                    for (int n = 0; n < 10000; n++) {
                        b.next();
                    }
                });
                threads[i].start();
            }
            for (Thread thread : threads) {
                thread.join();
            }
            check(b.get() == 40112, "changes from several threads: " + b.get());
        }
        check(RustCounter.alive() == 0, "close destroys");
        checkThrows(IllegalStateException.class, "example.rust.RustCounter is closed", outside::next);
        outside.close();
        check(RustCounter.alive() == 0, "closing twice");
        checkThrows(IllegalArgumentException.class, "negative", () -> new RustCounter(-1));

        for (int i = 0; i < 100; i++) {
            new RustCounter(i);
        }
        for (int i = 0; i < 100 && RustCounter.alive() > 0; i++) {
            System.gc();
            Thread.sleep(50);
        }
        check(RustCounter.alive() == 0, "the garbage collector destroys, left: " + RustCounter.alive());
    }
}
