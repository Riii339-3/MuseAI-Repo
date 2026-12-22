package dev.nativebridge.generator;

import dev.nativebridge.generator.NativeApi.NativeType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Finds the Java type for a C++ type as printed by Clang in canonical form. */
final class JavaTypes {
    static final NativeType VOID = new NativeType("void", "void", "V", "void", null);

    private static final class Binding {
        final String java;
        final String internalName;
        final int typeParameters;

        Binding(String java, String internalName, int typeParameters) {
            this.java = java;
            this.internalName = internalName;
            this.typeParameters = typeParameters;
        }
    }

    /** Generated C++ class to Java class. */
    private final Map<String, Binding> bindings = new HashMap<>();
    /** Native classes with instances: C++ name to Java name. */
    private final Map<String, String> peers = new HashMap<>();
    private final boolean longIs64Bit;

    /** @param classes content of metadata/classes.json, the database written by the scan */
    JavaTypes(Object classes, boolean longIs64Bit) {
        this.longIs64Bit = longIs64Bit;
        bindings.put("nativebridge::JavaObject", new Binding("Object", "java/lang/Object", 0));
        bindings.put("nativebridge::JavaString", new Binding("String", "java/lang/String", 0));
        bindings.put("nativebridge::JavaClass", new Binding("Class<?>", "java/lang/Class", 0));
        for (Object element : (List<?>) classes) {
            Map<?, ?> c = (Map<?, ?>) element;
            bindings.put((String) c.get("cpp"), new Binding((String) c.get("java"), (String) c.get("name"),
                    ((Long) c.get("typeParameters")).intValue()));
        }
    }

    void addPeer(String cppName, String javaName) {
        peers.put(cppName, javaName);
    }

    /** @throws IllegalArgumentException with an explanation if Java cannot pass such a value */
    NativeType parameter(String canonical) {
        String type = canonical;
        boolean constant = false;
        boolean reference = type.endsWith("&");
        while (type.endsWith("&")) {
            type = type.substring(0, type.length() - 1).trim();
        }
        if (type.startsWith("const ")) {
            constant = true;
            type = type.substring("const ".length());
        }
        type = plain(type);
        if (peers.containsKey(type)) {
            if (!reference || canonical.endsWith("&&")) {
                throw new IllegalArgumentException("take the native class " + type + " by reference, its object belongs to Java");
            }
            String java = peers.get(type);
            return new NativeType("::" + type, java, "L" + java.replace('.', '/') + ";", "jobject", java);
        }
        if (reference && !constant && !canonical.endsWith("&&")) {
            throw new IllegalArgumentException("Java cannot receive changes through '" + canonical + "', use const& or a value");
        }
        return value(type);
    }

    NativeType result(String canonical) {
        if (canonical.equals("void")) {
            return VOID;
        }
        String type = canonical;
        while (type.endsWith("&")) {
            type = type.substring(0, type.length() - 1).trim();
        }
        type = plain(type.startsWith("const ") ? type.substring("const ".length()) : type);
        if (peers.containsKey(type)) {
            throw new IllegalArgumentException("returning the native class " + type + " is not supported, create it from Java with new");
        }
        return value(type);
    }

    /** Without what differs between compilers: library versions in the namespace and "class" before names. */
    private static String plain(String type) {
        return type.replaceAll("\\b(class|struct|enum) ", "").replaceAll("\\bstd::(__\\w+)::", "std::").trim();
    }

