package dev.nativebridge.gradle;

import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds Cargo and asks for its version and the properties of the target. */
public abstract class ResolveRustToolchain extends RustTask {
    private static final int OLDEST = 82; // 1.82: unsafe(no_mangle), unsafe extern
    private static final boolean WINDOWS = File.separatorChar == '\\';

    @Input
    @Optional
    public abstract Property<String> getCargo();

    @Input
    public abstract ListProperty<String> getTargets();

    /** Properties "cargo", "host" and "targets". */
    @OutputFile
    public abstract RegularFileProperty getOutputFile();

    /** What cfg(...) means for the first target, one per line. */
    @OutputFile
    public abstract RegularFileProperty getCfgFile();

    public ResolveRustToolchain() {
        getOutputs().upToDateWhen(t -> false); // rustup may have updated it
    }

    @TaskAction
    public void resolve() throws IOException {
        checkCrate();
        String cargo = find();
        String rustc = new File(cargo).isAbsolute() ? new File(new File(cargo).getParentFile(), WINDOWS ? "rustc.exe" : "rustc").getPath() : "rustc";
        String version = run(List.of(rustc, "-vV"));
        Matcher release = Pattern.compile("release: 1\\.(\\d+)\\S*").matcher(version);
        if (release.find() && Integer.parseInt(release.group(1)) < OLDEST) {
            throw new GradleException("NativeBridge needs Rust 1." + OLDEST + " or newer, found " + release.group() + ". Run: rustup update stable");
        }
        Matcher host = Pattern.compile("host: (\\S+)").matcher(version);
        if (!host.find()) {
            throw new GradleException(rustc + " did not say which machine it is for:\n" + version);
        }
        List<String> targets = getTargets().get().isEmpty() ? List.of(host.group(1)) : getTargets().get();
        getLogger().info("NativeBridge: {} {}, targets {}", cargo, release.group(), targets);

        Properties out = new Properties();
        out.setProperty("cargo", cargo);
        out.setProperty("host", host.group(1));
        out.setProperty("targets", String.join(",", targets));
        write(getOutputFile().get().getAsFile(), out);
        write(getCfgFile().get().getAsFile(), run(List.of(rustc, "--print", "cfg", "--target", targets.get(0))));
    }

    private String find() {
        if (getCargo().isPresent()) {
            if (!works(getCargo().get())) {
                throw new GradleException("cannot run '" + getCargo().get() + " --version'. Check nativeBridge.rust.cargo.");
            }
            return getCargo().get();
        }
        // An IDE that was not started from a shell often has a PATH without the folder of rustup.
        String name = WINDOWS ? "cargo.exe" : "cargo";
        List<String> candidates = new ArrayList<>(List.of("cargo"));
        if (System.getenv("CARGO_HOME") != null) {
            candidates.add(System.getenv("CARGO_HOME") + File.separator + "bin" + File.separator + name);
        }
        candidates.add(System.getProperty("user.home") + File.separator + ".cargo" + File.separator + "bin" + File.separator + name);
        for (String candidate : candidates) {
            if (works(candidate)) {
                return candidate;
            }
        }
        throw new GradleException("Rust is needed for nativeBridge.rust, but cargo was not found. Install it from https://rustup.rs, "
                + "or set nativeBridge.rust.cargo to the path of cargo.");
    }

    private boolean works(String cargo) {
        try {
            return execute(List.of(cargo, "--version"), new ByteArrayOutputStream(), new ByteArrayOutputStream()) == 0;
        } catch (GradleException e) { // there is no such program
            return false;
        }
    }
}
