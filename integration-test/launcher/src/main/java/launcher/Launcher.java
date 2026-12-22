package launcher;

import java.io.File;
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
        System.out.println("failures: " + failures);
        System.exit(failures.equals(0) ? 0 : 1);
    }
}
