package dev.nativebridge.generator;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Runs the whole pipeline: scan, select, map, generate. */
public final class NativeBridgeGenerator {
    /** Files copied verbatim from this JAR to include/nativebridge/runtime. */
    private static final List<String> RUNTIME = List.of("NativeBridge.hpp", "Jni.hpp", "Registry.hpp", "JavaObject.hpp",
            "JavaArray.hpp", "Reference.hpp", "Iteration.hpp", "Bootstrap.hpp", "Native.hpp");

    /** What happened, for logging and tests. */
    public static final class Report {
        public int scannedClasses;
        public int generatedClasses;
        public int generatedMethods;
        public int generatedFields;
        public int jennyClasses;
        public int files;
        public int changedFiles;
        public final List<String> warnings = new ArrayList<>();
        /** Origin of classes that are not on the runtime classpath, with their number. */
        public final Map<String, Integer> compileOnly = new TreeMap<>();
        /** Differences between compile and runtime classpath. */
        public final List<String> runtimeDifferences = new ArrayList<>();
        public final List<ClassDatabase.Duplicate> duplicates = new ArrayList<>();
    }

    private NativeBridgeGenerator() {}

    public static Report run(GeneratorConfig config) throws IOException {
        if (!config.id.matches("[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("invalid id '" + config.id + "': only letters, digits, '_', '-' and '.' are allowed");
        }
        Report report = new Report();
        ClassDatabase database = new ClassDatabase();
        ClassScanner scanner = new ClassScanner(database, config.javaVersion);
        Exclusions exclusions = new Exclusions(config);
        // The JDK first: application class loaders never override java.*.
        if (config.includeJdk) {
            scanner.scanJdk(config.javaHome, config.jdkModules);
        }
        for (Path element : config.compileClasspath) {
            if (exclusions.allowsJar(element.getFileName().toString())) {
                scanner.scan(element);
            }
        }
        report.scannedClasses = database.size();
        report.duplicates.addAll(database.duplicates());
        report.warnings.addAll(database.warnings());

        Mappings mappings = config.mappingFile == null ? Mappings.identity() : Mappings.read(config.mappingFile);
        ApiModel model = new ApiModel(database, config);
        CppNames names = new CppNames(model, database, config);
        ClassDatabase runtime = new ClassDatabase();
        if (!config.runtimeClasspath.isEmpty()) {
            ClassScanner runtimeScanner = new ClassScanner(runtime, config.javaVersion);
            for (Path element : config.runtimeClasspath) {
                runtimeScanner.scan(element);
            }
            model.markCompileOnly(runtime, mappings);
            model.classes().stream().filter(c -> c.compileOnly).forEach(c -> report.compileOnly.merge(c.info.origin, 1, Integer::sum));
        }

        OutputTree out = new OutputTree(config.outputDirectory);
        for (String file : RUNTIME) {
            try (InputStream in = NativeBridgeGenerator.class.getResourceAsStream("/nativebridge/runtime/" + file)) {
                if (in == null) {
                    throw new IOException("runtime header missing from the generator: " + file);
                }
                out.write("include/nativebridge/runtime/" + file, in.readAllBytes());
            }
        }
        new CppGenerator(model, names, config).generate(out);
        MetadataGenerator metadata = new MetadataGenerator(model, database, names, mappings, config);
        metadata.generate(out);
        CMakeFiles.generate(out, metadata.fingerprint(), config.jenny);
        if (config.jenny) {
            report.jennyClasses = JennySources.generate(model, names, database, mappings, config, out, report.warnings);
        }

        if (!config.runtimeClasspath.isEmpty()) {
            report.runtimeDifferences.addAll(MetadataGenerator.compareClasspaths(model, mappings, database, runtime));
        }
        out.write("metadata/problems.json", problems(report));
        out.deleteStale();

        for (ApiModel.ApiClass c : model.classes()) {
            report.generatedClasses++;
            report.generatedMethods += c.methods.size();
            report.generatedFields += c.fields.size();
        }
        report.files = out.fileCount();
        report.changedFiles = out.changedCount();
        return report;
    }

    private static String problems(Report report) {
        List<Object> lines = new ArrayList<>();
        report.warnings.forEach(w -> lines.add(java.util.Map.of("warning", w)));
        report.compileOnly.forEach((origin, count) -> lines.add(Map.of("compileOnly", origin, "classes", count)));
        report.runtimeDifferences.forEach(d -> lines.add(java.util.Map.of("runtimeDifference", d)));
        for (ClassDatabase.Duplicate d : report.duplicates) {
            java.util.Map<String, Object> json = new java.util.LinkedHashMap<>();
            json.put("duplicateClass", d.className);
            json.put("used", d.usedOrigin);
            json.put("ignored", d.ignoredOrigin);
            json.put("identical", d.identical);
            lines.add(json);
        }
        return Json.lines(lines);
    }
}
