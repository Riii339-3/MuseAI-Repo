package dev.nativebridge.gradle;

import dev.nativebridge.generator.NativeBridgeGenerator;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Lists the functions marked with #[native_methods]. Reads the source with a small Rust program, which is built first. */
public abstract class ScanRustNativeApi extends RustTask {
    /** From {@link ResolveCargoMetadata}. */
    @InputFile
    public abstract RegularFileProperty getCrate();

    /** From {@link ResolveRustToolchain}. */
    @InputFile
    public abstract RegularFileProperty getCfgFile();

    /** types.tsv of the generated crate. */
    @InputFile
    public abstract RegularFileProperty getTypes();

    @Input
    public abstract Property<String> getProfile();

    /** Where the scanner is built. */
    @Internal
    public abstract DirectoryProperty getScannerDirectory();

    @OutputFile
    public abstract RegularFileProperty getOutputFile();

    public ScanRustNativeApi() {
        getOutputs().upToDateWhen(t -> false); // which files belong to the crate is only known after reading them
    }

    @TaskAction
    public void scan() throws IOException {
        Properties toolchain = read(getToolchain());
        Properties crate = read(getCrate());
        File directory = getScannerDirectory().get().getAsFile();
        NativeBridgeGenerator.writeRustScanner(directory.toPath());
        String host = toolchain.getProperty("host");
        File target = new File(directory, "target");
        // With --target, because the project's .cargo/config.toml may name another one.
        List<String> build = new ArrayList<>(List.of(toolchain.getProperty("cargo"), "build", "--quiet", "--target", host, "--target-dir",
                target.getPath(), "--manifest-path", new File(directory, "nativebridge-scan/Cargo.toml").getPath()));
        if (getOffline().get()) {
            build.add("--offline");
        }
        run(build);

        File cfgs = new File(getTemporaryDir(), "cfgs.txt");
        try (Stream<String> lines = Files.lines(getCfgFile().get().getAsFile().toPath())) {
            boolean release = "release".equals(getProfile().get());
            Stream<String> features = Stream.of(crate.getProperty("features").split(",")).filter(f -> !f.isEmpty()).map(f -> "feature=\"" + f + "\"");
            write(cfgs, Stream.concat(lines.filter(l -> !release || !l.equals("debug_assertions")), features).collect(Collectors.joining("\n")));
        }
        String program = new File(target, host + "/debug/nativebridge-scan" + (host.contains("windows") ? ".exe" : "")).getPath();
        ByteArrayOutputStream problems = new ByteArrayOutputStream();
        int status = execute(List.of(program, "--crate", crate.getProperty("root"), "--cfgs", cfgs.getPath(),
                "--types", getTypes().get().getAsFile().getPath(), "--base", getCrateDirectory().get().getAsFile().getPath(),
                "--output", getOutputFile().get().getAsFile().getPath()), System.out, problems);
        if (status != 0) {
            throw new GradleException(text(problems).trim());
        }
    }
}
