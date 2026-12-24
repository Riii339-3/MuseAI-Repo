package dev.nativebridge.generator;

import dev.nativebridge.generator.ClassInfo.FieldInfo;
import dev.nativebridge.generator.ClassInfo.MethodInfo;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/** Reads class files from JARs, class directories and a JDK image into a {@link ClassDatabase}. */
public final class ClassScanner {
    private static final int API = Opcodes.ASM9;

    private final ClassDatabase database;
    private final Runtime.Version javaVersion;

    /** @param javaVersion feature version used to pick entries of multi-release JARs */
    public ClassScanner(ClassDatabase database, int javaVersion) {
        this.database = database;
        this.javaVersion = Runtime.Version.parse(Integer.toString(javaVersion));
    }

    /** Scans one classpath element. Earlier elements win, exactly like a JVM classpath. */
    public void scan(Path element) throws IOException {
        if (Files.isDirectory(element)) {
            String origin = element.getFileName().toString();
            try (Stream<Path> files = Files.walk(element)) {
                for (Path file : files.sorted().collect(Collectors.toList())) {
                    if (isClassFile(file.getFileName().toString())) {
                        add(Files.readAllBytes(file), origin, false, element.relativize(file).toString());
                    } else if (file.getFileName().toString().equals("package-info.class")) {
                        addPackage(Files.readAllBytes(file));
                    }
                }
            }
        } else if (Files.isRegularFile(element) && isArchive(element)) {
            scanJar(element);
        }
        // Missing entries are legal on a classpath (e.g. an empty classes directory).
    }

    private void scanJar(Path jar) throws IOException {
        String origin = jar.getFileName().toString();
        try (JarFile file = new JarFile(jar.toFile(), false, ZipFile.OPEN_READ, javaVersion)) {
            Map<String, JarEntry> entries = new TreeMap<>(); // sorted: output must not depend on JAR order
            if (file.isMultiRelease()) {
                file.versionedStream().forEach(e -> entries.put(e.getName(), e));
            } else {
                for (Enumeration<JarEntry> all = file.entries(); all.hasMoreElements();) {
                    JarEntry entry = all.nextElement();
                    entries.put(entry.getName(), entry);
                }
            }
            for (Map.Entry<String, JarEntry> entry : entries.entrySet()) {
                String name = entry.getKey();
                if (name.endsWith("/package-info.class") && !name.startsWith("META-INF/")) {
                    try (InputStream in = file.getInputStream(entry.getValue())) {
                        addPackage(in.readAllBytes());
                    }
                }
                if (isClassFile(name.substring(name.lastIndexOf('/') + 1)) && !name.startsWith("META-INF/")) {
                    if (entry.getValue().getRealName().startsWith("META-INF/versions/") && !hasBaseVersion(file, name)) {
                        database.markVersioned(name.substring(0, name.length() - ".class".length()));
                    }
                    try (InputStream in = file.getInputStream(entry.getValue())) {
                        add(in.readAllBytes(), origin, false, name);
                    }
                }
            }
        }
    }

    /** getEntry would answer with the versioned entry, so ask for the plain one by stream. */
    private static boolean hasBaseVersion(JarFile file, String name) {
        return file.stream().anyMatch(e -> e.getRealName().equals(name));
    }

    /** Scans the exported {@code java.*} API of the given modules from a JDK or JRE installation. */
    public void scanJdk(Path javaHome, List<String> modules) throws IOException {
        URI jrt = URI.create("jrt:/");
        Path current = Path.of(System.getProperty("java.home")).toRealPath();
        if (javaHome == null || javaHome.toRealPath().equals(current)) {
            scanModules(FileSystems.getFileSystem(jrt), modules);
        } else {
            try (FileSystem other = FileSystems.newFileSystem(jrt, Map.of("java.home", javaHome.toString()))) {
                scanModules(other, modules);
            }
        }
    }

