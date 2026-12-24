package launcher;

import java.io.File;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.concurrent.Callable;

/** Starts the mod in its own class loader, which FindClass alone would not see. */
public final class Launcher {
    public static void main(String[] args) throws Exception {
        String[] files = args[0].split(File.pathSeparator);
        URL[] urls = new URL[files.length];
        for (int i = 0; i < files.length; i++) {
            urls[i] = new File(files[i]).toURI().toURL();
        }
        URLClassLoader loader = new URLClassLoader("mod", urls, Launcher.class.getClassLoader());
        Object mod = Class.forName("example.ExampleMod", true, loader).getConstructor().newInstance();
        Object failures = ((Callable<?>) mod).call();
        int total = (Integer) failures;
        WeakReference<?>[] others = {isolated(urls), isolated(urls)};
        for (WeakReference<?> other : others) {
            if (other == null) {
                total++;
                continue;
            }
            for (int i = 0; i < 100 && other.get() != null; i++) {
                System.gc();
                Thread.sleep(20);
            }
            if (other.get() != null) {
                System.err.println("FAILED: the Rust library keeps a class loader alive");
                total++;
            }
        }
        System.out.println("failures: " + total);
        System.exit(total == 0 ? 0 : 1);
    }

    /** Another copy of all classes and of the library. Returns null if something failed there. */
    private static WeakReference<?> isolated(URL[] urls) throws Exception {
        try (URLClassLoader loader = new URLClassLoader("isolated", urls, Launcher.class.getClassLoader())) {
            Object check = Class.forName("example.rust.Isolated", true, loader).getConstructor().newInstance();
            return ((Callable<?>) check).call().equals(0) ? new WeakReference<>(loader) : null;
        }
    }
}
