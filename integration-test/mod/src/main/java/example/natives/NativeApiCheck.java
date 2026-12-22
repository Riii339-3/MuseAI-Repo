package example.natives;

import java.util.Arrays;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Calls the classes generated from Natives.hpp. */
public final class NativeApiCheck {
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
        check(NativeMath.add(40, 2) == 42, "add");
        check(!NativeMath.flip(true) && NativeMath.flip(false), "boolean");
        check(NativeMath.echo((byte) -128) == -128 && NativeMath.echo((short) -32768) == -32768 && NativeMath.echo('\uFFFF') == '\uFFFF', "small numbers");
        check(NativeMath.echo(Long.MIN_VALUE) == Long.MIN_VALUE && NativeMath.echo(0.1f) == 0.1f && NativeMath.echo(0.1) == 0.1, "large numbers");

        check(NativeMath.greet("\u6771\uD83D\uDE00").equals("Hello \u6771\uD83D\uDE00"), "string");
        check(NativeMath.view("yes").equals("found"), "string_view");
        check(NativeMath.nullable(null) == null && NativeMath.nullable("a").equals("a"), "JavaString");
        checkThrows(NullPointerException.class, "std::string", () -> NativeMath.greet(null));

        check(Arrays.equals(NativeMath.squares(new int[] {1, -2, 1 << 20}), new long[] {1, 4, 1L << 40}), "vector of numbers");
        check(NativeMath.squares(new int[0]).length == 0, "empty vector");
        check(Arrays.equals(NativeMath.invert(new boolean[] {true, false}), new boolean[] {false, true}), "vector of bool");
        check(Arrays.deepEquals(NativeMath.transpose(new String[][] {{"a", "b"}, {"c", "d"}}), new String[][] {{"a", "c"}, {"b", "d"}}), "vector of vectors");
        double[] doubles = {1};
        check(NativeMath.same(doubles) == doubles, "JavaArray");
        checkThrows(NullPointerException.class, "std::vector", () -> NativeMath.squares(null));

        List<ServerPlayer> players = NativeMath.players(server);
        check(players == server.getPlayerList().getPlayers(), "List");
        ServerPlayer[] reversed = NativeMath.reversed(players.toArray(new ServerPlayer[0]));
        check(reversed.length == 3 && reversed[0] == players.get(2) && reversed[2] == players.get(0), "vector of objects");
        check(NativeMath.typeOf("") == String.class, "Class");
        checkThrows(RuntimeException.class, "\u6771", () -> NativeMath.throwing("\u6771"));

        objects();
        return failures;
    }

    private void objects() throws Exception {
        Counter outside;
        try (Counter a = new Counter(1); Counter b = new Counter(10); Counter sum = new Counter(a, b)) {
            check(a.next() == 2 && a.get() == 2 && b.get() == 10 && sum.get() == 11, "objects are independent");
            a.addTo(b);
            check(b.get() == 12, "native object as an argument");
            check(Counter.alive() == 3, "three objects");
            outside = a;
            checkThrows(NullPointerException.class, "example.natives.Counter", () -> a.addTo(null));
        }
        check(Counter.alive() == 0, "close destroys");
        checkThrows(IllegalStateException.class, "example.natives.Counter is closed", outside::next);
        outside.close();
        check(Counter.alive() == 0, "closing twice");
        checkThrows(RuntimeException.class, "negative", () -> new Counter(-1));

        for (int i = 0; i < 100; i++) {
            new Counter(i);
        }
        for (int i = 0; i < 100 && Counter.alive() > 0; i++) {
            System.gc();
            Thread.sleep(50);
        }
        check(Counter.alive() == 0, "the garbage collector destroys, left: " + Counter.alive());
    }
}
