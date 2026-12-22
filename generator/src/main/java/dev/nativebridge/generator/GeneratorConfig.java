package dev.nativebridge.generator;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Input of one generator run. Plain mutable fields; the Gradle plugin and tests fill them in. */
public final class GeneratorConfig {
    /** How much of the scanned API is generated. */
    public enum Mode {
        /** Everything that is not excluded. */
        ALL,
        /** Only what is reachable from {@link #roots}. */
        REACHABLE,
        /** Everything, but the expensive extras (Jenny proxies) only for what is reachable from {@link #roots}. */
        HYBRID
    }

    /** Identifies this library's metadata inside the mod JAR: META-INF/nativebridge/&lt;id&gt;/. */
    public String id = "nativebridge";
    public Path outputDirectory;

    public List<Path> compileClasspath = new ArrayList<>();
    /** Used only to report differences to the compile classpath. */
    public List<Path> runtimeClasspath = new ArrayList<>();

    public boolean includeJdk = true;
    /** JDK whose java.* API is generated; null means the JVM running the generator. */
    public Path javaHome;
    public int javaVersion = 21;
    public List<String> jdkModules = new ArrayList<>(List.of("java.base"));

    public boolean publicMembers = true;
    public boolean protectedMembers;
    public boolean packagePrivateMembers;
    public boolean privateMembers;

    /** Package prefixes; "sun." and "sun" both match sun and everything below. */
    public List<String> excludedPackages = new ArrayList<>();
    /** Class names in source or binary form; '*' is a wildcard. Nested classes are excluded with their outer class. */
    public List<String> excludedClasses = new ArrayList<>();
    /** "pkg.Class#method" or "pkg.Class#method(I)V"; '*' is a wildcard. */
    public List<String> excludedMethods = new ArrayList<>();
    /** "pkg.Class#field"; '*' is a wildcard. */
    public List<String> excludedFields = new ArrayList<>();
    /** JAR file names; '*' is a wildcard. */
    public List<String> excludedJars = new ArrayList<>();

    public Mode mode = Mode.ALL;
    /** Class names or "pkg.*" patterns where the reachability search starts. */
    public List<String> roots = new ArrayList<>();

    /** Compile to runtime names. Empty means both namespaces are the same, as on NeoForge 1.20.2 and later. */
    public Path mappingFile;

    /** Java package prefix to C++ namespace ("net.minecraft" to "minecraft"). The longest prefix wins. */
    public Map<String, String> namespaces = new LinkedHashMap<>(Map.of(
            "java", "java",
            "net.minecraft", "minecraft",
            "net.neoforged", "neoforge",
            "net.neoforged.neoforge", "neoforge"));
    /** Namespace of packages without an entry in {@link #namespaces}. */
    public String externalNamespace = "external";

    /** How many return types deep a public header pulls in other classes, so that chained calls work with one include. */
    public int includeDepth = 3;
    /** Upper limit of classes per public header, not counting JDK classes. The nearest classes are kept. */
    public int maxIncludes = 200;

    public boolean jenny;
    /** Classes per generated Jenny source file. */
    public int jennyChunkSize = 200;

    /** Written to the manifest and checked at start-up. Null means unknown. */
    public String minecraftVersion;
    public String neoForgeVersion;
}
