package dev.nativebridge.gradle;

import org.gradle.api.Project;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.TaskProvider;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.Properties;

/**
 * What the surrounding build may or may not offer. ModDevGradle is optional and lives in another class
 * loader, toolchains exist since Gradle 6.7; both are therefore reached by reflection.
 */
final class HostBuild {
    static final String MOD_DEV_GRADLE = "net.neoforged.moddev";

    private HostBuild() {}

    /** A String property of ModDevGradle's {@code neoForge} extension; absent without that plugin. */
    static Provider<String> modDevGradle(Project project, String getter) {
        return project.provider(() -> {
            Object extension = project.getPluginManager().hasPlugin(MOD_DEV_GRADLE) ? project.getExtensions().findByName("neoForge") : null;
            if (extension == null) {
                return null;
            }
            try {
                return (String) extension.getClass().getMethod(getter).invoke(extension);
            } catch (InvocationTargetException e) {
                project.getLogger().info("NativeBridge: ModDevGradle has no answer to {}", getter, e.getCause()); // for example vanilla mode
            } catch (ReflectiveOperationException | ClassCastException e) {
                project.getLogger().warn("NativeBridge: cannot read {} from ModDevGradle: {}", getter, e.toString());
            }
            return null;
        });
    }

    /** Lets ModDevGradle run a task whenever the IDE reloads the project, so that completion works at once. */
    static void runOnIdeSync(Project project, TaskProvider<?> task) {
        project.getPluginManager().withPlugin(MOD_DEV_GRADLE, plugin -> {
            Object extension = project.getExtensions().findByName("neoForge");
            try {
                if (extension != null) {
                    extension.getClass().getMethod("ideSyncTask", TaskProvider.class).invoke(extension, task);
                }
            } catch (ReflectiveOperationException e) {
                project.getLogger().info("NativeBridge: ModDevGradle cannot run {} on IDE sync", task.getName(), e);
            }
        });
    }

    /** The project's Java toolchain, or the JVM running Gradle if there is none. */
    static Provider<File> javaHome(Project project) {
        return project.provider(() -> {
            Object service = project.getExtensions().findByName("javaToolchains");
            if (service == null) {
                return new File(System.getProperty("java.home"));
            }
            JavaPluginExtension java = project.getExtensions().getByType(JavaPluginExtension.class);
            Class<?> type = Class.forName("org.gradle.jvm.toolchain.JavaToolchainService", true, JavaPluginExtension.class.getClassLoader());
            Class<?> spec = Class.forName("org.gradle.jvm.toolchain.JavaToolchainSpec", true, type.getClassLoader());
            Object toolchain = JavaPluginExtension.class.getMethod("getToolchain").invoke(java);
            Object launcher = ((Provider<?>) type.getMethod("launcherFor", spec).invoke(service, toolchain)).get();
            Object metadata = call("org.gradle.jvm.toolchain.JavaLauncher", "getMetadata", launcher);
            Object directory = call("org.gradle.jvm.toolchain.JavaInstallationMetadata", "getInstallationPath", metadata);
            return ((org.gradle.api.file.Directory) directory).getAsFile();
        });
    }

    private static Object call(String type, String method, Object target) throws ReflectiveOperationException {
        Method m = Class.forName(type, true, JavaPluginExtension.class.getClassLoader()).getMethod(method);
        return m.invoke(target);
    }

    /** Vendor and exact version, from the "release" file every JDK has. */
    static String describeJdk(File home) {
        File release = new File(home, "release");
        if (!release.isFile()) {
            return home.getPath();
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(release.toPath())) {
            properties.load(in);
        } catch (IOException e) {
            return home.getPath();
        }
        return properties.getProperty("IMPLEMENTOR", "") + " " + properties.getProperty("JAVA_VERSION", "") + " "
                + properties.getProperty("JAVA_RUNTIME_VERSION", "");
    }
}
