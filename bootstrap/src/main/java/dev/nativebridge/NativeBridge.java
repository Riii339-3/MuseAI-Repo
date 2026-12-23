package dev.nativebridge;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.zip.GZIPInputStream;

/**
 * Loads a native library, written in C++ or Rust, that was built with NativeBridge.
 *
 * <pre>{@code
 * public final class ExampleMod {
 *     static { NativeBridge.load(ExampleMod.class, "examplemod"); }
 *     private static native void onServerStarted(MinecraftServer server);
 * }
 * }</pre>
 *
 * Everything else happens on the native side. Only this class talks to the library while it is being loaded:
 * it hands over ClassLoaders and name mappings and makes sure both sides were built together.
 */
public final class NativeBridge {
    private static final Logger LOG = System.getLogger("NativeBridge");
    private static final Object LOCK = new Object();

    /** What the library being loaded right now will ask for. Guarded by LOCK. */
    private static Handover handover;

    private static final class Handover {
        final Thread thread = Thread.currentThread();
        final String id;
        final String fingerprint;
        final ClassLoader[] loaders;
        final String[] mappings;

        Handover(String id, String fingerprint, ClassLoader[] loaders, String[] mappings) {
            this.id = id;
            this.fingerprint = fingerprint;
            this.loaders = loaders;
            this.mappings = mappings;
        }
    }

    private NativeBridge() {}

    /** Loads the library {@code id} that is packaged next to {@code anchor}, usually the mod's main class. */
    public static void load(Class<?> anchor, String id) {
        loader(anchor, id).load();
    }

    /** Like {@link #load}, with options. */
    public static Loader loader(Class<?> anchor, String id) {
        return new Loader(anchor, id);
    }

    /** Options for loading one library. */
    public static final class Loader {
        private final Class<?> anchor;
        private final String id;
        private final List<ClassLoader> loaders = new ArrayList<>();
        private String library;
        private Path file;
        private boolean verify;

        private Loader(Class<?> anchor, String id) {
            this.anchor = Objects.requireNonNull(anchor, "anchor");
            this.id = Objects.requireNonNull(id, "id");
            this.library = id;
            this.verify = Boolean.getBoolean("nativebridge.verify");
            // The anchor's loader comes first: in NeoForge it sees the mod, Minecraft and all libraries.
            classLoader(anchor.getClassLoader());
            classLoader(Thread.currentThread().getContextClassLoader());
            classLoader(NativeBridge.class.getClassLoader());
        }

        /** Library name without prefix and suffix. Default: the id. */
        public Loader library(String name) {
            library = Objects.requireNonNull(name, "name");
            return this;
        }

        /** Loads exactly this file instead of searching. */
        public Loader file(Path path) {
            file = Objects.requireNonNull(path, "path");
            return this;
        }

        /** Searches classes in this ClassLoader too, after those added before. */
        public Loader classLoader(ClassLoader loader) {
            if (loader != null && !loaders.contains(loader)) {
                loaders.add(loader);
            }
            return this;
        }

        /**
         * Checks every generated class and member before loading and fails if one is missing.
         * Loads (but does not initialise) all those classes, so this is meant for tests and CI, not for
         * players. Without it each member is checked on first use. Also enabled by
         * {@code -Dnativebridge.verify=true}.
         */
        public Loader verify(boolean enabled) {
            verify = enabled;
            return this;
        }

        public void load() {
            try {
                Properties manifest = manifest();
                checkEnvironment(id, manifest);
                String[] mappings = selectMappings(manifest);
                if (verify) {
                    verifyApi(mappings);
                }
                Path path = locate();
                synchronized (LOCK) {
                    handover = new Handover(id, manifest.getProperty("fingerprint"), loaders.toArray(new ClassLoader[0]), mappings);
                    try {
                        System.load(path.toString());
                        if (handover != null) {
                            throw new UnsatisfiedLinkError("Library '" + id + "' has no NativeBridge entry point or was already loaded: " + path
                                    + ". Create it with nativebridge_add_library() in CMake or nativebridge::library!() in Rust.");
                        }
                    } finally {
                        handover = null;
                    }
                }
                LOG.log(Level.DEBUG, "Loaded {0} from {1}", id, path);
            } catch (IOException e) {
                throw failure("Cannot load native library '" + id + "': " + e, e);
            }
        }

        private Properties manifest() throws IOException {
            String text = resource("manifest.properties");
            if (text == null) {
                throw new UnsatisfiedLinkError("META-INF/nativebridge/" + id + "/manifest.properties not found next to " + anchor.getName()
                        + ". Is '" + id + "' the id configured in the nativeBridge block?");
            }
            Properties properties = new Properties();
            properties.load(new StringReader(text));
            return properties;
        }

        private InputStream open(String name) {
            // META-INF is not a package, so this works for named modules too.
            return anchor.getResourceAsStream("/META-INF/nativebridge/" + id + "/" + name);
        }

