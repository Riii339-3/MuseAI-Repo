package dev.nativebridge.generator;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The way back: from C++ classes marked with NB_NATIVE_CLASS, or Rust types with #[native_class], to Java classes with native methods. */
public final class NativeApiGenerator {
    private static final Pattern HEADER = Pattern.compile(".*\\.(h|hh|hpp|hxx|inl)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SOURCE = Pattern.compile(".*\\.(c|cc|cpp|cxx|mm)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MACRO = Pattern.compile("^\\s*NB_NATIVE_CLASS\\s*\\(", Pattern.MULTILINE);

    /** Input of {@link #declarations}. */
    public static final class Config {
        /** Folders searched for headers with native classes. */
        public List<Path> sourceFolders = new ArrayList<>();
        /** Folders the headers need to compile, besides the source folders. */
        public List<Path> includeFolders = new ArrayList<>();
        /** For example -DNAME=value. */
        public List<String> compilerArguments = new ArrayList<>();
        /** Path of clang++, or null to search it. */
        public String clang;
        /** For jni.h. */
        public Path javaHome;
        /** metadata/classes.json written by {@link NativeBridgeGenerator}. */
        public Path classDatabase;
        public Path workDirectory;
        public Path outputDirectory;
    }

    /** What happened, for logging and tests. */
    public static final class Report {
        public int classes;
        public int methods;
        public int changedFiles;
        /** Clang that was used; null if there was nothing to read. */
        public String clang;
    }

    private NativeApiGenerator() {}

    /**
     * Writes java/ with one class per native class and metadata/natives.json.
     *
     * @throws NativeApiException if the C++ code is not usable from Java
     */
    public static Report declarations(Config config) throws IOException {
        Report report = new Report();
        Map<String, Path> headers = headers(config.sourceFolders);
        NativeApi api = new NativeApi();
        if (!headers.isEmpty()) {
            Files.createDirectories(config.workDirectory);
            Clang clang = Clang.find(config.clang, arguments(config));
            report.clang = clang.toString();
            Object classes;
            try (InputStream in = Files.newInputStream(config.classDatabase)) {
                classes = new JsonReader(in).value();
            }
            api = new NativeApiScanner(clang, config.workDirectory, headers).scan(classes);
        }
        write(api, config.outputDirectory, report);
        return report;
    }

    /** The same for Rust, from the output of nativebridge-scan. */
    public static Report rustDeclarations(Path scan, Path outputDirectory) throws IOException {
        Report report = new Report();
        write(read(scan), outputDirectory, report);
        return report;
    }

    private static void write(NativeApi api, Path outputDirectory, Report report) throws IOException {
        OutputTree out = new OutputTree(outputDirectory);
        out.write("metadata/natives.json", api.toJson());
        for (NativeApi.NativeClass c : api.classes) {
            out.write("java/" + c.javaName.replace('.', '/') + ".java", NativeSources.java(c));
            report.classes++;
            report.methods += c.methods.size();
        }
        out.deleteStale();
        report.changedFiles = out.changedCount();
    }

    private static NativeApi read(Path natives) throws IOException {
        try (InputStream in = Files.newInputStream(natives)) {
            return NativeApi.fromJson(new JsonReader(in).value());
        }
    }

    /** Writes nativebridge_registration.cpp for the natives.json written by {@link #declarations}. */
    public static void registration(Path natives, Path outputDirectory) throws IOException {
        OutputTree out = new OutputTree(outputDirectory);
        out.write("nativebridge_registration.cpp", NativeSources.registration(read(natives)));
        out.deleteStale();
    }

    /** Writes registration.rs for the natives.json written by {@link #rustDeclarations}. */
    public static void rustRegistration(Path natives, Path outputDirectory) throws IOException {
        OutputTree out = new OutputTree(outputDirectory);
        out.write("registration.rs", NativeSources.rustRegistration(read(natives)));
        out.deleteStale();
    }

    /**
     * Headers that mention the macro, by the path to include them with. This only decides what Clang gets to
     * read; without native classes nobody needs to install Clang.
     */
    private static Map<String, Path> headers(List<Path> folders) throws IOException {
        Map<String, Path> out = new TreeMap<>();
        List<String> misplaced = new ArrayList<>();
        for (Path folder : folders) {
            if (!Files.isDirectory(folder)) {
                continue;
            }
            List<Path> files;
            try (Stream<Path> all = Files.walk(folder)) {
                files = all.filter(Files::isRegularFile).collect(Collectors.toList());
            }
            for (Path file : files) {
                String name = file.getFileName().toString();
                boolean header = HEADER.matcher(name).matches();
                if ((header || SOURCE.matcher(name).matches())
                        && MACRO.matcher(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)).find()) {
                    if (header) {
                        out.putIfAbsent(folder.relativize(file).toString().replace('\\', '/'), file);
                    } else {
                        misplaced.add(file + ": move classes marked with NB_NATIVE_CLASS to a header, the generated code includes them");
                    }
                }
            }
        }
        if (!misplaced.isEmpty()) {
            throw new NativeApiException(misplaced);
        }
        return out;
    }

    private static List<String> arguments(Config config) {
        List<String> out = new ArrayList<>();
        List<Path> folders = new ArrayList<>(config.sourceFolders);
        folders.addAll(config.includeFolders);
        Path jni = config.javaHome.resolve("include");
        folders.add(jni);
        for (String platform : List.of("win32", "linux", "darwin")) {
            if (Files.isDirectory(jni.resolve(platform))) {
                folders.add(jni.resolve(platform));
            }
        }
        folders.stream().filter(Files::isDirectory).forEach(f -> out.add("-I" + f.toAbsolutePath()));
        out.addAll(config.compilerArguments);
        return out;
    }
}
