package dev.nativebridge.gradle;

import dev.nativebridge.generator.GeneratorConfig;
import org.gradle.api.Action;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.artifacts.component.ComponentIdentifier;
import org.gradle.api.artifacts.component.ModuleComponentIdentifier;
import org.gradle.api.artifacts.component.ProjectComponentIdentifier;
import org.gradle.api.artifacts.result.ResolvedDependencyResult;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.Directory;
import org.gradle.api.file.FileCollection;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.JavaCompile;

import javax.inject.Inject;
import java.io.File;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Connects the generator to the dependencies Gradle has already resolved. Knows nothing about Minecraft. */
public class NativeBridgePlugin implements Plugin<Project> {
    static final String GROUP = "nativebridge";

    /** Unlike Project, these may be used while tasks run, even with the configuration cache. */
    interface Services {
        @Inject
        FileSystemOperations getFiles();
    }

    @Override
    public void apply(Project project) {
        project.getPluginManager().apply(JavaPlugin.class);
        NativeBridgeExtension extension = project.getExtensions().create("nativeBridge", NativeBridgeExtension.class);
        setDefaults(project, extension);

        SourceSet main = project.getExtensions().getByType(SourceSetContainer.class).getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        Provider<Directory> generated = project.getLayout().getBuildDirectory().dir("generated/nativebridge");

        TaskProvider<WriteLocalCMakeSettings> local = project.getTasks().register("writeNativeBridgeCMakeSettings",
                WriteLocalCMakeSettings.class, task -> {
                    task.setGroup(GROUP);
                    task.setDescription("Tells CMake which JDK Gradle uses.");
                    task.getJavaHome().set(extension.getJavaHome().map(d -> d.getAsFile().getAbsolutePath()));
                    task.getSourceDirectories().set(project.provider(() -> cppSources(project, extension).getFiles().stream()
                            .map(File::getAbsolutePath).collect(Collectors.toList())));
                    task.getOutputFile().set(project.getLayout().getBuildDirectory().file("generated/nativebridge-local/NativeBridgeLocal.cmake"));
                });

        TaskProvider<GenerateNativeBindings> generate = project.getTasks().register("generateNativeBindings", GenerateNativeBindings.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Generates the C++ API of all compile dependencies.");
            task.dependsOn(local);
            task.getMaxHeapSize().set(extension.getMaxHeapSize());
            configure(project, extension, main, task.getSettings());
            task.getSettings().getLanguage().set(GeneratorConfig.Language.CPP);
            task.getSettings().getNamespaces().set(extension.getCpp().getNamespaces());
            task.getSettings().getJenny().set(extension.getJenny().getEnabled());
            task.getSettings().getOutputDirectory().set(generated);
        });

        main.getResources().srcDir(project.files(generated.map(d -> d.dir("resources"))).builtBy(generate));
        addBootstrap(project);
        registerJenny(project, extension, main, generated, generate);
        TaskProvider<GenerateNativeRegistration> registration = registerNativeApi(project, extension, main, generated, generate);
        registerCMake(project, extension, main, registration);
        TaskProvider<?> rust = RustTasks.register(project, extension, main);

