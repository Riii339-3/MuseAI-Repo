package dev.nativebridge.generator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The C++ or Rust classes Java can use, as found by {@link NativeApiScanner} or nativebridge-scan. Saved as metadata/natives.json. */
final class NativeApi {
    /** A type at the border, in all the forms the generated code needs. */
    static final class NativeType {
        /** C++ type without const and reference, spelled the same on every platform. */
        final String cpp;
        /** As in Java source. */
        final String java;
        final String descriptor;
        /** Parameter or return type of the JNI function, such as jint. */
        final String jni;
        /** Java name of the native class if this is a reference to a C++ object owned by Java, otherwise null. */
        final String peer;

        NativeType(String cpp, String java, String descriptor, String jni, String peer) {
            this.cpp = cpp;
            this.java = java;
            this.descriptor = descriptor;
            this.jni = jni;
            this.peer = peer;
        }

        Map<String, Object> toJson() {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("cpp", cpp);
            json.put("java", java);
            json.put("descriptor", descriptor);
            json.put("jni", jni);
            if (peer != null) {
                json.put("peer", peer);
            }
            return json;
        }

        static NativeType fromJson(Map<?, ?> json) {
            return new NativeType((String) json.get("cpp"), (String) json.get("java"), (String) json.get("descriptor"),
                    (String) json.get("jni"), (String) json.get("peer"));
        }
    }

    enum Kind { STATIC, METHOD, CONSTRUCTOR }

    static final class NativeMethod {
        Kind kind;
        String cppName;
        String javaName;
        String access;
        List<String> doc = List.of();
        final List<String> parameterNames = new ArrayList<>();
        final List<NativeType> parameters = new ArrayList<>();
        NativeType returnType;

        String parameterDescriptor() {
            StringBuilder out = new StringBuilder("(");
            parameters.forEach(p -> out.append(p.descriptor));
            return out.append(')').toString();
        }
    }

    static final class NativeClass {
        /** "com.example.NativeMath". */
        String javaName;
        /** "demo::NativeMath". */
        String cppName;
        String access;
        /** Path for #include, relative to one of the source folders. */
        String header;
        /** Rust: name of the function that lists the methods. Null for C++. */
        String symbol;
        List<String> doc = List.of();
        final List<NativeMethod> methods = new ArrayList<>();

        boolean hasInstances() {
            return methods.stream().anyMatch(m -> m.kind != Kind.STATIC);
        }

        String simpleName() {
            return javaName.substring(javaName.lastIndexOf('.') + 1);
        }

        String packageName() {
            int dot = javaName.lastIndexOf('.');
            return dot < 0 ? "" : javaName.substring(0, dot);
        }
    }

    final List<NativeClass> classes = new ArrayList<>();

    String toJson() {
        List<Object> lines = new ArrayList<>();
        for (NativeClass c : classes) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("java", c.javaName);
            json.put("cpp", c.cppName);
            json.put("access", c.access);
            json.put("header", c.header);
            if (c.symbol != null) {
                json.put("symbol", c.symbol);
            }
            json.put("doc", c.doc);
            List<Object> methods = new ArrayList<>();
            for (NativeMethod m : c.methods) {
                Map<String, Object> method = new LinkedHashMap<>();
                method.put("kind", m.kind.name());
                method.put("java", m.javaName);
                method.put("cpp", m.cppName);
                method.put("access", m.access);
                method.put("descriptor", m.parameterDescriptor() + m.returnType.descriptor);
                method.put("doc", m.doc);
                method.put("parameterNames", m.parameterNames);
                List<Object> parameters = new ArrayList<>();
                m.parameters.forEach(p -> parameters.add(p.toJson()));
                method.put("parameters", parameters);
                method.put("return", m.returnType.toJson());
                methods.add(method);
            }
            json.put("methods", methods);
            lines.add(json);
        }
        return Json.lines(lines);
    }

    static NativeApi fromJson(Object json) {
        NativeApi out = new NativeApi();
        for (Object element : (List<?>) json) {
            Map<?, ?> from = (Map<?, ?>) element;
            NativeClass c = new NativeClass();
            c.javaName = (String) from.get("java");
            c.cppName = (String) from.get("cpp");
            c.access = (String) from.get("access");
            c.header = (String) from.get("header");
            c.symbol = (String) from.get("symbol");
            c.doc = strings(from.get("doc"));
            for (Object entry : (List<?>) from.get("methods")) {
                Map<?, ?> method = (Map<?, ?>) entry;
                NativeMethod m = new NativeMethod();
                m.kind = Kind.valueOf((String) method.get("kind"));
                m.javaName = (String) method.get("java");
                m.cppName = (String) method.get("cpp");
                m.access = (String) method.get("access");
                m.doc = strings(method.get("doc"));
                m.parameterNames.addAll(strings(method.get("parameterNames")));
                ((List<?>) method.get("parameters")).forEach(p -> m.parameters.add(NativeType.fromJson((Map<?, ?>) p)));
                m.returnType = NativeType.fromJson((Map<?, ?>) method.get("return"));
                c.methods.add(m);
            }
            out.classes.add(c);
        }
        return out;
    }

    private static List<String> strings(Object json) {
        List<String> out = new ArrayList<>();
        ((List<?>) json).forEach(s -> out.add((String) s));
        return out;
    }
}
