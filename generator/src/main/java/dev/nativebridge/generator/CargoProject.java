package dev.nativebridge.generator;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** What NativeBridge needs to know about the project's crate, taken from the output of {@code cargo metadata}. */
public final class CargoProject {
    /** Name of the package that becomes the library. */
    public final String packageName;
    /** Usually src/lib.rs. */
    public final Path crateRoot;
    /** Enabled features of the package. */
    public final List<String> features;
    /** Folders whose Rust code may use the generated classes: that of the package and of local ones it depends on. */
    public final List<Path> sourceFolders;

    private CargoProject(String packageName, Path crateRoot, List<String> features, List<Path> sourceFolders) {
        this.packageName = packageName;
        this.crateRoot = crateRoot;
        this.features = features;
        this.sourceFolders = sourceFolders;
    }

    /**
     * @param wanted name of the package, or null to take the only one that can be meant
     * @param bindings folder of the generated crate "nativebridge"
     * @throws NativeApiException if the crate is not set up for NativeBridge
     */
    public static CargoProject read(String metadata, String wanted, Path bindings) throws IOException {
        Map<?, ?> root = (Map<?, ?>) parse(metadata);
        Map<String, Map<?, ?>> packages = new HashMap<>();
        for (Object p : (List<?>) root.get("packages")) {
            packages.put((String) ((Map<?, ?>) p).get("id"), (Map<?, ?>) p);
        }
        Map<?, ?> resolve = (Map<?, ?>) root.get("resolve");
        Map<String, List<?>> dependencies = new HashMap<>();
        Map<String, List<?>> features = new HashMap<>();
        for (Object n : (List<?>) resolve.get("nodes")) {
            dependencies.put((String) ((Map<?, ?>) n).get("id"), (List<?>) ((Map<?, ?>) n).get("dependencies"));
            features.put((String) ((Map<?, ?>) n).get("id"), (List<?>) ((Map<?, ?>) n).get("features"));
        }

        List<Map<?, ?>> candidates = new ArrayList<>();
        for (Object id : (List<?>) root.get("workspace_members")) {
            Map<?, ?> p = packages.get((String) id);
            boolean matches = wanted != null ? wanted.equals(p.get("name"))
                    : resolve.get("root") != null ? id.equals(resolve.get("root")) : library(p) != null;
            if (matches) {
                candidates.add(p);
            }
        }
        if (candidates.size() != 1) {
            throw problem(wanted != null ? "the Cargo workspace has no package '" + wanted + "'"
                    : "cannot tell which package of the Cargo workspace to build, set nativeBridge.rust.packageName");
        }
        Map<?, ?> main = candidates.get(0);
        Map<?, ?> library = library(main);
        if (library == null) {
            throw problem(main.get("manifest_path") + ": Java can only load a dynamic library, add\n[lib]\ncrate-type = [\"cdylib\"]");
        }

        Set<String> used = new HashSet<>();
        List<String> queue = new ArrayList<>(List.of((String) main.get("id")));
        for (int i = 0; i < queue.size(); i++) {
            if (used.add(queue.get(i))) {
                dependencies.getOrDefault(queue.get(i), List.of()).forEach(d -> queue.add((String) d));
            }
        }
        Path expected = real(bindings.resolve("Cargo.toml"));
        boolean connected = false;
        Set<Path> folders = new TreeSet<>();
        for (String id : used) {
            Map<?, ?> p = packages.get(id);
            Path manifest = Path.of((String) p.get("manifest_path"));
            if ("nativebridge".equals(p.get("name"))) {
                connected = real(manifest).equals(expected);
            } else if (p.get("source") == null && !manifest.startsWith(bindings.getParent()) && !real(manifest).startsWith(expected.getParent().getParent())) {
                for (Object t : (List<?>) p.get("targets")) {
                    if (!"build.rs".equals(Path.of((String) ((Map<?, ?>) t).get("src_path")).getFileName().toString())) {
                        folders.add(Path.of((String) ((Map<?, ?>) t).get("src_path")).getParent());
                    }
                }
            }
        }
        if (!connected) {
            Path manifest = Path.of((String) main.get("manifest_path"));
            String path = manifest.getParent().relativize(bindings).toString().replace('\\', '/');
            throw problem(manifest + ": the generated crate is missing, add\n[dependencies]\nnativebridge = { path = \"" + path + "\" }");
        }
        // Folders below another one are watched with it.
        List<Path> outermost = folders.stream().filter(f -> folders.stream().noneMatch(o -> !o.equals(f) && f.startsWith(o))).collect(Collectors.toList());
        return new CargoProject((String) main.get("name"), Path.of((String) library.get("src_path")),
                features.getOrDefault(main.get("id"), List.of()).stream().map(f -> (String) f).collect(Collectors.toList()), outermost);
    }

    /** The dynamic library among the files that {@code cargo build --message-format=json} reports, or null. */
    public static Path builtLibrary(String messages, Path crateRoot) throws IOException {
        Path out = null;
        for (String line : messages.split("\\R")) {
            if (!line.startsWith("{") || !line.contains("compiler-artifact")) {
                continue;
            }
            Map<?, ?> message = (Map<?, ?>) parse(line);
            Map<?, ?> target = (Map<?, ?>) message.get("target");
            if (target != null && ((List<?>) target.get("crate_types")).contains("cdylib") && Path.of((String) target.get("src_path")).equals(crateRoot)) {
                for (Object file : (List<?>) message.get("filenames")) {
                    if (((String) file).matches(".*\\.(so|dll|dylib)")) {
                        out = Path.of((String) file);
                    }
                }
            }
        }
        return out;
    }

    /** "x86_64-pc-windows-msvc" to "windows-x86_64", the folder names of dev.nativebridge.NativeBridge.platform(). */
    public static String platform(String triple) {
        String[] parts = triple.split("-");
        String cpu = parts[0].matches("i[3-6]86") ? "x86" : parts[0].startsWith("arm64") ? "aarch64" : parts[0].startsWith("armv") ? "arm" : parts[0];
        String os = triple.contains("windows") ? "windows" : triple.contains("darwin") ? "macos" : triple.contains("linux") ? "linux" : null;
        if (os == null) {
            throw new IllegalArgumentException("no Java platform is known for the Rust target '" + triple + "'");
        }
        return os + "-" + cpu;
    }

    /** What System.mapLibraryName gives on that platform. */
    public static String libraryFile(String name, String triple) {
        return triple.contains("windows") ? name + ".dll" : "lib" + name + (triple.contains("darwin") ? ".dylib" : ".so");
    }

    private static Map<?, ?> library(Map<?, ?> pkg) {
        for (Object t : (List<?>) pkg.get("targets")) {
            if (((List<?>) ((Map<?, ?>) t).get("crate_types")).contains("cdylib")) {
                return (Map<?, ?>) t;
            }
        }
        return null;
    }

    private static Path real(Path path) throws IOException {
        return Files.exists(path) ? path.toRealPath() : path.toAbsolutePath().normalize();
    }

    private static Object parse(String json) throws IOException {
        return new JsonReader(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))).value();
    }

    private static NativeApiException problem(String message) {
        return new NativeApiException(List.of(message));
    }
}
