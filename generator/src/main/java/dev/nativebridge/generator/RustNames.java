package dev.nativebridge.generator;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Assigns Rust modules, type names and files, avoiding every kind of clash. */
final class RustNames {
    private static final Set<String> KEYWORDS = Set.of(("abstract as async await become box break const continue do dyn else enum extern "
            + "false final fn for gen if impl in let loop macro match mod move mut override priv pub ref return static struct trait true try "
            + "type typeof unsafe unsized use virtual where while yield").split(" "));
    /** Keywords that cannot be written as r#name. */
    private static final Set<String> NEVER = Set.of("self", "Self", "super", "crate", "_");
    /** What the runtime has at the root of the crate. */
    private static final Set<String> ROOT = Set.of(("array error generated iterate member native object peer pass reference registry string vm "
            + "jni library prelude rt scope").split(" "));

    /** Rust identity of one generated class. */
    static final class Name {
        /** "minecraft::server" */
        final String module;
        /** "MinecraftServer", nested classes: "Outer_Inner" */
        final String simple;
        /** "minecraft/server/MinecraftServer.rs", relative to src/generated/ */
        final String file;

        Name(String module, String simple, String file) {
            this.module = module;
            this.simple = simple;
            this.file = file;
        }

        String qualified() {
            return "crate::" + module + "::" + simple;
        }
    }

    private final GeneratorConfig config;
    private final Map<String, Name> names = new HashMap<>();

    RustNames(ApiModel model, ClassDatabase database, GeneratorConfig config) {
        this.config = config;
        Set<String> modules = new HashSet<>();
        for (ApiModel.ApiClass c : model.classes()) {
            String module = moduleOf(c.info.packageName());
            for (int end = module.length(); end > 0; end = module.lastIndexOf("::", end - 1)) {
                modules.add(module.substring(0, end));
            }
        }
        // Case-insensitive, because Windows and macOS file systems are. The model iterates in a stable order.
        Set<String> files = new HashSet<>();
        for (ApiModel.ApiClass c : model.classes()) {
            String module = moduleOf(c.info.packageName());
            String folder = folder(module);
            String base = identifier(CppNames.nestedName(c.info, database));
            String simple = base;
            for (int i = 2; modules.contains(module + "::" + simple) || simple.equalsIgnoreCase("mod")
                    || !files.add((folder + "/" + simple).toLowerCase(Locale.ROOT)); i++) {
                simple = base + "_" + i;
            }
            names.put(c.info.name, new Name(module, simple, folder + "/" + plain(simple) + ".rs"));
        }
    }

    Name get(String internalName) {
        return names.get(internalName);
    }

    /** Folder of a module. */
    static String folder(String module) {
        return plain(module.replace("::", "/"));
    }

    private static String plain(String id) {
        return id.replace("r#", "");
    }

    private String moduleOf(String pkg) {
        StringBuilder out = new StringBuilder();
        for (String part : config.namespacePath(pkg)) {
            String id = identifier(part);
            if (out.length() == 0 && ROOT.contains(id)) {
                id += "_";
            }
            out.append(out.length() == 0 ? "" : "::").append(id);
        }
        return out.toString();
    }

    /** Turns any JVM name into a Rust identifier, keywords into raw ones. */
    static String identifier(String name) {
        StringBuilder out = new StringBuilder(name.length() + 1);
        name.codePoints().forEach(c -> {
            if (c < 128 && (Character.isLetterOrDigit(c) || c == '_')) {
                out.appendCodePoint(c);
            } else if (c < 128) {
                out.append('_');
            } else {
                out.append(String.format("_u%04x", c));
            }
        });
        if (out.length() == 0 || Character.isDigit(out.charAt(0))) {
            out.insert(0, '_');
        }
        String id = out.toString();
        return NEVER.contains(id) ? id + "_" : KEYWORDS.contains(id) ? "r#" + id : id;
    }

    /** "getPlayerList" to "get_player_list", "getUUID" to "get_uuid", "toVec3d" to "to_vec3d", "is2D" to "is2d". */
    static String snakeCase(String name) {
        StringBuilder out = new StringBuilder(name.length() + 8);
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isUpperCase(c) && i > 0) {
                char before = name.charAt(i - 1);
                boolean lowerNext = i + 1 < name.length() && Character.isLowerCase(name.charAt(i + 1));
                if (Character.isLowerCase(before) || lowerNext && (Character.isDigit(before) || Character.isUpperCase(before))) {
                    out.append('_');
                }
            }
            out.append(c < 128 ? Character.toLowerCase(c) : c);
        }
        return out.toString();
    }

    /** Appends to a possibly raw identifier. */
    static String extend(String id, String suffix) {
        return plain(id) + suffix;
    }
}
