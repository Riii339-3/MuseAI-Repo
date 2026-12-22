package dev.nativebridge.generator;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Assigns C++ namespaces, class names and header paths, avoiding every kind of clash. */
final class CppNames {
    /** Keywords, alternative tokens and macros that standard headers or windows.h commonly define. */
    private static final Set<String> RESERVED = Set.of((
            "alignas alignof and and_eq asm auto bitand bitor bool break case catch char char8_t char16_t char32_t class compl "
            + "concept const consteval constexpr constinit const_cast continue co_await co_return co_yield decltype default delete "
            + "do double dynamic_cast else enum explicit export extern false float for friend goto if inline int long mutable "
            + "namespace new noexcept not not_eq nullptr operator or or_eq private protected public register reinterpret_cast "
            + "requires return short signed sizeof static static_assert static_cast struct switch template this thread_local throw "
            + "true try typedef typeid typename union unsigned using virtual void volatile wchar_t while xor xor_eq "
            // macros: C / C++ library
            + "NULL EOF assert errno stdin stdout stderr offsetof setjmp va_start va_arg va_end va_copy BUFSIZ FILENAME_MAX "
            + "FOPEN_MAX L_tmpnam SEEK_CUR SEEK_END SEEK_SET TMP_MAX RAND_MAX EXIT_FAILURE EXIT_SUCCESS CLOCKS_PER_SEC "
            + "NAN INFINITY HUGE_VAL HUGE_VALF HUGE_VALL MATH_ERRNO CHAR_BIT CHAR_MAX CHAR_MIN INT_MAX INT_MIN LONG_MAX LONG_MIN "
            + "SHRT_MAX SHRT_MIN UINT_MAX ULONG_MAX USHRT_MAX SCHAR_MAX SCHAR_MIN UCHAR_MAX LLONG_MAX LLONG_MIN ULLONG_MAX "
            + "SIZE_MAX PTRDIFF_MAX PTRDIFF_MIN WCHAR_MAX WCHAR_MIN INT8_MAX INT16_MAX INT32_MAX INT64_MAX INT8_MIN INT16_MIN "
            + "INT32_MIN INT64_MIN FLT_MAX FLT_MIN FLT_EPSILON DBL_MAX DBL_MIN DBL_EPSILON FLT_RADIX "
            + "LC_ALL LC_COLLATE LC_CTYPE LC_MONETARY LC_NUMERIC LC_TIME "
            + "SIGABRT SIGFPE SIGILL SIGINT SIGSEGV SIGTERM SIG_DFL SIG_ERR SIG_IGN WNOHANG WUNTRACED "
            // macros: platforms
            + "unix linux i386 major minor makedev TRUE FALSE BOOL ERROR DELETE IN OUT OPTIONAL CONST VOID THIS interface "
            + "small near far pascal cdecl CALLBACK WINAPI PASCAL STRICT IGNORE INFINITE NO_ERROR ABSOLUTE RELATIVE "
            + "BIG_ENDIAN LITTLE_ENDIAN PDP_ENDIAN BYTE_ORDER SSIZE_MAX PATH_MAX NAME_MAX IOV_MAX SOMAXCONN "
            + "TRANSPARENT OPAQUE DIFFERENCE DOMAIN OVERFLOW UNDERFLOW SING PLOSS TLOSS EXCEPTION_EXECUTE_HANDLER "
            // macros: jni.h
            + "JNIEXPORT JNIIMPORT JNICALL JNI_TRUE JNI_FALSE JNI_OK JNI_ERR JNI_COMMIT JNI_ABORT "
            // namespaces and names the generated code relies on
            + "std nativebridge adopt borrow new_").split(" "));

    /** SO_KEEPALIVE and friends, which Java network libraries use as constant names too. */
    private static final Pattern SOCKET_MACRO = Pattern.compile("(SO|IP|TCP)_[A-Z0-9_]+");