        TaskProvider<Task> all = project.getTasks().register("generateNativeBridge", task -> {
            task.setGroup(GROUP);
            task.setDescription("Generates everything: the C++ and Rust API for Java classes and the Java API for C++ and Rust types.");
            task.dependsOn(generate, registration, extension.getRust().getEnabled().map(on -> on ? List.of(rust) : List.of()));
        });
        HostBuild.runOnIdeSync(project, all);
    }

    private static void setDefaults(Project project, NativeBridgeExtension extension) {
        extension.getId().convention(project.getName());
        extension.getMaxHeapSize().convention("2g");
        extension.getJavaHome().convention(project.getLayout().dir(HostBuild.javaHome(project)));
        extension.getMinecraftVersion().convention(HostBuild.modDevGradle(project, "getMinecraftVersion"));
        extension.getNeoForgeVersion().convention(HostBuild.modDevGradle(project, "getVersion"));

        NativeBridgeExtension.Scan scan = extension.getScan();
        scan.getMode().convention(ScanMode.ALL_DEPENDENCIES);
        scan.getIncludeTransitive().convention(true);
        scan.getIncludeJdk().convention(true);
        scan.getJdkModules().convention(List.of("java.base"));
        scan.getCompareRuntimeClasspath().convention(true);
        scan.getMembers().getIncludePublic().convention(true);
        scan.getMembers().getIncludeProtected().convention(false);
        scan.getMembers().getIncludePackagePrivate().convention(false);
        scan.getMembers().getIncludePrivate().convention(false);
        scan.getMembers().getIncludeSynthetic().convention(false);

        extension.getCpp().getIncludeDepth().convention(3);
        extension.getCpp().getMaxIncludes().convention(200);

        extension.getJenny().getEnabled().convention(false);
        extension.getJenny().getVersion().convention("1.3.0");
        extension.getJenny().getChunkSize().convention(200);

        extension.getCmake().getEnabled().convention(false);
        extension.getCmake().getSourceDirectory().convention(project.getLayout().getProjectDirectory());
        extension.getCmake().getBuildType().convention("Release");
        extension.getCmake().getExecutable().convention("cmake");

        NativeBridgeExtension.Rust rust = extension.getRust();
        rust.getEnabled().convention(false);
        rust.getCrateDirectory().convention(project.getLayout().getProjectDirectory().dir("src/main/rust"));
        rust.getLibraryName().convention(project.provider(() -> extension.getId().get() + (extension.getCmake().getEnabled().get() ? "_rust" : "")));
        rust.getProfile().convention("release");
        rust.getDefaultFeatures().convention(true);
        rust.getModules().convention(extension.getCpp().getNamespaces());
    }

    static void configure(Project project, NativeBridgeExtension e, SourceSet main, GenerateNativeBindings.Settings s) {
        NativeBridgeExtension.Scan scan = e.getScan();
        Configuration compile = project.getConfigurations().getByName(main.getCompileClasspathConfigurationName());
        Configuration runtime = project.getConfigurations().getByName(main.getRuntimeClasspathConfigurationName());
        s.getCompileClasspath().from(select(project, compile, e));
        s.getRuntimeClasspath().from(scan.getCompareRuntimeClasspath().map(on -> on ? runtime : project.files()));
        s.getMappingFile().set(e.getMappingFile());
        s.getJavaHome().set(e.getJavaHome());
        s.getJdk().set(e.getJavaHome().map(d -> HostBuild.describeJdk(d.getAsFile())));
        s.getJavaVersion().set(project.provider(() -> Integer.parseInt(
                project.getExtensions().getByType(JavaPluginExtension.class).getTargetCompatibility().getMajorVersion())));
        s.getId().set(e.getId());
        s.getMinecraftVersion().set(e.getMinecraftVersion());
        s.getNeoForgeVersion().set(e.getNeoForgeVersion());
        s.getMode().set(scan.getMode());
        s.getRoots().set(scan.getRoots());
        s.getIncludeJdk().set(scan.getIncludeJdk());
        s.getJdkModules().set(scan.getJdkModules());
        s.getIncludePublic().set(scan.getMembers().getIncludePublic());
        s.getIncludeProtected().set(scan.getMembers().getIncludeProtected());
        s.getIncludePackagePrivate().set(scan.getMembers().getIncludePackagePrivate());
        s.getIncludePrivate().set(scan.getMembers().getIncludePrivate());
        s.getIncludeSynthetic().set(scan.getMembers().getIncludeSynthetic());
        s.getRustFieldNames().set(e.getRust().getFieldNames());
        s.getNonNullFields().set(e.getRust().getNonNullFields());
        s.getNullableFields().set(e.getRust().getNullableFields());
        s.getExcludedPackages().set(e.getExclude().getPackages());
        s.getExcludedPackages().add("dev.nativebridge"); // the bootstrap is only needed from Java
        s.getExcludedClasses().set(e.getExclude().getClasses());
        s.getExcludedMethods().set(e.getExclude().getMembers().getMethods());
        s.getExcludedFields().set(e.getExclude().getMembers().getFields());
        s.getExcludedJars().set(e.getExclude().getJars());
        s.getIncludeDepth().set(e.getCpp().getIncludeDepth());
        s.getMaxIncludes().set(e.getCpp().getMaxIncludes());
        s.getJennyChunkSize().set(e.getJenny().getChunkSize());
    }

    /** The classpath without excluded and, if so configured, without transitive dependencies. */
    private static FileCollection select(Project project, Configuration classpath, NativeBridgeExtension extension) {
        return project.files(project.provider(() -> {
            List<Pattern> excluded = extension.getExclude().getDependencies().get().stream()
                    .map(NativeBridgePlugin::glob).collect(Collectors.toList());
            boolean transitive = extension.getScan().getIncludeTransitive().get();
            if (transitive && excluded.isEmpty()) {
                return classpath;
            }
            Set<ComponentIdentifier> direct = transitive ? Set.of() : classpath.getIncoming().getResolutionResult().getRoot()
                    .getDependencies().stream().filter(ResolvedDependencyResult.class::isInstance)
                    .map(d -> ((ResolvedDependencyResult) d).getSelected().getId()).collect(Collectors.toSet());
            return classpath.getIncoming().artifactView(view -> view.componentFilter(id -> {
                boolean named = id instanceof ModuleComponentIdentifier || id instanceof ProjectComponentIdentifier;
                return !named || (transitive || direct.contains(id)) && excluded.stream().noneMatch(p -> p.matcher(coordinates(id)).matches());
            })).getFiles();
        }));
    }

    private static String coordinates(ComponentIdentifier id) {
        if (id instanceof ModuleComponentIdentifier) {
            ModuleComponentIdentifier module = (ModuleComponentIdentifier) id;
            return module.getGroup() + ":" + module.getModule();
        }
        return ((ProjectComponentIdentifier) id).getProjectPath(); // ":subproject"
    }

    private static Pattern glob(String text) {
        return Pattern.compile(Pattern.quote(text).replace("*", "\\E.*\\Q"));
    }

    private static void addBootstrap(Project project) {
        String version = NativeBridgePlugin.class.getPackage().getImplementationVersion();
        String notation = "dev.nativebridge:bootstrap:" + (version == null ? "0.5.0" : version);
        project.getDependencies().add(JavaPlugin.IMPLEMENTATION_CONFIGURATION_NAME, notation);
        // Jar-in-Jar lets several mods share one copy, NeoForge keeps the newest.
        project.getPluginManager().withPlugin(HostBuild.MOD_DEV_GRADLE, p -> project.getDependencies().add("jarJar", notation));
    }

    private static void registerJenny(Project project, NativeBridgeExtension extension, SourceSet main, Provider<Directory> generated,
            TaskProvider<GenerateNativeBindings> generate) {
        Configuration processor = project.getConfigurations().create("nativeBridgeJenny", c -> {
            c.setCanBeConsumed(false);
            c.setDescription("Jenny's annotation processor.");
            c.defaultDependencies(d -> {
                String version = extension.getJenny().getVersion().get();
                d.add(project.getDependencies().create("io.github.landerlyoung:jenny-compiler:" + version));
                d.add(project.getDependencies().create("io.github.landerlyoung:jenny-annotation:" + version));
            });
        });
        Provider<Directory> output = project.getLayout().getBuildDirectory().dir("generated/nativebridge-jenny");
        Property<Boolean> enabled = extension.getJenny().getEnabled();
        FileSystemOperations files = project.getObjects().newInstance(Services.class).getFiles();
        TaskProvider<JavaCompile> jenny = project.getTasks().register("generateJennyProxies", JavaCompile.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Runs Jenny on the generated proxy requests.");
            task.onlyIf(t -> enabled.get());
            task.source(project.files(generated.map(d -> d.dir("jenny"))).builtBy(generate).getAsFileTree());
            task.setClasspath(project.files(main.getCompileClasspath(), processor));
            task.getOptions().setAnnotationProcessorPath(processor);
            task.getDestinationDirectory().set(project.getLayout().getBuildDirectory().dir("tmp/nativebridge-jenny"));
            task.getOptions().getCompilerArgs().add("-proc:only");
            task.getOptions().getCompilerArgumentProviders().add(
                    () -> List.of("-Ajenny.outputDirectory=" + output.get().getAsFile().getAbsolutePath()));
            task.getOutputs().dir(output);
            task.doFirst(new Action<Task>() { // not a lambda: Gradle could not track it as an input
                @Override
                public void execute(Task t) {
                    files.delete(spec -> spec.delete(output));
                }
            });
        });
        generate.configure(task -> task.finalizedBy(jenny));
    }

    private static FileCollection cppSources(Project project, NativeBridgeExtension extension) {
        ConfigurableFileCollection configured = extension.getNativeApi().getSourceDirectories();
        return project.files(project.provider(() -> configured.getFrom().isEmpty() ? "src/main/cpp" : configured));
    }

    private static TaskProvider<GenerateNativeRegistration> registerNativeApi(Project project, NativeBridgeExtension extension, SourceSet main,
            Provider<Directory> generated, TaskProvider<GenerateNativeBindings> generate) {
        NativeBridgeExtension.NativeApi api = extension.getNativeApi();
        Provider<Directory> output = project.getLayout().getBuildDirectory().dir("generated/nativebridge-declarations");
        TaskProvider<GenerateNativeDeclarations> declarations = project.getTasks().register("generateNativeDeclarations",
                GenerateNativeDeclarations.class, task -> {
                    task.setGroup(GROUP);
                    task.setDescription("Generates Java classes for the C++ classes marked with NB_NATIVE_CLASS.");
                    task.dependsOn(generate);
                    task.getSourceDirectories().from(cppSources(project, extension));
                    task.getIncludeDirectories().from(generated.map(d -> d.dir("include")), api.getIncludeDirectories());
                    task.getClassDatabase().set(generated.map(d -> d.file("metadata/classes.json")));
                    task.getCompilerArguments().set(api.getCompilerArguments());
                    task.getClang().set(api.getClang());
                    task.getJavaHome().set(extension.getJavaHome());
                    task.getOutputDirectory().set(output);
                });
        TaskProvider<GenerateNativeRegistration> registration = project.getTasks().register("generateNativeRegistration",
                GenerateNativeRegistration.class, task -> {
                    task.setGroup(GROUP);
                    task.setDescription("Generates the JNI functions behind those Java classes and their registration.");
                    task.dependsOn(declarations);
                    task.getNatives().set(output.map(d -> d.file("metadata/natives.json")));
                    task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("generated/nativebridge-registration"));
                });
        main.getJava().srcDir(project.files(output.map(d -> d.dir("java"))).builtBy(declarations));
        project.getTasks().named(main.getCompileJavaTaskName(), JavaCompile.class, task -> {
            if (task.getOptions().getEncoding() == null) {
                task.getOptions().setEncoding("UTF-8"); // comments are copied from C++
            }
        });
        return registration;
    }

    private static void registerCMake(Project project, NativeBridgeExtension extension, SourceSet main,
            TaskProvider<GenerateNativeRegistration> registration) {
        TaskProvider<BuildNativeLibrary> build = project.getTasks().register("buildNativeLibrary", BuildNativeLibrary.class, task -> {
            task.setGroup(GROUP);
            task.setDescription("Builds the native library with CMake and packages it as a resource.");
            task.dependsOn(registration, "generateNativeBindings", "generateJennyProxies");
            task.getId().set(extension.getId());
            task.getExecutable().set(extension.getCmake().getExecutable());
            task.getBuildType().set(extension.getCmake().getBuildType());
            task.getArguments().set(extension.getCmake().getArguments());
            task.getSourceDirectory().set(extension.getCmake().getSourceDirectory());
            task.getBuildDirectory().set(project.getLayout().getBuildDirectory().dir("nativebridge/cmake"));
            task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir("nativebridge/resources"));
        });
        main.getResources().srcDir(extension.getCmake().getEnabled().map(on -> on ? List.<Object>of(build) : List.<File>of()));
    }
}
