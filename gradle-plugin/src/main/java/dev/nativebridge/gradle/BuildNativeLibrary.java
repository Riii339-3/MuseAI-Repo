package dev.nativebridge.gradle;

import dev.nativebridge.NativeBridge;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;

import javax.inject.Inject;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Runs CMake and puts the shared libraries where {@code NativeBridge.load} looks for them. */
public abstract class BuildNativeLibrary extends DefaultTask {
    @Input
    public abstract Property<String> getId();

    @Input
    public abstract Property<String> getExecutable();

    @Input
    public abstract Property<String> getBuildType();

    @Input
    public abstract ListProperty<String> getArguments();

    @Internal
    public abstract DirectoryProperty getSourceDirectory();

    @Internal
    public abstract DirectoryProperty getBuildDirectory();

    /** A resources root: contains META-INF/nativebridge/&lt;id&gt;/natives/&lt;platform&gt;/. */
    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @Inject
    protected abstract ExecOperations getExec();

    @Inject
    protected abstract FileSystemOperations getFiles();

    public BuildNativeLibrary() {
        // Only CMake knows which files take part; it is quick when nothing changed.
        getOutputs().upToDateWhen(t -> false);
    }

    @TaskAction
    public void build() {
        File source = getSourceDirectory().get().getAsFile();
        if (!new File(source, "CMakeLists.txt").isFile()) {
            throw new GradleException("No CMakeLists.txt in " + source + ". Set nativeBridge.cmake.sourceDirectory.");
        }
        File work = getBuildDirectory().get().getAsFile();
        File libraries = new File(work, "nativebridge-lib");
        // The generator expression keeps Visual Studio from appending the configuration name.
        String output = libraries.getAbsolutePath().replace('\\', '/') + "/$<1:>";
        List<String> configure = new ArrayList<>(List.of(getExecutable().get(), "-S", source.getAbsolutePath(), "-B", work.getAbsolutePath(),
                "-DCMAKE_BUILD_TYPE=" + getBuildType().get(),
                "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=" + output,
                "-DCMAKE_RUNTIME_OUTPUT_DIRECTORY=" + output));
        configure.addAll(getArguments().get());
        run(configure);
        run(List.of(getExecutable().get(), "--build", work.getAbsolutePath(), "--config", getBuildType().get(), "--parallel"));

        getFiles().sync(spec -> {
            spec.from(libraries, files -> {
                files.include("*.so", "*.dll", "*.dylib");
                files.into("META-INF/nativebridge/" + getId().get() + "/natives/" + NativeBridge.platform());
            });
            spec.into(getOutputDirectory());
        });
        if (getOutputDirectory().getAsFileTree().isEmpty()) {
            throw new GradleException("CMake produced no shared library. Create one with nativebridge_add_library().");
        }
    }

    private void run(List<String> command) {
        getExec().exec(spec -> spec.commandLine(command));
    }
}
