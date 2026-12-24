package example.rust;

import dev.nativebridge.NativeBridge;
import java.util.concurrent.Callable;

/** Only the library written in Rust, for a class loader that is thrown away afterwards. */
public final class Isolated implements Callable<Integer> {
    static {
        NativeBridge.loader(Isolated.class, "examplemod").library("examplemod_rust").load();
    }

    @Override
    public Integer call() {
        return RustMath.checkFields();
    }
}
