package dev.nativebridge.generator;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.CRC32;

/** All scanned classes, plus the problems found while collecting them. */
public final class ClassDatabase {
    private final Map<String, ClassInfo> classes = new TreeMap<>();
    private final Map<String, Long> checksums = new TreeMap<>();
    private final Map<String, List<String>> packages = new TreeMap<>();
    private final Set<String> versioned = new HashSet<>();
    private final List<Duplicate> duplicates = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();

    /** The same class name in two places. Only {@link #usedOrigin} is visible, as on a real classpath. */
    public static final class Duplicate {
        public final String className;
        public final String usedOrigin;
        public final String ignoredOrigin;
        /** True if both files have the same bytes, which makes the duplicate harmless. */
        public final boolean identical;

        Duplicate(String className, String usedOrigin, String ignoredOrigin, boolean identical) {
            this.className = className;
            this.usedOrigin = usedOrigin;
            this.ignoredOrigin = ignoredOrigin;
            this.identical = identical;
        }
    }

    void add(ClassInfo info, byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes);
        ClassInfo known = classes.putIfAbsent(info.name, info);
        if (known == null) {
            checksums.put(info.name, crc.getValue());
        } else {
            duplicates.add(new Duplicate(info.name, known.origin, info.origin, checksums.get(info.name) == crc.getValue()));
        }
    }

    /** Annotations in package-info.java. As for classes, the first one on the classpath counts. */
    void addPackage(String name, List<String> annotations) {
        packages.putIfAbsent(name, List.copyOf(annotations));
    }

    /** Of the package with this internal name ("a/b"). */
    List<String> packageAnnotations(String name) {
        return packages.getOrDefault(name, List.of());
    }

    void warn(String message) {
        warnings.add(message);
    }

    public ClassInfo get(String internalName) {
        return internalName == null ? null : classes.get(internalName);
    }

    public Collection<ClassInfo> all() {
        return Collections.unmodifiableCollection(classes.values());
    }

    public int size() {
        return classes.size();
    }

    /** Records that a class exists only under META-INF/versions, where javac does not look without --release. */
    void markVersioned(String name) {
        versioned.add(name);
    }

    boolean isVersioned(String name) {
        return versioned.contains(name);
    }

    public List<Duplicate> duplicates() {
        return Collections.unmodifiableList(duplicates);
    }

    public List<String> warnings() {
        return Collections.unmodifiableList(warnings);
    }

    boolean sameBytes(ClassDatabase other, String name) {
        return checksums.containsKey(name) && checksums.get(name).equals(other.checksums.get(name));
    }
}
