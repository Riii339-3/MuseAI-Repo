package dev.nativebridge.gradle;

import dev.nativebridge.generator.NativeApiGenerator;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;

/** Writes the JNI functions behind the generated Java classes and registers them. */
@CacheableTask
public abstract class GenerateNativeRegistration extends DefaultTask {
    /** natives.json from {@link GenerateNativeDeclarations}. */
    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getNatives();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void generate() throws IOException {
        NativeApiGenerator.registration(getNatives().get().getAsFile().toPath(), getOutputDirectory().get().getAsFile().toPath());
    }
}