    /** C++ identity of one generated class. */
    static final class Name {
        /** "nativebridge::minecraft::server" */
        final String namespace;
        /** "MinecraftServer", nested classes: "Outer_Inner" */
        final String simple;
        /** "minecraft/server/MinecraftServer.hpp", relative to include/nativebridge/ */
        final String header;

        Name(String namespace, String simple, String header) {
            this.namespace = namespace;
            this.simple = simple;
            this.header = header;
        }

        String qualified() {
            return "::" + namespace + "::" + simple;
        }
    }

    private final GeneratorConfig config;
    private final Map<String, Name> names = new HashMap<>();

    CppNames(ApiModel model, ClassDatabase database, GeneratorConfig config) {
        this.config = config;
        Set<String> namespaces = new HashSet<>();
        for (ApiModel.ApiClass c : model.classes()) {
            String ns = namespaceOf(c.info.packageName());
            for (int end = ns.length(); end > 0; end = ns.lastIndexOf("::", end - 1)) {
                namespaces.add(ns.substring(0, end));
            }
        }
        // Case-insensitive, because Windows and macOS file systems are. The model iterates in a stable order.
        Set<String> used = new HashSet<>(Set.of("runtime", "detail"));
        for (ApiModel.ApiClass c : model.classes()) {
            String ns = namespaceOf(c.info.packageName());
            String folder = ns.substring("nativebridge::".length()).replace("::", "/");
            String base = identifier(nestedName(c.info, database));
            String simple = base;
            for (int i = 2; namespaces.contains(ns + "::" + simple)
                    || !used.add((folder + "/" + simple).toLowerCase(Locale.ROOT)); i++) {
                simple = base + "_" + i;
            }
            names.put(c.info.name, new Name(ns, simple, folder + "/" + simple + ".hpp"));
        }
    }

    Name get(String internalName) {
        return names.get(internalName);
    }

    private static String nestedName(ClassInfo c, ClassDatabase database) {
        ClassInfo outer = database.get(c.outerName);
        return outer == null ? c.simpleName : nestedName(outer, database) + "_" + c.simpleName;
    }

    private String namespaceOf(String pkg) {
        String best = null;
        for (String prefix : new TreeSet<>(config.namespaces.keySet())) {
            boolean matches = pkg.equals(prefix) || pkg.startsWith(prefix + ".");
            if (matches && (best == null || prefix.length() > best.length())) {
                best = prefix;
            }
        }
        String root = best == null ? config.externalNamespace : config.namespaces.get(best);
        String rest = best == null ? pkg : pkg.substring(Math.min(pkg.length(), best.length() + 1));
        StringBuilder out = new StringBuilder("nativebridge");
        for (String part : (root.replace("::", ".") + "." + rest).split("\\.")) {
            if (!part.isEmpty()) {
                out.append("::").append(namespacePart(part));
            }
        }
        return out.toString();
    }

    private static String namespacePart(String part) {
        String id = identifier(part);
        return id.equals("runtime") || id.equals("detail") || id.equals("native") ? id + "_" : id;
    }

    /** Turns any JVM name into a C++ identifier that is neither a keyword nor a likely macro. */
    static String identifier(String name) {
        StringBuilder out = new StringBuilder(name.length() + 1);
        name.codePoints().forEach(c -> {
            if (c < 128 && (Character.isLetterOrDigit(c) || c == '_')) {
                out.appendCodePoint(c);
            } else if (c < 128) {
                out.append('_'); // '$' in generated names, '-' in Kotlin names
            } else {
                out.append(String.format("_u%04x", c));
            }
        });
        if (out.length() == 0 || Character.isDigit(out.charAt(0))) {
            out.insert(0, '_');
        }
        String id = out.toString();
        return RESERVED.contains(id) || SOCKET_MACRO.matcher(id).matches() || id.startsWith("nb_") ? id + "_" : id;
    }
}
