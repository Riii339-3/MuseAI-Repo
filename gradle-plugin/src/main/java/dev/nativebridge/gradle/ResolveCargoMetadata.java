package dev.nativebridge.gradle;

import dev.nativebridge.generator.CargoProject;
import dev.nativebridge.generator.NativeApiException;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

/** Asks Cargo which crate becomes the library and where its source is. */
public abstract class ResolveCargoMetadata extends RustTask {
    @Input
    @Optional
    public abstract Property<String> getPackageName();

    /** Arguments that select features. */
    @Input
    public abstract ListProperty<String> getFeatureArguments();

    /** The generated crate "nativebridge". */
    @Internal
    public abstract DirectoryProperty getBindings();

    /** Properties "package", "root" and "features". */
    @OutputFile
    public abstract RegularFileProperty getOutputFile();

    /** Tells the generated crate where to look for the classes that are used. Kept out of the cacheable task that writes the crate. */
    @OutputFile
    public abstract RegularFileProperty getSourcesFile();

    public ResolveCargoMetadata() {
        getOutputs().upToDateWhen(t -> false); // only Cargo knows which files matter
    }

    @TaskAction
    public void resolve() throws IOException {
        List<String> command = new ArrayList<>(List.of(read(getToolchain()).getProperty("cargo"), "metadata", "--format-version", "1"));
        command.addAll(getFeatureArguments().get());
        if (getOffline().get()) {
            command.add("--offline");
        }
        CargoProject project;
        try {
            project = CargoProject.read(run(command), getPackageName().getOrNull(), getBindings().get().getAsFile().toPath());
        } catch (NativeApiException e) {
            throw new GradleException(e.getMessage(), e);
        }
        Properties out = new Properties();
        out.setProperty("package", project.packageName);
        out.setProperty("root", project.crateRoot.toString());
        out.setProperty("features", String.join(",", project.features));
        write(getOutputFile().get().getAsFile(), out);
        write(getSourcesFile().get().getAsFile(), project.sourceFolders.stream().map(f -> f + "\n").collect(Collectors.joining()));
    }
}
