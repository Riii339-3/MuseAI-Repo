package dev.nativebridge.generator;

import dev.nativebridge.generator.ApiModel.ApiClass;
import dev.nativebridge.generator.ApiModel.ApiField;
import dev.nativebridge.generator.ApiModel.ApiMethod;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.GZIPOutputStream;
import org.objectweb.asm.Opcodes;

/** Writes metadata/*.json for tools and resources/META-INF/nativebridge/&lt;id&gt; for the running mod. */
final class MetadataGenerator {
    private static final int MAX_PROBES = 32;

    private final ApiModel model;
    private final ClassDatabase database;
    private final CppNames names;
    private final Mappings mappings;
    private final GeneratorConfig config;
    private final Nullness nullness;

    private final List<String> mappingLines = new ArrayList<>();
    private final StringBuilder api = new StringBuilder();
    private String fingerprint;

    MetadataGenerator(ApiModel model, ClassDatabase database, CppNames names, Mappings mappings, GeneratorConfig config) {
        this.model = model;
        this.database = database;
        this.names = names;
        this.mappings = mappings;
        this.config = config;
        this.nullness = new Nullness(database, config);
    }

    /** Identifies API + mappings. Compiled into the library and compared when it is loaded. */
    String fingerprint() {
        return fingerprint;
    }

    /** Without names for C++ nothing is written, but the fingerprint is known afterwards. */
    void generate(OutputTree out) throws IOException {
        List<Object> classJson = new ArrayList<>();
        List<Object> methodJson = new ArrayList<>();
        // Descriptors can mention classes that are not generated, so all known class names are mapped.
        for (ClassInfo c : database.all()) {
            String runtime = mappings.classOrSame(c.name);
            if (!runtime.equals(c.name)) {
                mappingLines.add("C\t" + c.name + "\t" + runtime);
            }
        }
        List<Object> mappingJson = new ArrayList<>();
        for (ApiClass c : model.classes()) {
            if (names != null) {
                classJson.add(describe(c));
            }
            api.append("C\t").append(c.info.name).append(c.compileOnly ? "\toptional" : "").append('\n');
            for (ApiField f : c.fields) {
                String runtime = mappings.field(f.declaredIn.name, f.info.name, f.info.descriptor);
                if (runtime != null) {
                    mappingLines.add(String.join("\t", "F", c.info.name, f.info.name, f.info.descriptor, runtime));
                }
                api.append("F\t").append(f.info.name).append('\t').append(f.info.descriptor).append('\t')
                        .append(f.info.isStatic() ? 's' : 'i').append('\n');
            }
            for (ApiField f : c.hiddenFields) { // looked up in the class that declares them
                String runtime = mappings.field(f.declaredIn.name, f.info.name, f.info.descriptor);
                String line = String.join("\t", "F", f.declaredIn.name, f.info.name, f.info.descriptor, runtime == null ? "" : runtime);
                if (runtime != null && !mappingLines.contains(line)) {
                    mappingLines.add(line);
                }
            }
            for (ApiMethod m : c.methods) {
                String runtime = model.runtimeMethodName(mappings, m.declaredIn, m.info);
                if (!runtime.equals(m.info.name)) {
                    mappingLines.add(String.join("\t", "M", c.info.name, m.info.name, m.info.descriptor, runtime));
                }
                api.append("M\t").append(m.info.name).append('\t').append(m.info.descriptor).append('\t')
                        .append(m.info.isStatic() ? 's' : 'i').append('\n');
                Map<String, Object> json = new LinkedHashMap<>();
                json.put("owner", c.info.name);
                json.put("name", m.info.name);
                json.put("descriptor", m.info.descriptor);
                json.put("static", m.info.isStatic());
                if (m.info.signature != null) {
                    json.put("signature", m.info.signature);
                }
                if (!m.info.annotations.isEmpty()) {
                    json.put("annotations", m.info.annotations);
                }
                if (m.declaredIn != c.info) {
                    json.put("declaredIn", m.declaredIn.name);
                }
                methodJson.add(json);
            }
        }
        for (String line : mappingLines) {
            String[] p = line.split("\t");
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("kind", p[0].equals("C") ? "class" : p[0].equals("M") ? "method" : "field");
            json.put("compile", p.length == 3 ? p[1] : p[1] + "." + p[2]);
            if (p.length == 5) {
                json.put("descriptor", p[3]);
            }
            json.put("runtime", p[p.length - 1]);
            mappingJson.add(json);
        }
        String mappingText = mappingLines.isEmpty() ? "" : String.join("\n", mappingLines) + "\n";
        fingerprint = sha256(api + "\n--\n" + mappingText);

        if (names == null) {
            return;
        }
        out.write("metadata/classes.json", Json.lines(classJson));
        out.write("metadata/methods.json", Json.lines(methodJson));
        out.write("metadata/mappings.json", Json.lines(mappingJson));

        String folder = "resources/META-INF/nativebridge/" + config.id + "/";
        out.write(folder + "mappings.tsv", mappingText);
        out.write(folder + "api.tsv.gz", gzip(api.toString()));
        out.write(folder + "manifest.properties", manifest());
    }

