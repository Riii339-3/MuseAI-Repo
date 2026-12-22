package dev.nativebridge;

import java.lang.ref.Cleaner;
import java.util.function.LongConsumer;

/** Used by generated classes whose objects have a C++ object behind them. */
public final class NativePeer {
    private static final Cleaner CLEANER = Cleaner.create();

    private NativePeer() {}

    /**
     * Destroys the C++ object once {@code owner} is unreachable, or when the result is asked to.
     *
     * @param destroy must not refer to {@code owner}
     */
    public static Cleaner.Cleanable register(Object owner, long handle, LongConsumer destroy) {
        return CLEANER.register(owner, () -> destroy.accept(handle));
    }
}
