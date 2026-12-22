package dev.nativebridge.gradle;

import dev.nativebridge.generator.NativeApiException;
import dev.nativebridge.generator.NativeApiGenerator;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/** Reads the C++ classes marked with NB_NATIVE_CLASS and writes the Java classes for them. */
@CacheableTask
public abstract class GenerateNativeDeclarations extends DefaultTask {
    /** Folders with the project's own C++ code; their headers are searched. */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSourceDirectories();

    /** Headers of other libraries, and those generated for Java classes. */
    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getIncludeDirectories();

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getClassDatabase();

    @Input
    public abstract ListProperty<String> getCompilerArguments();

    @Input
    @Optional
    public abstract Property<String> getClang();

    @Internal
    public abstract DirectoryProperty getJavaHome();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void generate() throws IOException {
        NativeApiGenerator.Config config = new NativeApiGenerator.Config();
        config.sourceFolders = paths(getSourceDirectories());
        config.includeFolders = paths(getIncludeDirectories());
        config.compilerArguments = getCompilerArguments().get();
        config.clang = getClang().getOrNull();
        config.javaHome = getJavaHome().get().getAsFile().toPath();
        config.classDatabase = getClassDatabase().get().getAsFile().toPath();
        config.workDirectory = getTemporaryDir().toPath();
        config.outputDirectory = getOutputDirectory().get().getAsFile().toPath();
        try {
            NativeApiGenerator.Report r = NativeApiGenerator.declarations(config);
            if (r.clang != null) {
                getLogger().lifecycle("NativeBridge: {} native class(es) with {} function(s) read by {}, {} file(s) changed",
                        r.classes, r.methods, r.clang, r.changedFiles);
            }
        } catch (NativeApiException e) {
            throw new GradleException(e.getMessage(), e);
        }
    }

    private static List<Path> paths(ConfigurableFileCollection files) {
        return files.getFiles().stream().map(File::toPath).collect(Collectors.toList());
    }
}
