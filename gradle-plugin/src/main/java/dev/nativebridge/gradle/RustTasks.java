package dev.nativebridge.gradle;

import dev.nativebridge.generator.GeneratorConfig;
import org.gradle.api.Project;
import org.gradle.api.file.Directory;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.Sync;
import org.gradle.api.tasks.TaskProvider;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The Rust side, independent of the one for C++:
 *
 * <pre>
 * resolveRustToolchain ─┐
 * generateRustBindings ─┴ resolveCargoMetadata ─ scanRustNativeApi ─ generateRustDeclarations (Java)
 *                                                                       └ generateRustRegistration ─ buildRustNative ─ packageRustNative
 * </pre>
 */
final class RustTasks {
    private RustTasks() {}

    /** @return the task after which the crate is complete, for the IDE too */
    static TaskProvider<GenerateRustRegistration> register(Project project, NativeBridgeExtension extension, SourceSet main) {
        NativeBridgeExtension.Rust rust = extension.getRust();
        Provider<Directory> build = project.getLayout().getBuildDirectory();
        Provider<Directory> work = build.map(d -> d.dir("nativebridge/rust"));
        Provider<Directory> crates = build.map(d -> d.dir("generated/nativebridge-rust"));
        Provider<Directory> declared = build.map(d -> d.dir("generated/nativebridge-rust-declarations"));
        Provider<List<String>> features = project.provider(() -> {
            List<String> out = new ArrayList<>();
            if (!rust.getDefaultFeatures().get()) {
                out.add("--no-default-features");
            }
            if (!rust.getFeatures().get().isEmpty()) {
                out.addAll(List.of("--features", String.join(",", rust.getFeatures().get())));
            }
            return out;
        });

        TaskProvider<ResolveRustToolchain> toolchain = project.getTasks().register("resolveRustToolchain", ResolveRustToolchain.class, task -> {
            describe(task, "Finds Cargo and the targets to build for.");
            common(project, rust, task);
            task.getCargo().set(rust.getCargo());
            task.getTargets().set(rust.getTargets());
            task.getOutputFile().set(work.map(d -> d.file("toolchain.properties")));
            task.getCfgFile().set(work.map(d -> d.file("cfg.txt")));
        });
        TaskProvider<GenerateNativeBindings> bindings = project.getTasks().register("generateRustBindings", GenerateNativeBindings.class, task -> {
            describe(task, "Generates the Rust API of all compile dependencies.");
            task.getMaxHeapSize().set(extension.getMaxHeapSize());
            NativeBridgePlugin.configure(project, extension, main, task.getSettings());
            task.getSettings().getLanguage().set(GeneratorConfig.Language.RUST);
            task.getSettings().getNamespaces().set(rust.getModules());
            task.getSettings().getJenny().set(false);
            task.getSettings().getOutputDirectory().set(crates);
        });
        TaskProvider<ResolveCargoMetadata> metadata = project.getTasks().register("resolveCargoMetadata", ResolveCargoMetadata.class, task -> {
            describe(task, "Asks Cargo about the crate and what it depends on.");
            task.dependsOn(bindings); // the crate depends on it
            common(project, rust, task);
            task.getToolchain().set(toolchain.flatMap(ResolveRustToolchain::getOutputFile));
            task.getPackageName().set(rust.getPackageName());
            task.getFeatureArguments().set(features);
            task.getBindings().set(crates.map(d -> d.dir("nativebridge")));
            task.getOutputFile().set(work.map(d -> d.file("crate.properties")));
            task.getSourcesFile().set(build.map(d -> d.file("generated/nativebridge-rust-local/sources.txt")));
        });
        TaskProvider<ScanRustNativeApi> scan = project.getTasks().register("scanRustNativeApi", ScanRustNativeApi.class, task -> {
            describe(task, "Finds the Rust functions marked with #[native_methods].");
            task.dependsOn(bindings);
            common(project, rust, task);
            task.getToolchain().set(toolchain.flatMap(ResolveRustToolchain::getOutputFile));
            task.getCfgFile().set(toolchain.flatMap(ResolveRustToolchain::getCfgFile));
            task.getCrate().set(metadata.flatMap(ResolveCargoMetadata::getOutputFile));
            task.getTypes().set(crates.map(d -> d.file("metadata/types.tsv")));
            task.getProfile().set(rust.getProfile());
            task.getScannerDirectory().set(work.map(d -> d.dir("scanner")));
            task.getOutputFile().set(work.map(d -> d.file("natives.json")));
        });
        TaskProvider<GenerateRustDeclarations> declarations = project.getTasks().register("generateRustDeclarations", GenerateRustDeclarations.class, task -> {
            describe(task, "Generates Java classes for the Rust types marked with #[native_class].");
            task.getScan().set(scan.flatMap(ScanRustNativeApi::getOutputFile));
            task.getOutputDirectory().set(declared);
        });
        TaskProvider<GenerateRustRegistration> registration = project.getTasks().register("generateRustRegistration", GenerateRustRegistration.class, task -> {
            describe(task, "Lists those types for nativebridge::library!.");
            task.dependsOn(declarations);
            task.getNatives().set(declared.map(d -> d.file("metadata/natives.json")));
            task.getOutputDirectory().set(build.map(d -> d.dir("generated/nativebridge-rust-registration")));
        });
        TaskProvider<BuildRustNative> library = project.getTasks().register("buildRustNative", BuildRustNative.class, task -> {
            describe(task, "Builds the crate with Cargo.");
            task.dependsOn(registration);
            common(project, rust, task);
            task.getToolchain().set(toolchain.flatMap(ResolveRustToolchain::getOutputFile));
            task.getCrate().set(metadata.flatMap(ResolveCargoMetadata::getOutputFile));
            task.getLibraryName().set(rust.getLibraryName());
            task.getProfile().set(rust.getProfile());
            task.getFeatureArguments().set(features);
            task.getArguments().set(rust.getArguments());
            task.getTargetDirectory().set(work.map(d -> d.dir("target")));
            task.getOutputDirectory().set(work.map(d -> d.dir("libraries")));
        });
        TaskProvider<Sync> packaged = project.getTasks().register("packageRustNative", Sync.class, task -> {
            describe(task, "Puts the Rust libraries where NativeBridge.load looks for them.");
            Provider<String> folder = extension.getId().map(id -> "META-INF/nativebridge/" + id + "/natives");
            task.getInputs().property("folder", folder);
            task.from(library, files -> files.into(folder));
            task.into(work.map(d -> d.dir("resources")));
        });

        main.getJava().srcDir(rust.getEnabled().map(on -> on
                ? List.<Object>of(project.files(declared.map(d -> d.dir("java"))).builtBy(declarations)) : List.<Object>of()));
        main.getResources().srcDir(rust.getEnabled().map(on -> on ? List.<Object>of(packaged) : List.<File>of()));
        return registration;
    }

    private static void describe(org.gradle.api.Task task, String text) {
        task.setGroup(NativeBridgePlugin.GROUP);
        task.setDescription(text);
    }

    private static void common(Project project, NativeBridgeExtension.Rust rust, RustTask task) {
        task.getCrateDirectory().set(rust.getCrateDirectory());
        task.getEnvironment().set(rust.getEnvironment());
        task.getOffline().set(project.getGradle().getStartParameter().isOffline());
    }
}
