package dev.nativebridge.gradle;

import dev.nativebridge.generator.CargoProject;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;

import javax.inject.Inject;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Builds the crate with Cargo, once per target. */
public abstract class BuildRustNative extends RustTask {
    /** From {@link ResolveCargoMetadata}. */
    @InputFile
    public abstract RegularFileProperty getCrate();

    @Input
    public abstract Property<String> getLibraryName();

    @Input
    public abstract Property<String> getProfile();

    @Input
    public abstract ListProperty<String> getFeatureArguments();

    @Input
    public abstract ListProperty<String> getArguments();

    /** Cargo's target folder. Not the one of the IDE, which would wait for this build and the other way round. */
    @Internal
    public abstract DirectoryProperty getTargetDirectory();

    /** One folder per platform. */
    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @Inject
    protected abstract FileSystemOperations getFiles();

    public BuildRustNative() {
        getOutputs().upToDateWhen(t -> false); // only Cargo knows which files take part; it is quick when nothing changed
    }

    @TaskAction
    public void build() throws IOException {
        Properties toolchain = read(getToolchain());
        Properties crate = read(getCrate());
        Path root = Path.of(crate.getProperty("root"));
        Map<String, File> libraries = new LinkedHashMap<>();
        for (String target : toolchain.getProperty("targets").split(",")) {
            List<String> command = new ArrayList<>(List.of(toolchain.getProperty("cargo"), "build", "--message-format", "json-render-diagnostics",
                    "--package", crate.getProperty("package"), "--lib", "--profile", getProfile().get(), "--target", target,
                    "--target-dir", getTargetDirectory().get().getAsFile().getPath()));
            command.addAll(getFeatureArguments().get());
            command.addAll(getArguments().get());
            if (getOffline().get()) {
                command.add("--offline");
            }
            Path library = CargoProject.builtLibrary(run(command), root);
            if (library == null) {
                throw new GradleException("Cargo built no dynamic library for " + target + ". Does that target support crate-type cdylib?");
            }
            libraries.put(target, library.toFile());
        }
        getFiles().sync(spec -> {
            libraries.forEach((target, file) -> spec.from(file, f -> {
                f.into(CargoProject.platform(target));
                f.rename(n -> CargoProject.libraryFile(getLibraryName().get(), target));
            }));
            spec.into(getOutputDirectory());
        });
    }
}