    private Map<String, Object> describe(ApiClass c) {
        Map<String, Object> json = new LinkedHashMap<>();
        CppNames.Name name = names.get(c.info.name);
        json.put("name", c.info.name);
        json.put("access", c.info.access);
        json.put("super", c.info.superName);
        json.put("interfaces", c.info.interfaces);
        if (c.info.signature != null) {
            json.put("signature", c.info.signature);
        }
        if (!c.info.annotations.isEmpty()) {
            json.put("annotations", c.info.annotations);
        }
        json.put("origin", c.info.origin);
        if (c.compileOnly) {
            json.put("compileOnly", true);
        }
        json.put("java", sourceName(c.info));
        json.put("typeParameters", typeArguments(c.info));
        json.put("cpp", name.qualified().substring(2));
        json.put("header", "nativebridge/" + name.header);
        List<Object> fields = new ArrayList<>();
        for (ApiField f : c.fields) {
            Map<String, Object> field = new LinkedHashMap<>();
            field.put("name", f.info.name);
            field.put("descriptor", f.info.descriptor);
            field.put("static", f.info.isStatic());
            field.put("final", f.info.isFinal());
            field.put("access", f.info.access); // public, protected, volatile, transient, synthetic, ... as in the class file
            for (String flag : flags(f.info)) {
                field.put(flag, true);
            }
            if (f.info.signature != null) {
                field.put("signature", f.info.signature);
            }
            if (!f.info.isPrimitive()) {
                field.put("nullability", nullness.of(f).name().toLowerCase(java.util.Locale.ROOT));
            }
            if (!f.info.typeAnnotations.isEmpty()) {
                field.put("typeAnnotations", f.info.typeAnnotations);
            }
            if (f.declaredIn != c.info) {
                field.put("declaredIn", f.declaredIn.name);
            }
            if (!f.info.annotations.isEmpty()) {
                field.put("annotations", f.info.annotations);
            }
            fields.add(field);
        }
        json.put("fields", fields);
        return json;
    }

    private static List<String> flags(ClassInfo.FieldInfo f) {
        List<String> out = new ArrayList<>();
        if (f.isVolatile()) {
            out.add("volatile");
        }
        if (f.isTransient()) {
            out.add("transient");
        }
        if (f.isSynthetic()) {
            out.add("synthetic");
        }
        return out;
    }

    /** "java.util.Map.Entry". */
    String sourceName(ClassInfo c) {
        ClassInfo outer = database.get(c.outerName);
        return outer == null ? c.displayName() : sourceName(outer) + "." + c.simpleName;
    }

    /** How many type arguments Java source can give this class. */
    int typeArguments(ClassInfo c) {
        return hasGenericOuter(c) ? 0 : c.generics.typeParameters.size();
    }

    /** Java has no way to name Outer.Inner&lt;X&gt; without the arguments of Outer; such a class is used raw. */
    private boolean hasGenericOuter(ClassInfo c) {
        ClassInfo outer = (c.access & Opcodes.ACC_STATIC) != 0 ? null : database.get(c.outerName);
        return outer != null && (!outer.generics.typeParameters.isEmpty() || hasGenericOuter(outer));
    }

    private String manifest() {
        StringBuilder out = new StringBuilder("# Generated by NativeBridge. Do not edit.\n");
        property(out, "id", config.id);
        property(out, "nativebridge.version", version());
        property(out, "fingerprint", fingerprint);
        property(out, "java.version", Integer.toString(config.javaVersion));
        property(out, "minecraft.version", config.minecraftVersion);
        property(out, "neoforge.version", config.neoForgeVersion);
        property(out, "mapping", mappings.isIdentity() ? "identity" : "mapped");
        // Names that differ between the namespaces. The bootstrap looks at the running game to decide
        // which namespace is in use instead of guessing.
        List<String> probes = new ArrayList<>();
        for (String kind : List.of("C", "M")) {
            for (String line : mappingLines) {
                if (line.startsWith(kind + "\t") && probes.size() < MAX_PROBES) {
                    probes.add(line);
                }
            }
        }
        for (int i = 0; i < probes.size(); i++) {
            property(out, "probe." + i, probes.get(i));
        }
        return out.toString();
    }

    private static void property(StringBuilder out, String key, String value) {
        if (value != null) {
            out.append(key).append('=').append(value.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")).append('\n');
        }
    }

    static String version() {
        String version = MetadataGenerator.class.getPackage().getImplementationVersion();
        return version == null ? "development" : version;
    }

    static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : digest) {
                out.append(String.format("%02x", b));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] gzip(String text) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream zip = new GZIPOutputStream(bytes)) {
            zip.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    /** Difference between what was compiled against and what will be there at run time. */
    static List<String> compareClasspaths(ApiModel model, Mappings mappings, ClassDatabase compile, ClassDatabase runtime) {
        List<String> out = new ArrayList<>();
        for (ApiClass c : model.classes()) {
            // A mapped class legitimately looks different at run time; the bootstrap checks it there.
            boolean mapped = !mappings.classOrSame(c.info.name).equals(c.info.name);
            if (c.info.jdk || mapped || c.compileOnly || compile.sameBytes(runtime, c.info.name)) {
                continue;
            }
            ClassInfo actual = runtime.get(c.info.name);
            TreeSet<String> missing = new TreeSet<>();
            c.methods.stream().filter(m -> m.declaredIn == c.info).forEach(m -> missing.add(m.info.name + m.info.descriptor));
            c.fields.stream().filter(f -> f.declaredIn == c.info).forEach(f -> missing.add(f.info.name + " " + f.info.descriptor));
            actual.methods.forEach(m -> missing.remove(m.name + m.descriptor));
            actual.fields.forEach(f -> missing.remove(f.name + " " + f.descriptor));
            for (String member : missing) {
                out.add("missing member " + c.info.name + "." + member + " (" + c.info.origin + " vs " + actual.origin + ")");
            }
        }
        return out;
    }
}
