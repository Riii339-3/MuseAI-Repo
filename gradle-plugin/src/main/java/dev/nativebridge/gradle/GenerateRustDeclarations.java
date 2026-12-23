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

/** Writes the Java classes for the Rust types marked with #[native_class]. */
@CacheableTask
public abstract class GenerateRustDeclarations extends DefaultTask {
    /** From {@link ScanRustNativeApi}. */
    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getScan();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void generate() throws IOException {
        NativeApiGenerator.Report r = NativeApiGenerator.rustDeclarations(
                getScan().get().getAsFile().toPath(), getOutputDirectory().get().getAsFile().toPath());
        getLogger().lifecycle("NativeBridge: {} native class(es) with {} function(s) in Rust, {} file(s) changed", r.classes, r.methods, r.changedFiles);
    }
}
