package dev.nativebridge.gradle;

import org.gradle.api.Action;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;

import javax.inject.Inject;

/** The {@code nativeBridge { }} block. Every setting has a working default. */
public abstract class NativeBridgeExtension {
    private final Scan scan;
    private final Exclude exclude;
    private final Cpp cpp;
    private final NativeApi nativeApi;
    private final Jenny jenny;
    private final CMake cmake;

    @Inject
    public NativeBridgeExtension(ObjectFactory objects) {
        scan = objects.newInstance(Scan.class);
        exclude = objects.newInstance(Exclude.class);
        cpp = objects.newInstance(Cpp.class);
        nativeApi = objects.newInstance(NativeApi.class);
        jenny = objects.newInstance(Jenny.class);
        cmake = objects.newInstance(CMake.class);
    }

    /** First argument after the anchor class in {@code NativeBridge.load}. Default: the project name. */
    public abstract Property<String> getId();

    /**
     * Mapping from compile to runtime names (TSRG, SRG or ProGuard format). Leave it unset for NeoForge
     * 1.20.2 and later, where both are the official names.
     */
    public abstract RegularFileProperty getMappingFile();

    /** JDK whose java.* API is generated and whose jni.h is used. Default: the project's toolchain. */
    public abstract DirectoryProperty getJavaHome();

    /** Heap of the generator process. */
    public abstract Property<String> getMaxHeapSize();

    /** Default: taken from ModDevGradle. */
    public abstract Property<String> getMinecraftVersion();

    /** Default: taken from ModDevGradle. */
    public abstract Property<String> getNeoForgeVersion();

    public Scan getScan() {
        return scan;
    }

    public void scan(Action<? super Scan> action) {
        action.execute(scan);
    }

    public Exclude getExclude() {
        return exclude;
    }

    public void exclude(Action<? super Exclude> action) {
        action.execute(exclude);
    }

    public Cpp getCpp() {
        return cpp;
    }

    public void cpp(Action<? super Cpp> action) {
        action.execute(cpp);
    }

    public NativeApi getNativeApi() {
        return nativeApi;
    }

    public void nativeApi(Action<? super NativeApi> action) {
        action.execute(nativeApi);
    }

    public Jenny getJenny() {
        return jenny;
    }

    public void jenny(Action<? super Jenny> action) {
        action.execute(jenny);
    }

    public CMake getCmake() {
        return cmake;
    }

    public void cmake(Action<? super CMake> action) {
        action.execute(cmake);
    }

    public abstract static class Scan {
        private final Members members;

        @Inject
        public Scan(ObjectFactory objects) {
            members = objects.newInstance(Members.class);
        }

        public abstract Property<ScanMode> getMode();

        /** Whether dependencies of dependencies are included. */
        public abstract Property<Boolean> getIncludeTransitive();

        /** Whether java.* is generated too, so that List or UUID are typed. */
        public abstract Property<Boolean> getIncludeJdk();

        public abstract ListProperty<String> getJdkModules();

        /** Whether differences between compile and runtime classpath are reported. */
        public abstract Property<Boolean> getCompareRuntimeClasspath();

        /** Classes or "pkg.*" patterns where REACHABLE and HYBRID start. */
        public abstract ListProperty<String> getRoots();

        public void roots(String... patterns) {
            getRoots().addAll(patterns);
        }

        public Members getMembers() {
            return members;
        }

        public void members(Action<? super Members> action) {
            action.execute(members);
        }
    }

    /** Which visibilities are generated, for classes as well as for their members. */
    public abstract static class Members {
        public abstract Property<Boolean> getIncludePublic();

        public abstract Property<Boolean> getIncludeProtected();

        public abstract Property<Boolean> getIncludePackagePrivate();

        public abstract Property<Boolean> getIncludePrivate();
    }

    /** Blacklist. '*' is a wildcard everywhere. */
    public abstract static class Exclude {
        private final ExcludedMembers members;

        @Inject
        public Exclude(ObjectFactory objects) {
            members = objects.newInstance(ExcludedMembers.class);
        }

        public abstract ListProperty<String> getPackages();

        public abstract ListProperty<String> getClasses();

        public abstract ListProperty<String> getJars();

        public abstract ListProperty<String> getDependencies();

        /** Packages including everything below them. */
        public void packages(String... names) {
            getPackages().addAll(names);
        }

        public void classes(String... names) {
            getClasses().addAll(names);
        }

        /** JAR file names. */
        public void jars(String... names) {
            getJars().addAll(names);
        }

        /** "group:name". */
        public void dependencies(String... notations) {
            getDependencies().addAll(notations);
        }

        public ExcludedMembers getMembers() {
            return members;
        }

        public void members(Action<? super ExcludedMembers> action) {
            action.execute(members);
        }
    }

    public abstract static class ExcludedMembers {
        public abstract ListProperty<String> getMethods();

        public abstract ListProperty<String> getFields();

        /** "pkg.Class#method" or, for one overload, "pkg.Class#method(I)V". */
        public void methods(String... names) {
            getMethods().addAll(names);
        }

        /** "pkg.Class#field". */
        public void fields(String... names) {
            getFields().addAll(names);
        }
    }

    public abstract static class Cpp {
        /** Java package to C++ namespace below nativebridge::. Added to the defaults. */
        public abstract MapProperty<String, String> getNamespaces();

        public void namespace(String javaPackage, String cppNamespace) {
            getNamespaces().put(javaPackage, cppNamespace);
        }

        /** How many return types deep one header reaches. */
        public abstract Property<Integer> getIncludeDepth();

        /** Upper limit of classes per header. */
        public abstract Property<Integer> getMaxIncludes();
    }

    /**
     * C++ classes marked with NB_NATIVE_CLASS, for which Java classes are generated. The settings only tell
     * Clang how to read the headers; how they are compiled is up to CMake.
     */
    public abstract static class NativeApi {
        /** Folders whose headers are searched. Default: src/main/cpp. */
        public abstract ConfigurableFileCollection getSourceDirectories();

        /** Folders with headers of other libraries that those headers include. */
        public abstract ConfigurableFileCollection getIncludeDirectories();

        /** Additional arguments for Clang, for example -DNAME=value. */
        public abstract ListProperty<String> getCompilerArguments();

        /** Path of clang++. Default: searched on the PATH and where installers put it. */
        public abstract Property<String> getClang();
    }

    /** Additional raw proxies generated by Jenny. */
    public abstract static class Jenny {
        public abstract Property<Boolean> getEnabled();

        public abstract Property<String> getVersion();

        /** Classes per generated Java file. */
        public abstract Property<Integer> getChunkSize();
    }

    /** Builds the native library with Gradle and packages it. */
    public abstract static class CMake {
        public abstract Property<Boolean> getEnabled();

        /** Folder with CMakeLists.txt. Default: the project folder. */
        public abstract DirectoryProperty getSourceDirectory();

        public abstract Property<String> getBuildType();

        public abstract Property<String> getExecutable();

        /** Extra arguments of the configure step. */
        public abstract ListProperty<String> getArguments();
    }
}
