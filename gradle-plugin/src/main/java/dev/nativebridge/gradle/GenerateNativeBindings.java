package dev.nativebridge.gradle;

import dev.nativebridge.generator.GeneratorConfig;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Nested;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.workers.WorkParameters;
import org.gradle.workers.WorkerExecutor;

import javax.inject.Inject;

/** Scans the compile classpath and writes the C++ headers, metadata and CMake module, or the Rust crates. */
@CacheableTask
public abstract class GenerateNativeBindings extends DefaultTask {
    /** Everything that decides the output. Doubles as the parameters of the worker. */
    public interface Settings extends WorkParameters {
        @Input
        Property<GeneratorConfig.Language> getLanguage();

        /** JAR names are recorded in the output and used by exclusions, therefore they count and folders do not. */
        @InputFiles
        @PathSensitive(PathSensitivity.NAME_ONLY)
        ConfigurableFileCollection getCompileClasspath();

        @InputFiles
        @PathSensitive(PathSensitivity.NAME_ONLY)
        ConfigurableFileCollection getRuntimeClasspath();

        @InputFile
        @Optional
        @PathSensitive(PathSensitivity.NONE)
        RegularFileProperty getMappingFile();

        /** Where the JDK is does not matter, which one it is does: see {@link #getJdk}. */
        @Internal
        DirectoryProperty getJavaHome();

        @Input
        Property<String> getJdk();

        @Input
        Property<Integer> getJavaVersion();

        @Input
        Property<String> getId();

        @Input
        @Optional
        Property<String> getMinecraftVersion();

        @Input
        @Optional
        Property<String> getNeoForgeVersion();

        @Input
        Property<ScanMode> getMode();

        @Input
        ListProperty<String> getRoots();

        @Input
        Property<Boolean> getIncludeJdk();

        @Input
        ListProperty<String> getJdkModules();

        @Input
        Property<Boolean> getIncludePublic();

        @Input
        Property<Boolean> getIncludeProtected();

        @Input
        Property<Boolean> getIncludePackagePrivate();

        @Input
        Property<Boolean> getIncludePrivate();

        @Input
        Property<Boolean> getIncludeSynthetic();

        @Input
        MapProperty<String, String> getRustFieldNames();

        @Input
        ListProperty<String> getNonNullFields();

        @Input
        ListProperty<String> getNullableFields();

        @Input
        ListProperty<String> getExcludedPackages();

        @Input
        ListProperty<String> getExcludedClasses();

        @Input
        ListProperty<String> getExcludedMethods();

        @Input
        ListProperty<String> getExcludedFields();

        @Input
        ListProperty<String> getExcludedJars();

        @Input
        MapProperty<String, String> getNamespaces();

        @Input
        Property<Integer> getIncludeDepth();

        @Input
        Property<Integer> getMaxIncludes();

        @Input
        Property<Boolean> getJenny();

        @Input
        Property<Integer> getJennyChunkSize();

        @OutputDirectory
        DirectoryProperty getOutputDirectory();
    }

    @Nested
    public abstract Settings getSettings();

    @Internal
    public abstract Property<String> getMaxHeapSize();

    @Inject
    protected abstract WorkerExecutor getWorkers();

    @TaskAction
    public void generate() {
        Settings from = getSettings();
        // A process of its own: Minecraft plus libraries needs more memory than the Gradle daemon has by default.
        getWorkers().processIsolation(spec -> spec.getForkOptions().setMaxHeapSize(getMaxHeapSize().get()))
                .submit(GenerateAction.class, to -> {
                    to.getLanguage().set(from.getLanguage());
                    to.getCompileClasspath().from(from.getCompileClasspath());
                    to.getRuntimeClasspath().from(from.getRuntimeClasspath());
                    to.getMappingFile().set(from.getMappingFile());
                    to.getJavaHome().set(from.getJavaHome());
                    to.getJdk().set(from.getJdk());
                    to.getJavaVersion().set(from.getJavaVersion());
                    to.getId().set(from.getId());
                    to.getMinecraftVersion().set(from.getMinecraftVersion());
                    to.getNeoForgeVersion().set(from.getNeoForgeVersion());
                    to.getMode().set(from.getMode());
                    to.getRoots().set(from.getRoots());
                    to.getIncludeJdk().set(from.getIncludeJdk());
                    to.getJdkModules().set(from.getJdkModules());
                    to.getIncludePublic().set(from.getIncludePublic());
                    to.getIncludeProtected().set(from.getIncludeProtected());
                    to.getIncludePackagePrivate().set(from.getIncludePackagePrivate());
                    to.getIncludePrivate().set(from.getIncludePrivate());
                    to.getIncludeSynthetic().set(from.getIncludeSynthetic());
                    to.getRustFieldNames().set(from.getRustFieldNames());
                    to.getNonNullFields().set(from.getNonNullFields());
                    to.getNullableFields().set(from.getNullableFields());
                    to.getExcludedPackages().set(from.getExcludedPackages());
                    to.getExcludedClasses().set(from.getExcludedClasses());
                    to.getExcludedMethods().set(from.getExcludedMethods());
                    to.getExcludedFields().set(from.getExcludedFields());
                    to.getExcludedJars().set(from.getExcludedJars());
                    to.getNamespaces().set(from.getNamespaces());
                    to.getIncludeDepth().set(from.getIncludeDepth());
                    to.getMaxIncludes().set(from.getMaxIncludes());
                    to.getJenny().set(from.getJenny());
                    to.getJennyChunkSize().set(from.getJennyChunkSize());
                    to.getOutputDirectory().set(from.getOutputDirectory());
                });
    }
}
