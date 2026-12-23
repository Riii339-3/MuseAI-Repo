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

/** Lists the native classes of the crate for nativebridge::library!, which registers them. */
@CacheableTask
public abstract class GenerateRustRegistration extends DefaultTask {
    /** natives.json from {@link GenerateRustDeclarations}. */
    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getNatives();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void generate() throws IOException {
        NativeApiGenerator.rustRegistration(getNatives().get().getAsFile().toPath(), getOutputDirectory().get().getAsFile().toPath());
    }
}
