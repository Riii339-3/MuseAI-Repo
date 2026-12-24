package dev.nativebridge.generator;

import dev.nativebridge.generator.ClassInfo.FieldInfo;
import dev.nativebridge.generator.ClassInfo.MethodInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.objectweb.asm.Opcodes;
import java.util.regex.Pattern;

/**
 * The API that ends up in C++: which classes, with which members and which supertypes.
 *
 * <p>C++ classes inherit only from the nearest generated superclass. Members that Java inherits
 * from anywhere else (hidden superclasses, interfaces) are copied into the class.
 */
public final class ApiModel {
    /** Types with a hand written C++ counterpart in the runtime. */
    static final Map<String, String> BUILT_IN = Map.of(
            "java/lang/Object", "::nativebridge::JavaObject",
            "java/lang/String", "::nativebridge::JavaString",
            "java/lang/Class", "::nativebridge::JavaClass");

    public static final class ApiMethod {
        public final MethodInfo info;
        public final ClassInfo declaredIn;
        public final List<GenericType> parameters;
        public final GenericType returnType;

        ApiMethod(MethodInfo info, ClassInfo declaredIn, List<GenericType> parameters, GenericType returnType) {
            this.info = info;
            this.declaredIn = declaredIn;
            this.parameters = parameters;
            this.returnType = returnType;
        }
    }

    public static final class ApiField {
        public final FieldInfo info;
        public final ClassInfo declaredIn;
        public final GenericType type;

        ApiField(FieldInfo info, ClassInfo declaredIn, GenericType type) {
            this.info = info;
            this.declaredIn = declaredIn;
            this.type = type;
        }
    }

    public static final class ApiClass {
        public final ClassInfo info;
        /** Nearest generated superclass, or null for java.lang.Object. */
        public GenericType superType;
        /** Generated interfaces, nearest first. */
        public final List<GenericType> interfaces = new ArrayList<>();
        public final List<ApiMethod> methods = new ArrayList<>();
        public final List<ApiField> fields = new ArrayList<>();
        /**
         * Fields of superclasses that are not generated themselves, behind a field of the same name. Java reaches
         * them with a cast. Only for Rust.
         */
        public final List<ApiField> hiddenFields = new ArrayList<>();
        public final List<ClassInfo> nested = new ArrayList<>();
        /** Not on the runtime classpath. */
        public boolean compileOnly;

        ApiClass(ClassInfo info) {
            this.info = info;
        }
    }

    private final ClassDatabase database;
    private final Exclusions exclusions;
    private final Map<String, ApiClass> classes = new TreeMap<>();
    private final Set<String> reachable;

    ApiModel(ClassDatabase database, GeneratorConfig config) {
        this.database = database;
        this.exclusions = new Exclusions(config);

        Set<String> allowed = new LinkedHashSet<>();
        for (ClassInfo c : database.all()) {
            if (!BUILT_IN.containsKey(c.name) && exclusions.allowsClass(c, database) && exclusions.allowsJar(c.origin)) {
                allowed.add(c.name);
            }
        }
        reachable = config.mode == GeneratorConfig.Mode.ALL ? allowed : reach(allowed, config.roots);
        // The JDK part acts like a set of built-in types: always present, never a reason to continue the search.
        Set<String> selected = new LinkedHashSet<>();
        for (String name : allowed) {
            if (config.mode != GeneratorConfig.Mode.REACHABLE || reachable.contains(name) || database.get(name).jdk) {
                selected.add(name);
            }
        }
        for (String name : selected) {
            classes.put(name, new ApiClass(database.get(name)));
        }
        classes.values().forEach(this::link);
    }

    /** Marks classes that were compiled against but are not on the runtime classpath. */
    void markCompileOnly(ClassDatabase runtime, Mappings mappings) {
        for (ApiClass c : classes.values()) {
            // A mapped class legitimately has another name at run time; the bootstrap checks it there.
            boolean mapped = !mappings.classOrSame(c.info.name).equals(c.info.name);
            c.compileOnly = !c.info.jdk && !mapped && runtime.get(c.info.name) == null;
        }
    }

    public ApiClass get(String name) {
        return classes.get(name);
    }

    public Collection<ApiClass> classes() {
        return classes.values();
    }

    /** True if the class was found by the reachability search, or if no search was requested. */
    public boolean isReachable(String name) {
        return reachable.contains(name);
    }

    // ------------------------------------------------------------------ reachability

    private Set<String> reach(Set<String> allowed, List<String> roots) {
        List<Pattern> patterns = Exclusions.globs(roots);
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        for (String name : allowed) {
            if (Exclusions.matchesClass(patterns, name)) {
                seen.add(name);
                queue.add(name);
            }
        }
        if (seen.isEmpty()) {
            throw new IllegalArgumentException("reachability is enabled, but no class matches the roots " + roots);
        }
        while (!queue.isEmpty()) {
            ClassInfo c = database.get(queue.remove());
            referencedTypes(c).forEach(type -> type.forEachClass(name -> {
                ClassInfo target = database.get(name);
                if (target != null && !target.jdk && allowed.contains(name) && seen.add(name)) {
                    queue.add(name);
                }
            }));
        }
        return seen;
    }

