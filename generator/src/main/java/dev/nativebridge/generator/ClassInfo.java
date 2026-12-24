package dev.nativebridge.generator;

import java.util.List;
import org.objectweb.asm.Opcodes;

/** Everything the generator needs to know about one Java class. Names are internal ("a/b/C$D"). */
public final class ClassInfo {
    public final String name;
    public final int access;
    public final String signature;
    public final String superName;
    public final List<String> interfaces;
    /** Internal name of the enclosing class, or null for top level classes. */
    public final String outerName;
    /** Simple name as written in the source ("D" for "C$D"). */
    public final String simpleName;
    public final boolean deprecated;
    /** Internal names of the annotations. */
    public final List<String> annotations;
    public final List<MethodInfo> methods;
    public final List<FieldInfo> fields;
    /** File name of the JAR / directory the class came from, or "jrt:module". */
    public final String origin;
    public final boolean jdk;

    /** Parsed form of {@link #signature}; filled in by the constructor. */
    public final GenericType.ClassSignature generics;

    ClassInfo(String name, int access, String signature, String superName, List<String> interfaces, String outerName,
            String simpleName, boolean deprecated, List<String> annotations, List<MethodInfo> methods, List<FieldInfo> fields, String origin, boolean jdk) {
        this.name = name;
        this.access = access;
        this.signature = signature;
        this.superName = superName;
        this.interfaces = List.copyOf(interfaces);
        this.outerName = outerName;
        this.simpleName = simpleName;
        this.deprecated = deprecated;
        this.annotations = List.copyOf(annotations);
        this.methods = List.copyOf(methods);
        this.fields = List.copyOf(fields);
        this.origin = origin;
        this.jdk = jdk;
        this.generics = GenericType.parseClass(signature, superName, interfaces);
    }

    public String packageName() {
        int slash = name.lastIndexOf('/');
        return slash < 0 ? "" : name.substring(0, slash).replace('/', '.');
    }

    /** Name as written in Java source: "java.util.Map.Entry" keeps the binary '$' form for clarity. */
    public String displayName() {
        return name.replace('/', '.');
    }

    public boolean isInterface() {
        return (access & Opcodes.ACC_INTERFACE) != 0;
    }

    public boolean isAbstract() {
        return (access & Opcodes.ACC_ABSTRACT) != 0;
    }

    @Override
    public String toString() {
        return name;
    }

    public static final class MethodInfo {
        public final String name;
        public final String descriptor;
        public final String signature;
        public final int access;
        public final boolean deprecated;
        public final List<String> exceptions;
        /** Source names of the parameters, or an empty list if the class file does not have them. */
        public final List<String> parameterNames;
        /** Internal names of the annotations. */
        public final List<String> annotations;

        MethodInfo(String name, String descriptor, String signature, int access, boolean deprecated, List<String> exceptions,
                List<String> parameterNames, List<String> annotations) {
            this.name = name;
            this.descriptor = descriptor;
            this.signature = signature;
            this.access = access;
            this.deprecated = deprecated;
            this.exceptions = List.copyOf(exceptions);
            this.parameterNames = List.copyOf(parameterNames);
            this.annotations = List.copyOf(annotations);
        }

        public boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        public boolean isConstructor() {
            return name.equals("<init>");
        }

        /** Compiler generated, e.g. a bridge method or a lambda body. */
        public boolean isSynthetic() {
            return (access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0;
        }

        /** Name plus parameter descriptors: what decides whether a method overrides another. */
        String overrideKey() {
            return name + descriptor.substring(0, descriptor.indexOf(')') + 1);
        }
    }

    public static final class FieldInfo {
        public final String name;
        public final String descriptor;
        public final String signature;
        public final int access;
        public final boolean deprecated;
        /** ConstantValue attribute, or null. */
        public final Object constant;
        /** Internal names of the annotations. */
        public final List<String> annotations;
        /** Annotations of the field's type, such as those of JSpecify. Not part of {@link #annotations}. */
        public final List<String> typeAnnotations;
        /** A static final field that the static initialiser sets to a new object, and to nothing else. */
        public final boolean initialized;

        FieldInfo(String name, String descriptor, String signature, int access, boolean deprecated, Object constant,
                List<String> annotations, List<String> typeAnnotations, boolean initialized) {
            this.name = name;
            this.descriptor = descriptor;
            this.signature = signature;
            this.access = access;
            this.deprecated = deprecated;
            this.constant = constant;
            this.annotations = List.copyOf(annotations);
            this.typeAnnotations = List.copyOf(typeAnnotations);
            this.initialized = initialized;
        }

        public boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        public boolean isFinal() {
            return (access & Opcodes.ACC_FINAL) != 0;
        }

        /** Compiler generated, e.g. the reference of an inner class to the outer one. */
        public boolean isSynthetic() {
            return (access & Opcodes.ACC_SYNTHETIC) != 0;
        }

        public boolean isVolatile() {
            return (access & Opcodes.ACC_VOLATILE) != 0;
        }

        public boolean isTransient() {
            return (access & Opcodes.ACC_TRANSIENT) != 0;
        }

        public boolean isEnumConstant() {
            return (access & Opcodes.ACC_ENUM) != 0;
        }

        public boolean isPrimitive() {
            return descriptor.length() == 1;
        }
    }
}
