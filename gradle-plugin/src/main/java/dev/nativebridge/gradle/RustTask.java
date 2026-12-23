package dev.nativebridge.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.process.ExecOperations;
import org.gradle.process.ExecResult;

import javax.inject.Inject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/** Runs programs of the Rust toolchain in the folder of the crate, so that its rust-toolchain.toml and .cargo/config.toml count. */
public abstract class RustTask extends DefaultTask {
    @Internal
    public abstract DirectoryProperty getCrateDirectory();

    @Input
    public abstract MapProperty<String, String> getEnvironment();

    /** Whether Gradle was started with --offline. */
    @Internal
    public abstract Property<Boolean> getOffline();

    /** Written by {@link ResolveRustToolchain}, which itself has none. */
    @InputFile
    @Optional
    public abstract RegularFileProperty getToolchain();

    @Inject
    protected abstract ExecOperations getExec();

    void checkCrate() {
        File directory = getCrateDirectory().get().getAsFile();
        if (!new File(directory, "Cargo.toml").isFile()) {
            throw new GradleException("No Cargo.toml in " + directory + ". Set nativeBridge.rust.crateDirectory.");
        }
    }

    /** Runs a program, shows its messages and returns what it printed. */
    String run(List<String> command) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (execute(command, out, System.err) != 0) {
            throw new GradleException("failed, see above: " + String.join(" ", command));
        }
        return text(out);
    }

    int execute(List<String> command, OutputStream out, OutputStream messages) {
        ExecResult result = getExec().exec(spec -> {
            spec.commandLine(command);
            spec.setWorkingDir(getCrateDirectory().get().getAsFile());
            spec.environment(getEnvironment().get());
            spec.setStandardOutput(out);
            spec.setErrorOutput(messages);
            spec.setIgnoreExitValue(true);
        });
        return result.getExitValue();
    }

    static String text(ByteArrayOutputStream bytes) {
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    /** What an earlier task found out. */
    static Properties read(RegularFileProperty file) throws IOException {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file.get().getAsFile().toPath())) {
            properties.load(in);
        }
        return properties;
    }

    /** Leaves an unchanged file alone, because Cargo looks at its time. */
    static void write(File file, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (!file.isFile() || !Arrays.equals(bytes, Files.readAllBytes(file.toPath()))) {
            Files.createDirectories(file.toPath().getParent());
            Files.write(file.toPath(), bytes);
        }
    }

    static void write(File file, Properties properties) throws IOException {
        StringBuilder text = new StringBuilder(); // not store(): that adds the time
        properties.stringPropertyNames().stream().sorted().forEach(name -> text.append(name).append('=')
                .append(properties.getProperty(name).replace("\\", "\\\\")).append('\n'));
        write(file, text.toString());
    }
}