    private List<GenericType> referencedTypes(ClassInfo c) {
        List<GenericType> out = new ArrayList<>(c.generics.interfaces);
        if (c.generics.superType != null) {
            out.add(c.generics.superType);
        }
        out.addAll(c.generics.typeParameters.values());
        for (MethodInfo m : c.methods) {
            if (exclusions.allowsMethod(c, m)) {
                out.addAll(GenericType.parseMethod(m.descriptor).parameters);
                GenericType.MethodSignature generic = signature(m);
                out.addAll(generic.parameters);
                out.add(generic.returnType);
            }
        }
        for (FieldInfo f : c.fields) {
            if (exclusions.allowsField(c, f)) {
                out.add(type(f));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ members

    private void link(ApiClass api) {
        ClassInfo c = api.info;
        Map<String, GenericType> scope = new HashMap<>();
        c.generics.typeParameters.keySet().forEach(n -> scope.put(n, new GenericType(GenericType.Kind.VARIABLE, n, List.of())));

        Set<String> present = new HashSet<>();
        Set<String> presentFields = new HashSet<>();
        addMembers(api, c, scope, present, presentFields, true);

        // Superclasses up to the first generated one.
        List<GenericType> pendingInterfaces = new ArrayList<>(c.generics.interfaces);
        GenericType superType = c.generics.superType;
        ClassInfo superInfo = superType == null ? null : database.get(superType.name);
        while (superInfo != null && !classes.containsKey(superInfo.name) && !BUILT_IN.containsKey(superInfo.name)) {
            Map<String, GenericType> values = bind(superInfo, superType);
            addMembers(api, superInfo, values, present, presentFields, false);
            superInfo.generics.interfaces.forEach(i -> pendingInterfaces.add(i.substitute(values)));
            superType = superInfo.generics.superType == null ? null : superInfo.generics.superType.substitute(values);
            superInfo = superType == null ? null : database.get(superType.name);
        }
        api.superType = superInfo == null || BUILT_IN.containsKey(superInfo.name) ? null : superType;

        // Methods the generated superclass chain already offers in C++.
        Set<String> inherited = new HashSet<>();
        for (ClassInfo s = superInfo; s != null; s = database.get(s.superName)) {
            s.methods.stream().filter(m -> !m.isStatic()).forEach(m -> inherited.add(m.overrideKey()));
        }
        Set<String> inheritedInterfaces = new HashSet<>();
        for (ClassInfo s = superInfo; s != null; s = database.get(s.superName)) {
            collectInterfaces(s, inheritedInterfaces);
        }

        Map<String, GenericType> visible = new LinkedHashMap<>();
        Deque<GenericType> queue = new ArrayDeque<>(pendingInterfaces);
        Set<String> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            GenericType type = queue.remove();
            ClassInfo info = database.get(type.name);
            if (info == null || !visited.add(info.name)) {
                continue;
            }
            Map<String, GenericType> values = bind(info, type);
            if (classes.containsKey(info.name)) {
                visible.putIfAbsent(info.name, type);
            }
            if (!inheritedInterfaces.contains(info.name)) {
                for (MethodInfo m : info.methods) {
                    if (!m.isStatic() && !inherited.contains(m.overrideKey()) && exclusions.allowsMethod(info, m)
                            && present.add(m.overrideKey())) {
                        api.methods.add(resolve(m, info, values));
                    }
                }
            }
            info.generics.interfaces.forEach(i -> queue.add(i.substitute(values)));
        }
        // Interfaces reachable through another listed interface are redundant, except behind hidden ones.
        for (Map.Entry<String, GenericType> e : visible.entrySet()) {
            boolean viaOther = visible.keySet().stream().anyMatch(o -> !o.equals(e.getKey()) && isSubInterface(o, e.getKey()));
            if (!viaOther) {
                api.interfaces.add(e.getValue());
            }
        }

        ApiClass outer = c.outerName == null ? null : classes.get(c.outerName);
        if (outer != null) {
            outer.nested.add(c);
        }
    }

    /**
     * javac repeats public methods of a non-public superclass as bridges. Unlike a bridge for a changed
     * parameter or return type, such a bridge has no real method next to it.
     */
    private static boolean isVisibilityBridge(MethodInfo m, ClassInfo from) {
        return (m.access & Opcodes.ACC_BRIDGE) != 0 && from.methods.stream().noneMatch(real -> !real.isSynthetic()
                && real.name.equals(m.name) && parameterCount(real) == parameterCount(m));
    }

    private static int parameterCount(MethodInfo m) {
        return GenericType.parseMethod(m.descriptor).parameters.size();
    }

    private void addMembers(ApiClass api, ClassInfo from, Map<String, GenericType> scope, Set<String> present,
            Set<String> presentFields, boolean own) {
        for (MethodInfo m : from.methods) {
            if (isVisibilityBridge(m, from)) {
                continue; // the real method follows with the superclass
            }
            // Other bridges are not generated, but they show that an interface method is already implemented.
            boolean isNew = present.add(m.overrideKey());
            if (exclusions.allowsMethod(from, m) && (own || isNew) && (own || !m.isConstructor())) {
                if (m.isConstructor() && (from.isAbstract() || from.isInterface())) {
                    continue;
                }
                api.methods.add(resolve(m, from, scope));
            }
        }
        for (FieldInfo f : from.fields) {
            if (exclusions.allowsField(from, f)) {
                (presentFields.add(f.name) ? api.fields : api.hiddenFields).add(new ApiField(f, from, type(f).substitute(scope)));
            }
        }
    }

    private ApiMethod resolve(MethodInfo m, ClassInfo declaredIn, Map<String, GenericType> scope) {
        GenericType.MethodSignature signature = signature(m);
        Map<String, GenericType> values = scope;
        if (!signature.typeParameters.isEmpty()) {
            // Method type parameters have no C++ counterpart; use their bounds.
            values = new HashMap<>(scope);
            for (String name : signature.typeParameters.keySet()) {
                values.put(name, GenericType.OBJECT);
            }
            Map<String, GenericType> bounds = new HashMap<>(values);
            for (Map.Entry<String, GenericType> p : signature.typeParameters.entrySet()) {
                values.put(p.getKey(), p.getValue().substitute(bounds));
            }
        }
        List<GenericType> parameters = new ArrayList<>();
        for (GenericType p : signature.parameters) {
            parameters.add(p.substitute(values));
        }
        return new ApiMethod(m, declaredIn, parameters, signature.returnType.substitute(values));
    }

    /** Generic signature if it is consistent with the descriptor, otherwise the descriptor itself. */
    private static GenericType.MethodSignature signature(MethodInfo m) {
        GenericType.MethodSignature erased = GenericType.parseMethod(m.descriptor);
        if (m.signature != null) {
            try {
                GenericType.MethodSignature generic = GenericType.parseMethod(m.signature);
                // javac omits synthetic parameters (enum and inner class constructors) from the signature.
                if (generic.parameters.size() == erased.parameters.size()) {
                    return generic;
                }
            } catch (RuntimeException malformed) {
                // fall through
            }
        }
        return erased;
    }

    private static GenericType type(FieldInfo f) {
        if (f.signature != null) {
            try {
                return GenericType.parseType(f.signature);
            } catch (RuntimeException malformed) {
                // fall through
            }
        }
        return GenericType.parseType(f.descriptor);
    }

    /** Values of the type parameters of {@code info} when it is used as {@code type}. */
    private static Map<String, GenericType> bind(ClassInfo info, GenericType type) {
        Map<String, GenericType> parameters = info.generics.typeParameters;
        Map<String, GenericType> out = new HashMap<>();
        boolean raw = type.args.size() != parameters.size();
        int i = 0;
        for (Map.Entry<String, GenericType> p : parameters.entrySet()) {
            out.put(p.getKey(), raw ? p.getValue().substitute(Map.of()) : type.args.get(i++));
        }
        return out;
    }

    private void collectInterfaces(ClassInfo c, Set<String> out) {
        for (String name : c.interfaces) {
            ClassInfo i = database.get(name);
            if (i != null && out.add(name)) {
                collectInterfaces(i, out);
            }
        }
    }

    private boolean isSubInterface(String sub, String base) {
        Set<String> all = new HashSet<>();
        // Only through generated interfaces: otherwise the C++ side could not follow the chain.
        Deque<String> queue = new ArrayDeque<>(List.of(sub));
        while (!queue.isEmpty()) {
            for (String name : database.get(queue.remove()).interfaces) {
                if (classes.containsKey(name) && all.add(name)) {
                    queue.add(name);
                }
            }
        }
        return all.contains(base);
    }

    /** Runtime name of a member, following the overridden declaration if the class itself is not listed. */
    String runtimeMethodName(Mappings mappings, ClassInfo declaredIn, MethodInfo m) {
        if (m.isConstructor()) {
            return m.name;
        }
        Deque<String> queue = new ArrayDeque<>(List.of(declaredIn.name));
        Set<String> seen = new HashSet<>(queue);
        while (!queue.isEmpty()) {
            String owner = queue.remove();
            String mapped = mappings.method(owner, m.name, m.descriptor);
            if (mapped != null) {
                return mapped;
            }
            ClassInfo c = database.get(owner);
            if (c != null && !m.isStatic()) {
                if (c.superName != null && seen.add(c.superName)) {
                    queue.add(c.superName);
                }
                c.interfaces.stream().filter(seen::add).forEach(queue::add);
            }
        }
        return m.name;
    }
}
