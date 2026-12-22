package dev.nativebridge.generator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A Java type including generics, parsed from a descriptor or a Signature attribute. */
public final class GenericType {
    public enum Kind { PRIMITIVE, CLASS, ARRAY, VARIABLE, WILDCARD }

    static final GenericType OBJECT = new GenericType(Kind.CLASS, "java/lang/Object", List.of());

    public final Kind kind;
    /** Primitive descriptor char, internal class name or type variable name. */
    public final String name;
    /** Type arguments of a class; the element of an array; the bound of a wildcard (may be empty). */
    public final List<GenericType> args;

    GenericType(Kind kind, String name, List<GenericType> args) {
        this.kind = kind;
        this.name = name;
        this.args = args;
    }

    /** Replaces type variables. Variables that are not in the map become their erasure, Object. */
    GenericType substitute(Map<String, GenericType> values) {
        if (kind == Kind.VARIABLE) {
            return values.getOrDefault(name, OBJECT);
        }
        if (args.isEmpty()) {
            return this;
        }
        List<GenericType> replaced = new ArrayList<>(args.size());
        for (GenericType arg : args) {
            replaced.add(arg.substitute(values));
        }
        return new GenericType(kind, name, replaced);
    }

    /** Calls the visitor with every class name mentioned in this type. */
    void forEachClass(java.util.function.Consumer<String> visitor) {
        if (kind == Kind.CLASS) {
            visitor.accept(name);
        }
        for (GenericType arg : args) {
            arg.forEachClass(visitor);
        }
    }

    /** Java source notation, used in generated documentation. */
    String display() {
        switch (kind) {
            case PRIMITIVE:
                return primitiveName(name.charAt(0));
            case ARRAY:
                return args.get(0).display() + "[]";
            case VARIABLE:
                return name;
            case WILDCARD:
                return args.isEmpty() ? "?" : "? " + name + " " + args.get(0).display();
            default:
                StringBuilder out = new StringBuilder(name.replace('/', '.').replace('$', '.'));
                if (!args.isEmpty()) {
                    out.append('<');
                    for (int i = 0; i < args.size(); i++) {
                        out.append(i == 0 ? "" : ", ").append(args.get(i).display());
                    }
                    out.append('>');
                }
                return out.toString();
        }
    }

    static String primitiveName(char c) {
        switch (c) {
            case 'Z': return "boolean";
            case 'B': return "byte";
            case 'C': return "char";
            case 'S': return "short";
            case 'I': return "int";
            case 'J': return "long";
            case 'F': return "float";
            case 'D': return "double";
            case 'V': return "void";
            default: throw new IllegalArgumentException("not a primitive: " + c);
        }
    }

    @Override
    public String toString() {
        return display();
    }

    /** Type parameters with their first bound, plus supertypes with type arguments. */
    public static final class ClassSignature {
        public final Map<String, GenericType> typeParameters;
        public final GenericType superType;
        public final List<GenericType> interfaces;

        ClassSignature(Map<String, GenericType> typeParameters, GenericType superType, List<GenericType> interfaces) {
            this.typeParameters = typeParameters;
            this.superType = superType;
            this.interfaces = interfaces;
        }
    }

    public static final class MethodSignature {
        public final Map<String, GenericType> typeParameters;
        public final List<GenericType> parameters;
        public final GenericType returnType;

        MethodSignature(Map<String, GenericType> typeParameters, List<GenericType> parameters, GenericType returnType) {
            this.typeParameters = typeParameters;
            this.parameters = parameters;
            this.returnType = returnType;
        }
    }

    static GenericType parseType(String text) {
        return new Parser(text).type();
    }

    static MethodSignature parseMethod(String text) {
        Parser p = new Parser(text);
        Map<String, GenericType> parameters = p.typeParameters();
        p.expect('(');
        List<GenericType> args = new ArrayList<>();
        while (p.peek() != ')') {
            args.add(p.type());
        }
        p.expect(')');
        return new MethodSignature(parameters, args, p.type());
    }

    static ClassSignature parseClass(String signature, String superName, List<String> interfaces) {
        if (signature != null) {
            try {
                Parser p = new Parser(signature);
                Map<String, GenericType> parameters = p.typeParameters();
                GenericType superType = p.type();
                List<GenericType> implemented = new ArrayList<>();
                while (!p.atEnd()) {
                    implemented.add(p.type());
                }
                // The signature is only documentation to the JVM; trust it only if it agrees with the real supertypes.
                if (superType.name.equals(superName) && implemented.size() == interfaces.size()) {
                    return new ClassSignature(parameters, superType, implemented);
                }
            } catch (RuntimeException malformed) {
                // Obfuscators and some compilers write broken signatures. Fall back to the erased view.
            }
        }
        List<GenericType> implemented = new ArrayList<>();
        for (String name : interfaces) {
            implemented.add(new GenericType(Kind.CLASS, name, List.of()));
        }
        return new ClassSignature(Map.of(), superName == null ? null : new GenericType(Kind.CLASS, superName, List.of()), implemented);
    }

    private static final class Parser {
        private final String text;
        private int at;

        Parser(String text) {
            this.text = text;
        }

        char peek() {
            return text.charAt(at);
        }

        boolean atEnd() {
            return at >= text.length();
        }

        void expect(char c) {
            if (text.charAt(at++) != c) {
                throw new IllegalArgumentException("expected '" + c + "' at " + (at - 1) + " in " + text);
            }
        }

        String until(String stops) {
            int start = at;
            while (stops.indexOf(text.charAt(at)) < 0) {
                at++;
            }
            return text.substring(start, at);
        }

        Map<String, GenericType> typeParameters() {
            if (peek() != '<') {
                return Map.of();
            }
            at++;
            Map<String, GenericType> out = new LinkedHashMap<>();
            while (peek() != '>') {
                String name = until(":");
                GenericType bound = null;
                while (peek() == ':') {
                    at++;
                    if (peek() == ':') { // empty class bound, an interface bound follows
                        continue;
                    }
                    GenericType next = type();
                    bound = bound == null ? next : bound;
                }
                out.put(name, bound == null ? OBJECT : bound);
            }
            at++;
            return out;
        }

        GenericType type() {
            char c = text.charAt(at++);
            switch (c) {
                case '[':
                    return new GenericType(Kind.ARRAY, "[", List.of(type()));
                case 'T': {
                    String name = until(";");
                    at++;
                    return new GenericType(Kind.VARIABLE, name, List.of());
                }
                case 'L':
                    return classType();
                default:
                    primitiveName(c); // validates
                    return new GenericType(Kind.PRIMITIVE, String.valueOf(c), List.of());
            }
        }

        private GenericType classType() {
            StringBuilder name = new StringBuilder();
            List<GenericType> args = List.of();
            while (true) {
                name.append(until("<.;"));
                if (peek() == '<') {
                    at++;
                    args = new ArrayList<>();
                    while (peek() != '>') {
                        args.add(argument());
                    }
                    at++;
                }
                char next = text.charAt(at++);
                if (next == ';') {
                    return new GenericType(Kind.CLASS, name.toString(), args);
                }
                name.append('$'); // Outer<T>.Inner: only the arguments of the innermost class are kept
                args = List.of();
            }
        }

        private GenericType argument() {
            switch (peek()) {
                case '*':
                    at++;
                    return new GenericType(Kind.WILDCARD, "", List.of());
                case '+':
                    at++;
                    return new GenericType(Kind.WILDCARD, "extends", List.of(type()));
                case '-':
                    at++;
                    return new GenericType(Kind.WILDCARD, "super", List.of(type()));
                default:
                    return type();
            }
        }
    }
}