    private NativeType value(String type) {
        switch (type) {
            case "bool":
                return primitive("bool", "boolean", "Z");
            case "signed char":
                return primitive("int8_t", "byte", "B");
            case "char16_t":
                return primitive("char16_t", "char", "C");
            case "short":
                return primitive("int16_t", "short", "S");
            case "int":
                return primitive("int32_t", "int", "I");
            case "long":
                return longIs64Bit ? primitive("int64_t", "long", "J") : primitive("int32_t", "int", "I");
            case "long long":
                return primitive("int64_t", "long", "J");
            case "float":
                return primitive("float", "float", "F");
            case "double":
                return primitive("double", "double", "D");
            default:
                break;
        }
        // Clang prints std::string for libc++, which names it as the preferred form, and the template for others.
        int open = type.indexOf('<');
        String name = open < 0 ? type : type.substring(0, open);
        List<String> arguments = open < 0 ? List.of() : split(type.substring(open + 1, type.lastIndexOf('>')));
        if (type.equals("std::string") || name.equals("std::basic_string") && arguments.get(0).equals("char")) {
            return new NativeType("std::string", "String", "Ljava/lang/String;", "jstring", null);
        }
        if (type.equals("std::string_view") || name.equals("std::basic_string_view") && arguments.get(0).equals("char")) {
            return new NativeType("std::string_view", "String", "Ljava/lang/String;", "jstring", null);
        }
        if (name.equals("std::vector")) {
            NativeType element = value(arguments.get(0));
            if (element.cpp.equals("std::string_view")) {
                throw new IllegalArgumentException("std::vector<std::string_view> would refer to strings that are gone, use std::string");
            }
            return array("std::vector<" + element.cpp + ">", element);
        }
        if (name.equals("nativebridge::JavaArray")) {
            NativeType element = value(arguments.get(0));
            return array("::nativebridge::JavaArray<" + element.cpp + ">", element);
        }
        Binding binding = bindings.get(name);
        if (binding != null) {
            return object(name, binding, arguments);
        }
        throw new IllegalArgumentException("'" + type + "' has no counterpart in Java" + hint(type));
    }

    private static NativeType primitive(String cpp, String java, String descriptor) {
        return new NativeType(cpp, java, descriptor, "j" + java, null);
    }

    private static NativeType array(String cpp, NativeType element) {
        String jni = element.descriptor.length() == 1 ? element.jni + "Array" : "jobjectArray";
        return new NativeType(cpp, element.java + "[]", "[" + element.descriptor, jni, null);
    }

    private NativeType object(String name, Binding binding, List<String> arguments) {
        List<NativeType> values = arguments.stream().map(this::value).collect(Collectors.toList());
        String cpp = "::" + name + (binding.typeParameters == 0 && arguments.isEmpty() ? ""
                : values.stream().map(v -> v.cpp).collect(Collectors.joining(", ", "<", ">")));
        String java = binding.java;
        if (binding.typeParameters > 0) {
            // JavaObject also stands for "unknown". Arguments left out at the end are JavaObject.
            List<String> out = new ArrayList<>();
            for (int i = 0; i < binding.typeParameters; i++) {
                boolean known = i < values.size() && !values.get(i).java.equals("Object");
                out.add(known ? values.get(i).java : "?");
            }
            java += "<" + String.join(", ", out) + ">";
        }
        String jni = binding.internalName.equals("java/lang/String") ? "jstring"
                : binding.internalName.equals("java/lang/Class") ? "jclass" : "jobject";
        return new NativeType(cpp, java, "L" + binding.internalName + ";", jni, null);
    }

    private static String hint(String type) {
        if (type.startsWith("unsigned")) {
            return type.equals("unsigned char") ? ": use bool or std::int8_t" : type.equals("unsigned short") ? ": use char16_t or std::int16_t"
                    : ": it has no unsigned numbers, use std::int32_t or std::int64_t";
        }
        if (type.equals("char")) {
            return ": use std::int8_t for bytes, char16_t for characters or std::string for text";
        }
        if (type.equals("const char *") || type.equals("char *")) {
            return ": use std::string";
        }
        if (type.endsWith("*")) {
            return type.startsWith("_j") ? ": use a type from the generated API, JavaObject, JavaString or JavaArray" : ": pointers cannot be passed";
        }
        if (type.startsWith("nativebridge::")) {
            return ": it was excluded or is not on the compile classpath, use JavaObject";
        }
        return ": supported are bool, fixed width integers, char16_t, float, double, std::string, std::vector, JavaObject, "
                + "JavaString, JavaClass, JavaArray, generated Java classes and references to native classes with a constructor";
    }

    /** Splits template arguments at the outermost commas. */
    static List<String> split(String arguments) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < arguments.length(); i++) {
            char c = arguments.charAt(i);
            if (c == '<' || c == '(' || c == '[') {
                depth++;
            } else if (c == '>' || c == ')' || c == ']') {
                depth--;
            } else if (c == ',' && depth == 0) {
                out.add(arguments.substring(start, i).trim());
                start = i + 1;
            }
        }
        String last = arguments.substring(start).trim();
        if (!last.isEmpty()) {
            out.add(last);
        }
        return out;
    }
}