    private void scanModules(FileSystem jrt, List<String> modules) throws IOException {
        for (String module : modules) {
            Path root = jrt.getPath("/modules", module, "java");
            if (!Files.isDirectory(root)) {
                database.warn("JDK module without java.* packages: " + module);
                continue;
            }
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(f -> isClassFile(f.getFileName().toString())).sorted().collect(Collectors.toList())) {
                    add(Files.readAllBytes(file), "jrt:" + module, true, file.toString());
                }
            }
        }
    }

    private static boolean isClassFile(String fileName) {
        return fileName.endsWith(".class") && !fileName.equals("module-info.class") && !fileName.equals("package-info.class");
    }

    private static boolean isArchive(Path file) {
        String name = file.getFileName().toString();
        return name.endsWith(".jar") || name.endsWith(".zip");
    }

    /** Annotations of a package are found on a class of their own. */
    private void addPackage(byte[] bytes) {
        try {
            Visitor visitor = new Visitor();
            ClassReader reader = new ClassReader(bytes);
            reader.accept(visitor, ClassReader.SKIP_CODE);
            database.addPackage(reader.getClassName().replaceFirst("/?package-info$", ""), visitor.annotations);
        } catch (RuntimeException e) {
            // Only a hint is missing then.
        }
    }

    private void add(byte[] bytes, String origin, boolean jdk, String location) {
        try {
            ClassInfo info = read(bytes, origin, jdk);
            if (info != null) {
                database.add(info, bytes);
            }
        } catch (RuntimeException e) {
            // Unsupported class file version or corrupt class: skip that class, keep the build going, but say so.
            database.warn("skipped unreadable class " + location + " in " + origin + ": " + e);
        }
    }

    /** Returns null for local, anonymous and synthetic classes, which have no usable name. */
    static ClassInfo read(byte[] bytes, String origin, boolean jdk) {
        Visitor visitor = new Visitor();
        // Code is needed for LocalVariableTable (parameter names); frames are not.
        new ClassReader(bytes).accept(visitor, ClassReader.SKIP_FRAMES);
        return visitor.build(origin, jdk);
    }

    private static final class Visitor extends ClassVisitor {
        private String name;
        private int access;
        private String signature;
        private String superName;
        private List<String> interfaces = List.of();
        private String outerName;
        private String simpleName;
        private boolean unnamed;
        private final List<String> annotations = new ArrayList<>();
        private final List<MethodInfo> methods = new ArrayList<>();
        private final List<java.util.function.Supplier<FieldInfo>> fields = new ArrayList<>();
        /** Static fields, with whether everything stored in them by the static initialiser is a new object. */
        private final Map<String, Boolean> initialized = new java.util.HashMap<>();

        Visitor() {
            super(API);
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            this.name = name;
            this.access = access;
            this.signature = signature;
            this.superName = superName;
            this.interfaces = interfaces == null ? List.of() : List.of(interfaces);
            this.simpleName = name.substring(name.lastIndexOf('/') + 1);
        }

        @Override
        public void visitOuterClass(String owner, String method, String descriptor) {
            unnamed = true; // EnclosingMethod is only present on local and anonymous classes
        }

        @Override
        public void visitInnerClass(String inner, String outer, String innerSimpleName, int innerAccess) {
            if (!inner.equals(name)) {
                return;
            }
            if (outer == null || innerSimpleName == null) {
                unnamed = true;
                return;
            }
            // The class's own flags cannot express protected / private / static for nested classes.
            int visibility = Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC;
            access = (access & ~visibility) | (innerAccess & visibility);
            outerName = outer;
            simpleName = innerSimpleName;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            annotations.add(Type.getType(descriptor).getInternalName());
            return null;
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            List<String> found = new ArrayList<>();
            List<String> onType = new ArrayList<>();
            return new FieldVisitor(API) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
                    found.add(Type.getType(annotation).getInternalName());
                    return null;
                }

                @Override
                public AnnotationVisitor visitTypeAnnotation(int typeRef, org.objectweb.asm.TypePath path, String annotation, boolean visible) {
                    if (path == null) { // not that of an array element or type argument
                        onType.add(Type.getType(annotation).getInternalName());
                    }
                    return null;
                }

                @Override
                public void visitEnd() {
                    boolean constantObject = (access & Opcodes.ACC_STATIC) != 0 && (access & Opcodes.ACC_FINAL) != 0;
                    fields.add(() -> new FieldInfo(name, descriptor, signature, access, (access & Opcodes.ACC_DEPRECATED) != 0, value, found, onType,
                            constantObject && initialized.getOrDefault(name + descriptor, false)));
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            if (name.equals("<clinit>")) {
                return new Initializer(this.name, initialized);
            }
            List<String> thrown = exceptions == null ? List.of() : List.of(exceptions);
            return new MethodDetails(access, descriptor, (names, found) -> methods.add(new MethodInfo(name, descriptor, signature, access,
                    (access & Opcodes.ACC_DEPRECATED) != 0, thrown, names, found)));
        }

        ClassInfo build(String origin, boolean jdk) {
            if (unnamed || (access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_MODULE)) != 0) {
                return null;
            }
            return new ClassInfo(name, access, signature, superName, interfaces, outerName, simpleName,
                    (access & Opcodes.ACC_DEPRECATED) != 0, annotations, methods,
                    fields.stream().map(java.util.function.Supplier::get).collect(Collectors.toList()), origin, jdk);
        }
    }

    /** Finds {@code X = new Y(..)}: a value that comes straight from a constructor is not null. */
    private static final class Initializer extends MethodVisitor {
        private final String owner;
        private final Map<String, Boolean> result;
        private final java.util.Set<Label> targets = new java.util.HashSet<>();
        private boolean created;

        Initializer(String owner, Map<String, Boolean> result) {
            super(API);
            this.owner = owner;
            this.result = result;
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            created = opcode == Opcodes.INVOKESPECIAL && name.equals("<init>");
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            if (opcode == Opcodes.PUTSTATIC && owner.equals(this.owner)) {
                result.merge(name + descriptor, created, Boolean::logicalAnd);
            }
            created = false;
        }

        @Override
        public void visitLabel(Label label) {
            created &= !targets.contains(label); // line numbers are labels too, but nothing jumps there
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            targets.add(label);
            created = false;
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, Label other, Label... labels) {
            switchTo(other, labels);
        }

        @Override
        public void visitLookupSwitchInsn(Label other, int[] keys, Label[] labels) {
            switchTo(other, labels);
        }

        private void switchTo(Label other, Label... labels) {
            targets.add(other);
            targets.addAll(List.of(labels));
            created = false;
        }

        @Override
        public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
            targets.add(handler);
        }

        @Override
        public void visitInsn(int opcode) {
            created = opcode >= Opcodes.IASTORE && opcode <= Opcodes.SASTORE; // the last element of {a, b, c}
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            created = opcode == Opcodes.NEWARRAY;
        }

        @Override
        public void visitVarInsn(int opcode, int index) {
            created = false;
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            created = opcode == Opcodes.ANEWARRAY || opcode == Opcodes.CHECKCAST && created;
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, org.objectweb.asm.Handle bootstrap, Object... arguments) {
            created = bootstrap.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                    || bootstrap.getOwner().equals("java/lang/invoke/StringConcatFactory");
        }

        @Override
        public void visitLdcInsn(Object value) {
            created = value instanceof String || value instanceof Type;
        }

        @Override
        public void visitIincInsn(int index, int increment) {
            created = false;
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
            created = true;
        }
    }

    /** Collects annotations and parameter names, the latter from MethodParameters or the debug information of javac -g. */
    private static final class MethodDetails extends MethodVisitor {
        private final int[] slots;
        private final String[] fromDebugInfo;
        private final List<String> fromAttribute = new ArrayList<>();
        private final List<String> annotations = new ArrayList<>();
        private final java.util.function.BiConsumer<List<String>, List<String>> result;

        MethodDetails(int access, String descriptor, java.util.function.BiConsumer<List<String>, List<String>> result) {
            super(API);
            this.result = result;
            Type[] types = Type.getArgumentTypes(descriptor);
            slots = new int[types.length];
            fromDebugInfo = new String[types.length];
            int slot = (access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
            for (int i = 0; i < types.length; i++) {
                slots[i] = slot;
                slot += types[i].getSize();
            }
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            annotations.add(Type.getType(descriptor).getInternalName());
            return null;
        }

        @Override
        public void visitParameter(String name, int access) {
            fromAttribute.add(name);
        }

        @Override
        public void visitLocalVariable(String name, String descriptor, String signature, Label start, Label end, int index) {
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] == index) { // javac never reuses the slot of a parameter
                    fromDebugInfo[i] = name;
                }
            }
        }

        @Override
        public void visitEnd() {
            List<String> names = List.of();
            if (fromAttribute.size() == slots.length && !fromAttribute.contains(null)) {
                names = fromAttribute;
            } else if (slots.length > 0 && Stream.of(fromDebugInfo).noneMatch(java.util.Objects::isNull)) {
                names = List.of(fromDebugInfo);
            }
            result.accept(Collections.unmodifiableList(names), annotations);
        }
    }
}
