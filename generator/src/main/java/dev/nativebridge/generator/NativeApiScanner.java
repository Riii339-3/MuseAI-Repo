package dev.nativebridge.generator;

import dev.nativebridge.generator.NativeApi.Kind;
import dev.nativebridge.generator.NativeApi.NativeClass;
import dev.nativebridge.generator.NativeApi.NativeMethod;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.lang.model.SourceVersion;

/**
 * Finds the C++ classes marked with NB_NATIVE_CLASS in Clang's AST.
 *
 * <p>Two passes. The first one reads the whole AST and collects marked classes and functions. The AST
 * repeats parameter types as they were written, where names depend on the scope; so the second pass
 * lets Clang resolve exactly these types inside the scope of the class. The macros prepare a nested
 * class for that, see NATIVEBRIDGE_ANALYSIS in Native.hpp.
 */
final class NativeApiScanner {
    private static final String SCOPE = "nativebridge_scope_";
    private static final String SIGNATURE = "nativebridge_signature_";
    private static final Pattern PLAIN_LONG = Pattern.compile("(?<!long )(?<!unsigned )\\blong\\b(?! (long|double))");
    /** Methods of java.lang.Object that a class cannot redeclare, and the one the generated class has itself. */
    private static final Set<String> TAKEN = Set.of("getClass()", "notify()", "notifyAll()", "wait()", "wait(J)", "wait(JI)", "close()");

    /** One use of a macro. */
    private static final class Marker {
        final String kind;
        final String value;
        final String location;

        Marker(String kind, String value, String location) {
            this.kind = kind;
            this.value = value;
            this.location = location;
        }
    }

    /** A function between the two passes. */
    private static final class Found {
        final NativeClass owner;
        final NativeMethod method;
        final String location;
        final List<String> writtenTypes;

        Found(NativeClass owner, NativeMethod method, String location, List<String> writtenTypes) {
            this.owner = owner;
            this.method = method;
            this.location = location;
            this.writtenTypes = writtenTypes;
        }
    }

    private final Clang clang;
    private final Path work;
    /** #include path to file. */
    private final Map<String, Path> headers;
    private final NativeApi api = new NativeApi();
    private final Map<String, Found> functions = new java.util.LinkedHashMap<>();
    private final Map<NativeClass, String> locations = new HashMap<>();
    private final List<String> problems = new ArrayList<>();

    NativeApiScanner(Clang clang, Path work, Map<String, Path> headers) {
        this.clang = clang;
        this.work = work;
        this.headers = headers;
    }

    /** @param classes content of metadata/classes.json */
    NativeApi scan(Object classes) throws IOException {
        StringBuilder source = new StringBuilder("#define NATIVEBRIDGE_ANALYSIS\n#include <nativebridge/runtime/Native.hpp>\n");
        for (Path header : headers.values()) {
            source.append("#include \"").append(header.toAbsolutePath().toString().replace('\\', '/')).append("\"\n");
        }
        Path file = work.resolve("nativebridge_analysis.cpp");
        Files.writeString(file, source);
        clang.ast(file, null, work, json -> {
            json.nextDocument();
            declaration(json, List.of(), List.of(), false);
        });
        failIfProblems();
        if (!functions.isEmpty()) {
            Files.writeString(file, source + signatures());
            resolveTypes(file, classes);
        }
        checkClasses();
        failIfProblems();
        return api;
    }

    private void failIfProblems() {
        if (!problems.isEmpty()) {
            throw new NativeApiException(problems);
        }
    }

    // ------------------------------------------------------------------ first pass

