package dev.nativebridge.gradle;

import dev.nativebridge.generator.GeneratorConfig;
import dev.nativebridge.generator.NativeBridgeGenerator;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.workers.WorkAction;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Runs the generator in the worker process. */
public abstract class GenerateAction implements WorkAction<GenerateNativeBindings.Settings> {
    private static final Logger LOG = Logging.getLogger(GenerateAction.class);
    private static final int SHOWN = 5;

    @Override
    public void execute() {
        GenerateNativeBindings.Settings s = getParameters();
        GeneratorConfig c = new GeneratorConfig();
        c.language = s.getLanguage().get();
        c.id = s.getId().get();
        c.outputDirectory = s.getOutputDirectory().get().getAsFile().toPath();
        c.compileClasspath = paths(s.getCompileClasspath());
        c.runtimeClasspath = paths(s.getRuntimeClasspath());
        c.mappingFile = s.getMappingFile().isPresent() ? s.getMappingFile().get().getAsFile().toPath() : null;
        c.javaHome = s.getJavaHome().get().getAsFile().toPath();
        c.javaVersion = s.getJavaVersion().get();
        c.minecraftVersion = s.getMinecraftVersion().getOrNull();
        c.neoForgeVersion = s.getNeoForgeVersion().getOrNull();
        c.mode = s.getMode().get() == ScanMode.ALL_DEPENDENCIES ? GeneratorConfig.Mode.ALL
                : GeneratorConfig.Mode.valueOf(s.getMode().get().name());
        c.roots = s.getRoots().get();
        c.includeJdk = s.getIncludeJdk().get();
        c.jdkModules = s.getJdkModules().get();
        c.publicMembers = s.getIncludePublic().get();
        c.protectedMembers = s.getIncludeProtected().get();
        c.packagePrivateMembers = s.getIncludePackagePrivate().get();
        c.privateMembers = s.getIncludePrivate().get();
        c.syntheticFields = s.getIncludeSynthetic().get();
        c.rustFieldNames.putAll(s.getRustFieldNames().get());
        c.nonNullFields = s.getNonNullFields().get();
        c.nullableFields = s.getNullableFields().get();
        c.excludedPackages = s.getExcludedPackages().get();
        c.excludedClasses = s.getExcludedClasses().get();
        c.excludedMethods = s.getExcludedMethods().get();
        c.excludedFields = s.getExcludedFields().get();
        c.excludedJars = s.getExcludedJars().get();
        c.namespaces.putAll(s.getNamespaces().get());
        c.includeDepth = s.getIncludeDepth().get();
        c.maxIncludes = s.getMaxIncludes().get();
        c.jenny = s.getJenny().get();
        c.jennyChunkSize = s.getJennyChunkSize().get();
        try {
            NativeBridgeGenerator.Report report = NativeBridgeGenerator.run(c);
            if (c.language == GeneratorConfig.Language.CPP) {
                log(report);
            } else { // the rest would be the same as for C++
                LOG.lifecycle("NativeBridge: {} classes generated for Rust, {} of {} files changed", report.generatedClasses, report.changedFiles, report.files);
                report.unknownFieldNames.forEach(f -> LOG.warn("NativeBridge: rust.fieldName(\"{}\", ..) has no effect, there is no such field", f));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<Path> paths(Iterable<File> files) {
        List<Path> out = new ArrayList<>();
        for (File file : files) {
            if (file.exists()) { // output folders of empty source sets do not
                out.add(file.toPath());
            }
        }
        return out;
    }

    private static void log(NativeBridgeGenerator.Report r) {
        LOG.lifecycle("NativeBridge: {} classes scanned, {} generated with {} methods and {} fields, {} of {} files changed",
                r.scannedClasses, r.generatedClasses, r.generatedMethods, r.generatedFields, r.changedFiles, r.files);
        warn("problem(s) while scanning", r.warnings);
        List<String> conflicts = new ArrayList<>();
        r.duplicates.stream().filter(d -> !d.identical)
                .forEach(d -> conflicts.add(d.className + ": using " + d.usedOrigin + ", ignoring " + d.ignoredOrigin));
        warn("class(es) exist more than once with different content", conflicts);
        r.compileOnly.forEach((origin, classes) ->
                LOG.lifecycle("NativeBridge: {} is compile-only, its {} class(es) may be missing at run time", origin, classes));
        warn("difference(s) between compile and runtime classpath", r.runtimeDifferences);
    }

    private static void warn(String what, List<String> details) {
        if (details.isEmpty()) {
            return;
        }
        LOG.warn("NativeBridge: {} {}, see metadata/problems.json", details.size(), what);
        details.stream().limit(SHOWN).forEach(d -> LOG.warn("  {}", d));
    }
}