        private String resource(String name) throws IOException {
            try (InputStream in = open(name)) {
                return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }

        private String[] selectMappings(Properties manifest) throws IOException {
            if ("identity".equals(manifest.getProperty("mapping"))) {
                return new String[0];
            }
            List<String> probes = new ArrayList<>();
            for (int i = 0; manifest.getProperty("probe." + i) != null; i++) {
                probes.add(manifest.getProperty("probe." + i));
            }
            if (probes.isEmpty()) {
                return new String[0];
            }
            String text = resource("mappings.tsv");
            if (text == null) {
                throw new UnsatisfiedLinkError("mappings.tsv of '" + id + "' is missing");
            }
            String[] lines = text.isEmpty() ? new String[0] : text.split("\n");
            return new NamespaceProbe(loaders).usesRuntimeNames(id, probes, lines) ? lines : new String[0];
        }

        private void verifyApi(String[] mappings) throws IOException {
            try (InputStream in = open("api.tsv.gz")) {
                if (in == null) {
                    throw new UnsatisfiedLinkError("api.tsv.gz of '" + id + "' is missing");
                }
                List<String> problems = ApiVerifier.verify(
                        new BufferedReader(new InputStreamReader(new GZIPInputStream(in), StandardCharsets.UTF_8)), loaders, mappings);
                if (!problems.isEmpty()) {
                    int shown = Math.min(problems.size(), 20);
                    throw new UnsatisfiedLinkError("Native library '" + id + "' does not fit this environment, " + problems.size()
                            + " problem(s):\n  " + String.join("\n  ", problems.subList(0, shown)) + (shown < problems.size() ? "\n  ..." : ""));
                }
            }
        }

        private Path locate() throws IOException {
            String override = System.getProperty("nativebridge.library." + id);
            if (file != null || override != null) {
                Path path = (override != null ? Path.of(override) : file).toAbsolutePath();
                if (!Files.isRegularFile(path)) {
                    throw new UnsatisfiedLinkError("Native library '" + id + "' not found: " + path);
                }
                return path;
            }
            String fileName = System.mapLibraryName(library);
            String packaged = "natives/" + platform() + "/" + fileName;
            try (InputStream in = open(packaged)) {
                if (in != null) {
                    Path directory = Files.createTempDirectory("nativebridge-" + id + "-");
                    Path target = directory.resolve(fileName);
                    Files.copy(in, target);
                    // Reverse order: the file goes first. Windows keeps loaded libraries locked, there it stays in temp.
                    directory.toFile().deleteOnExit();
                    target.toFile().deleteOnExit();
                    return target;
                }
            }
            for (String element : System.getProperty("java.library.path", "").split(File.pathSeparator)) {
                Path candidate = Path.of(element, fileName).toAbsolutePath();
                if (!element.isEmpty() && Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
            throw new UnsatisfiedLinkError("Native library '" + id + "' not found: neither META-INF/nativebridge/" + id + "/" + packaged
                    + " nor " + fileName + " in java.library.path. This build may not support " + platform() + ".");
        }
    }

    /** "windows-x86_64", "linux-aarch64", "macos-aarch64": folder names used inside the JAR. */
    public static String platform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String family = os.startsWith("windows") ? "windows" : os.startsWith("mac") ? "macos" : os.replace(' ', '_');
        String cpu = arch.equals("amd64") || arch.equals("x86_64") ? "x86_64" : arch.equals("arm64") ? "aarch64" : arch;
        return family + "-" + cpu;
    }

    /** Called by JNI_OnLoad of the library, on the thread that is inside System.load. */
    @SuppressWarnings("unused")
    private static Object[] handshake(String fingerprint) {
        Handover h = handover;
        if (h == null || h.thread != Thread.currentThread()) {
            throw new UnsatisfiedLinkError("This library must be loaded with dev.nativebridge.NativeBridge.load");
        }
        if (!fingerprint.equals(h.fingerprint)) {
            throw new UnsatisfiedLinkError("Native library '" + h.id + "' was compiled against another version of the generated API (library "
                    + fingerprint + ", mod " + h.fingerprint + "). Rebuild it.");
        }
        handover = null;
        return new Object[] {h.loaders, h.mappings};
    }

    private static void checkEnvironment(String id, Properties manifest) {
        int java = Integer.parseInt(manifest.getProperty("java.version", "0"));
        if (java > Runtime.version().feature()) {
            throw new UnsatisfiedLinkError("Native library '" + id + "' needs Java " + java + ", this is Java " + Runtime.version().feature());
        }
        // Reported, not fatal: most updates do not touch the members a mod uses, and those are checked by name on first use.
        warnIfDifferent(id, "Minecraft", manifest.getProperty("minecraft.version"), loaderVersion("mcVersion"));
        warnIfDifferent(id, "NeoForge", manifest.getProperty("neoforge.version"), loaderVersion("neoForgeVersion"));
    }

    private static void warnIfDifferent(String id, String what, String expected, String actual) {
        if (expected != null && actual != null && !expected.equals(actual)) {
            LOG.log(Level.WARNING, "Native library ''{0}'' was built for {1} {2}, but {3} is running", id, what, expected, actual);
        }
    }

    /** Asks FML by reflection, so that NativeBridge also works without it. */
    private static String loaderVersion(String accessor) {
        try {
            Object info = Class.forName("net.neoforged.fml.loading.FMLLoader").getMethod("versionInfo").invoke(null);
            return info == null ? null : (String) info.getClass().getMethod(accessor).invoke(info);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            LOG.log(Level.DEBUG, "{0} is unknown: {1}", accessor, e);
            return null;
        }
    }

    private static UnsatisfiedLinkError failure(String message, Throwable cause) {
        UnsatisfiedLinkError error = new UnsatisfiedLinkError(message);
        error.initCause(cause);
        return error;
    }
}