    /**
     * Reads one declaration. Returns its marker if it is one, so that the caller can apply it to the
     * declaration that follows.
     *
     * @param markers macros directly before this declaration
     * @param inClass whether the surrounding scope is an ordinary class
     */
    private Marker declaration(JsonReader json, List<String> namespaces, List<Marker> markers, boolean inClass) throws IOException {
        Map<String, Object> node = new HashMap<>();
        Marker marker = null;
        json.beginObject();
        for (String key = json.nextName(); key != null; key = json.nextName()) {
            if (!key.equals("inner")) {
                // Clang writes "inner" last. Of the rest only these are needed.
                if (key.equals("kind") || key.equals("name") || key.equals("completeDefinition") || key.equals("tagUsed")) {
                    node.put(key, json.value());
                } else {
                    json.skipValue();
                }
                continue;
            }
            String kind = String.valueOf(node.get("kind"));
            if (kind.equals("StaticAssertDecl")) {
                node.put(key, json.value());
                marker = marker(node);
            } else if (kind.equals("CXXRecordDecl") && !markers.isEmpty()) {
                node.put(key, json.value());
            } else if (kind.equals("TranslationUnitDecl") || kind.equals("LinkageSpecDecl")) {
                declarations(json, namespaces, inClass);
            } else if (kind.equals("NamespaceDecl")) {
                List<String> nested = new ArrayList<>(namespaces);
                nested.add((String) node.get("name")); // null if it is anonymous
                declarations(json, nested, inClass);
            } else if (kind.equals("CXXRecordDecl")) {
                declarations(json, namespaces, true); // only to find misplaced macros
            } else {
                json.skipValue();
            }
        }
        if (marker == null && !markers.isEmpty()) {
            Marker first = markers.get(0);
            if (inClass || markers.stream().noneMatch(m -> m.kind.equals("class"))) {
                problem(first.location, "this macro only works inside a class marked with NB_NATIVE_CLASS, and that one only at namespace scope");
            } else if (!"CXXRecordDecl".equals(node.get("kind")) || !Boolean.TRUE.equals(node.get("completeDefinition"))) {
                problem(first.location, "NB_NATIVE_CLASS must stand directly before the definition of a class (not a template)");
            } else {
                nativeClass(node, namespaces, markers);
            }
        }
        return marker;
    }

    private void declarations(JsonReader json, List<String> namespaces, boolean inClass) throws IOException {
        List<Marker> pending = new ArrayList<>();
        json.beginArray();
        while (json.nextElement()) {
            Marker marker = declaration(json, namespaces, pending, inClass);
            if (marker != null) {
                pending.add(marker);
            } else if (!pending.isEmpty()) {
                pending = new ArrayList<>();
            }
        }
        if (!pending.isEmpty()) {
            problem(pending.get(0).location, "nothing follows this macro");
        }
    }

    /** The marker behind a static_assert, or null if it is an ordinary one. */
    private static Marker marker(Map<?, ?> node) {
        for (Object child : children(node)) {
            if ("StringLiteral".equals(((Map<?, ?>) child).get("kind"))) {
                String[] parts = unquote((String) ((Map<?, ?>) child).get("value")).split("\n", 5);
                if (parts.length == 5 && parts[0].equals("nativebridge")) {
                    return new Marker(parts[1], parts[2], parts[4] + ":" + parts[3]);
                }
            }
        }
        return null;
    }

    /** Clang prints string literals as C++ source. */
    static String unquote(String literal) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] in = literal.substring(literal.indexOf('"') + 1, literal.lastIndexOf('"')).getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < in.length; i++) {
            if (in[i] != '\\') {
                out.write(in[i]);
                continue;
            }
            int c = in[++i];
            if (c >= '0' && c <= '7') { // up to three octal digits: bytes that are not ASCII
                int code = 0;
                for (int digits = 0; digits < 3 && i < in.length && in[i] >= '0' && in[i] <= '7'; digits++, i++) {
                    code = code * 8 + in[i] - '0';
                }
                i--;
                out.write(code);
            } else if (c == 'x') {
                int code = 0;
                for (i++; i < in.length && Character.digit(in[i], 16) >= 0; i++) {
                    code = code * 16 + Character.digit(in[i], 16);
                }
                i--;
                out.write(code);
            } else {
                out.write(c == 'n' ? '\n' : c == 't' ? '\t' : c == 'r' ? '\r' : c);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static List<Map<?, ?>> children(Map<?, ?> node) {
        List<Map<?, ?>> out = new ArrayList<>();
        Object inner = node.get("inner");
        if (inner != null) {
            for (Object child : (List<?>) inner) {
                if (child instanceof Map) {
                    out.add((Map<?, ?>) child);
                }
            }
        }
        return out;
    }

    private void problem(String location, String message) {
        problems.add(location + ": " + message);
    }

    private static String value(List<Marker> markers, String kind, String fallback) {
        return markers.stream().filter(m -> m.kind.equals(kind)).map(m -> m.value).findFirst().orElse(fallback);
    }

    private void nativeClass(Map<?, ?> node, List<String> namespaces, List<Marker> markers) {
        NativeClass c = new NativeClass();
        String location = markers.get(0).location;
        c.javaName = value(markers, "class", null);
        c.access = value(markers, "access", "public");
        c.doc = documentation(node);
        if (namespaces.stream().anyMatch(java.util.Objects::isNull)) {
            problem(location, "a native class cannot be in an anonymous namespace");
            return;
        }
        List<String> path = new ArrayList<>(namespaces);
        path.add((String) node.get("name"));
        c.cppName = String.join("::", path);
        if (!SourceVersion.isName(c.javaName)) {
            problem(location, "'" + c.javaName + "' is not a Java class name like com.example.NativeMath");
        }
        if (!c.access.equals("public") && !c.access.equals("package")) {
            problem(location, "a class can be \"public\" or \"package\" in Java, not \"" + c.access + "\"");
        }
        c.header = headerOf(location);
        if (c.header == null) {
            problem(location, "native classes must be defined in a header below one of the configured source folders");
        }
        api.classes.add(c);
        locations.put(c, location);

        String access = "class".equals(node.get("tagUsed")) ? "private" : "public";
        List<Marker> pending = new ArrayList<>();
        String scope = null;
        for (Map<?, ?> child : children(node)) {
            String kind = String.valueOf(child.get("kind"));
            String name = String.valueOf(child.get("name"));
            if (kind.equals("AccessSpecDecl")) {
                access = (String) child.get("access");
            } else if (kind.equals("CXXRecordDecl") && name.startsWith(SCOPE)) {
                scope = name.substring(SCOPE.length());
            } else if (kind.equals("StaticAssertDecl") && marker(child) != null) {
                pending.add(marker(child));
            } else if (!pending.isEmpty()) {
                function(c, child, access, pending, scope);
                pending = new ArrayList<>();
            }
        }
        if (!pending.isEmpty()) {
            problem(pending.get(0).location, "nothing follows this macro");
        }
    }

    /** Which of the headers a location belongs to. */
    private String headerOf(String location) {
        String file = location.substring(0, location.lastIndexOf(':'));
        for (Map.Entry<String, Path> header : headers.entrySet()) {
            try {
                if (Files.isSameFile(header.getValue(), Path.of(file))) {
                    return header.getKey();
                }
            } catch (IOException | java.nio.file.InvalidPathException e) {
                // not that one
            }
        }
        return null;
    }

    private void function(NativeClass owner, Map<?, ?> node, String access, List<Marker> markers, String scope) {
        String location = markers.get(0).location;
        String kind = String.valueOf(node.get("kind"));
        String name = String.valueOf(node.get("name"));
        List<String> uses = markers.stream().map(m -> m.kind).filter(k -> !k.equals("name") && !k.equals("access")).collect(Collectors.toList());
        if (uses.size() != 1 || uses.contains("class")) {
            problem(location, "exactly one of NB_NATIVE_STATIC, NB_NATIVE_METHOD and NB_NATIVE_CONSTRUCTOR must stand before a function");
            return;
        }
        NativeMethod m = new NativeMethod();
        m.kind = Kind.valueOf(uses.get(0).toUpperCase(java.util.Locale.ROOT));
        boolean isStatic = "static".equals(node.get("storageClass"));
        boolean fits = m.kind == Kind.CONSTRUCTOR ? kind.equals("CXXConstructorDecl")
                : kind.equals("CXXMethodDecl") && isStatic == (m.kind == Kind.STATIC);
        if (!fits) {
            problem(location, m.kind == Kind.CONSTRUCTOR ? "NB_NATIVE_CONSTRUCTOR needs a constructor (not a template)"
                    : m.kind == Kind.STATIC ? "NB_NATIVE_STATIC needs a static member function (not a template)"
                    : "NB_NATIVE_METHOD needs a non-static member function (not a template)");
            return;
        }
        m.cppName = name;
        m.javaName = m.kind == Kind.CONSTRUCTOR ? "<init>" : value(markers, "name", name);
        m.access = value(markers, "access", "public");
        m.doc = documentation(node);
        if (m.kind != Kind.CONSTRUCTOR && !SourceVersion.isName(m.javaName) || m.javaName.contains(".")) {
            problem(location, "'" + m.javaName + "' is not a valid method name in Java, set another one with NB_JAVA_NAME");
        }
        if (!Set.of("public", "protected", "package", "private").contains(m.access)) {
            problem(location, "\"" + m.access + "\" is not one of \"public\", \"protected\", \"package\" and \"private\"");
        }
        if (!access.equals("public")) {
            problem(location, name + " is " + access + " in C++. For another visibility in Java make it public here and use NB_JAVA_ACCESS");
        }
        if (Boolean.TRUE.equals(node.get("variadic")) || Boolean.TRUE.equals(node.get("explicitlyDeleted"))) {
            problem(location, name + " cannot be called from Java: it is " + (node.containsKey("variadic") ? "variadic" : "deleted"));
        }

        List<String> types = new ArrayList<>();
        String signature = (String) ((Map<?, ?>) node.get("type")).get("qualType");
        types.add(m.kind == Kind.CONSTRUCTOR ? "void" : returnType(signature));
        for (Map<?, ?> child : children(node)) {
            if ("ParmVarDecl".equals(child.get("kind"))) {
                String parameter = (String) child.get("name");
                m.parameterNames.add(parameter == null ? "arg" + m.parameterNames.size() : javaIdentifier(parameter));
                types.add((String) ((Map<?, ?>) child.get("type")).get("qualType"));
            }
        }
        if (types.get(0).equals("auto") || types.get(0).equals("decltype")) {
            problem(location, "write down the return type of " + name + ", the declaration alone must be enough");
            return;
        }
        for (String type : types) {
            if (PLAIN_LONG.matcher(type).find()) {
                problem(location, "'long' has 32 bits on Windows and 64 bits elsewhere, use std::int32_t or std::int64_t");
                return;
            }
        }
        owner.methods.add(m);
        functions.put(scope, new Found(owner, m, location, types));
    }

    /** From a function type as Clang prints it: "R (A, B) const", "R &(A, B)" or "auto (A, B) -> R". */
    static String returnType(String signature) {
        int arrow = signature.lastIndexOf(" -> ");
        if (signature.startsWith("auto (") && arrow > 0) {
            return signature.substring(arrow + 4);
        }
        int depth = 0;
        for (int i = 0; i < signature.length(); i++) {
            char c = signature.charAt(i);
            if (c == '(' && depth == 0) {
                return signature.substring(0, i).trim();
            }
            depth += c == '<' || c == '(' ? 1 : c == '>' || c == ')' ? -1 : 0;
        }
        return signature;
    }

    static String javaIdentifier(String name) {
        return SourceVersion.isKeyword(name) ? name + "_" : name;
    }

    // ------------------------------------------------------------------ second pass

    private String signatures() {
        StringBuilder out = new StringBuilder("template <class...> struct nativebridge_types;\n")
                .append("using ").append(SIGNATURE).append("long = nativebridge_types<char[sizeof(long)]>;\n");
        functions.forEach((scope, f) -> out.append("struct ").append(f.owner.cppName).append("::").append(SCOPE).append(scope)
                .append(" { using ").append(SIGNATURE).append(scope).append(" = ::nativebridge_types<")
                .append(String.join(", ", f.writtenTypes)).append(">; };\n"));
        return out.toString();
    }

    private void resolveTypes(Path file, Object classes) throws IOException {
        Map<String, List<String>> resolved = new HashMap<>();
        clang.ast(file, SIGNATURE, work, json -> {
            while (json.nextDocument()) {
                Map<?, ?> node = (Map<?, ?>) json.value();
                Map<?, ?> type = (Map<?, ?>) node.get("type");
                Object text = type.containsKey("desugaredQualType") ? type.get("desugaredQualType") : type.get("qualType");
                String list = (String) text;
                resolved.put(((String) node.get("name")).substring(SIGNATURE.length()),
                        JavaTypes.split(list.substring(list.indexOf('<') + 1, list.lastIndexOf('>'))));
            }
        });
        JavaTypes types = new JavaTypes(classes, resolved.get("long").get(0).contains("8"));
        for (NativeClass c : api.classes) {
            if (c.hasInstances()) {
                types.addPeer(c.cppName, c.javaName);
            }
        }
        functions.forEach((scope, f) -> {
            List<String> canonical = resolved.get(scope);
            if (canonical == null || canonical.size() != f.writtenTypes.size()) {
                problem(f.location, "Clang did not resolve the types of " + f.method.cppName + ", please report this");
                return;
            }
            try {
                f.method.returnType = types.result(canonical.get(0));
            } catch (IllegalArgumentException e) {
                problem(f.location, "return type of " + f.method.cppName + ": " + e.getMessage());
            }
            for (int i = 1; i < canonical.size(); i++) {
                try {
                    f.method.parameters.add(types.parameter(canonical.get(i)));
                } catch (IllegalArgumentException e) {
                    problem(f.location, "parameter " + i + " of " + f.method.cppName + ": " + e.getMessage());
                }
            }
        });
        failIfProblems();
        functions.values().forEach(f -> f.owner.methods.stream().filter(o -> o != f.method && o.javaName.equals(f.method.javaName)
                && o.parameterDescriptor().equals(f.method.parameterDescriptor())).findFirst().ifPresent(o ->
                problem(f.location, f.method.cppName + " looks the same as another function in Java, set another name with NB_JAVA_NAME")));
        functions.values().forEach(f -> {
            String key = f.method.javaName + f.method.parameterDescriptor();
            if (TAKEN.contains(key) && (!key.equals("close()") || f.owner.hasInstances())) {
                problem(f.location, "Java classes already have a method " + key + ", set another name with NB_JAVA_NAME");
            }
        });
    }

    private void checkClasses() {
        Set<String> names = new HashSet<>();
        for (NativeClass c : api.classes) {
            if (!names.add(c.javaName)) {
                problem(locations.get(c), "there is more than one native class " + c.javaName);
            }
            if (c.hasInstances() && c.methods.stream().noneMatch(m -> m.kind == Kind.CONSTRUCTOR)) {
                problem(locations.get(c), c.cppName + " has methods for Java but no NB_NATIVE_CONSTRUCTOR to create it with");
            }
        }
    }

    // ------------------------------------------------------------------ comments

    /** The comment before a declaration as lines of Javadoc. */
    private static List<String> documentation(Map<?, ?> node) {
        List<String> out = new ArrayList<>();
        for (Map<?, ?> child : children(node)) {
            if ("FullComment".equals(child.get("kind"))) {
                for (Map<?, ?> block : children(child)) {
                    String kind = String.valueOf(block.get("kind"));
                    String text = text(block).trim().replaceAll("`([^`]+)`", "<code>$1</code>");
                    if (kind.equals("ParamCommandComment")) {
                        out.add("@param " + javaIdentifier(String.valueOf(block.get("param"))) + " " + text);
                    } else if (kind.equals("BlockCommandComment") && String.valueOf(block.get("name")).startsWith("return")) {
                        out.add("@return " + text);
                    } else if (!text.isEmpty()) {
                        boolean first = out.isEmpty();
                        out.add((first ? "" : "<p>") + text);
                    }
                }
            }
        }
        // Javadoc wants block tags last.
        List<String> sorted = out.stream().filter(l -> !l.startsWith("@")).collect(Collectors.toList());
        out.stream().filter(l -> l.startsWith("@")).forEach(sorted::add);
        return sorted;
    }

    private static String text(Map<?, ?> comment) {
        StringBuilder out = new StringBuilder();
        if (comment.get("text") != null) {
            out.append(((String) comment.get("text")).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replace("@", "&#64;").replace("\\", "&#92;").replace("*/", "*&#47;"));
        }
        for (Map<?, ?> child : children(comment)) {
            out.append(text(child));
        }
        return out.toString().replaceAll("\\s+", " ");
    }
}
