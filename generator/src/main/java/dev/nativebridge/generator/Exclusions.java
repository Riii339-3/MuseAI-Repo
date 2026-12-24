package dev.nativebridge.generator;

import dev.nativebridge.generator.ClassInfo.FieldInfo;
import dev.nativebridge.generator.ClassInfo.MethodInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.objectweb.asm.Opcodes;

/** Blacklist and visibility rules. */
final class Exclusions {
    private final GeneratorConfig config;
    private final List<String> packages = new ArrayList<>();
    private final List<Pattern> classes;
    private final List<Pattern> methods;
    private final List<Pattern> fields;
    private final List<Pattern> jars;

    Exclusions(GeneratorConfig config) {
        this.config = config;
        for (String prefix : config.excludedPackages) {
            String clean = prefix.replace('/', '.');
            while (clean.endsWith(".") || clean.endsWith("*")) {
                clean = clean.substring(0, clean.length() - 1);
            }
            if (!clean.isEmpty()) {
                packages.add(clean);
            }
        }
        classes = globs(config.excludedClasses);
        methods = globs(config.excludedMethods);
        fields = globs(config.excludedFields);
        jars = globs(config.excludedJars);
    }

    static Pattern glob(String text) {
        StringBuilder regex = new StringBuilder();
        for (char c : text.replace('/', '.').toCharArray()) {
            regex.append(c == '*' ? ".*" : Pattern.quote(String.valueOf(c)));
        }
        return Pattern.compile(regex.toString());
    }

    static List<Pattern> globs(List<String> texts) {
        List<Pattern> out = new ArrayList<>();
        texts.forEach(text -> out.add(glob(text)));
        return out;
    }

    static boolean matchesClass(List<Pattern> patterns, String internalName) {
        String binary = internalName.replace('/', '.');
        String source = binary.replace('$', '.');
        return patterns.stream().anyMatch(p -> p.matcher(binary).matches() || p.matcher(source).matches());
    }

    static boolean matchesMember(List<Pattern> patterns, String owner, String member, String descriptor) {
        String binary = owner.replace('/', '.') + "#" + member;
        String source = binary.replace('$', '.');
        String suffix = descriptor.replace('/', '.');
        return patterns.stream().anyMatch(p -> p.matcher(binary).matches() || p.matcher(source).matches()
                || p.matcher(binary + suffix).matches() || p.matcher(source + suffix).matches());
    }

    boolean allowsJar(String fileName) {
        return jars.stream().noneMatch(p -> p.matcher(fileName).matches());
    }

    boolean allowsClass(ClassInfo c, ClassDatabase database) {
        String pkg = c.packageName();
        for (String prefix : packages) {
            if (pkg.equals(prefix) || pkg.startsWith(prefix + ".")) {
                return false;
            }
        }
        for (ClassInfo at = c; at != null; at = database.get(at.outerName)) {
            if (!allowsAccess(at.access) || matchesClass(classes, at.name)) {
                return false; // a public class nested in a hidden one is not accessible either
            }
            if (at.outerName != null && database.get(at.outerName) == null) {
                return false;
            }
        }
        return true;
    }

    boolean allowsMethod(ClassInfo owner, MethodInfo m) {
        return !m.isSynthetic() && allowsAccess(m.access) && !matchesMember(methods, owner.name, m.name, m.descriptor);
    }

    boolean allowsField(ClassInfo owner, FieldInfo f) {
        return (config.syntheticFields || !f.isSynthetic()) && allowsAccess(f.access) && !matchesMember(fields, owner.name, f.name, "");
    }

    private boolean allowsAccess(int access) {
        if ((access & Opcodes.ACC_PUBLIC) != 0) {
            return config.publicMembers;
        }
        if ((access & Opcodes.ACC_PROTECTED) != 0) {
            return config.protectedMembers;
        }
        if ((access & Opcodes.ACC_PRIVATE) != 0) {
            return config.privateMembers;
        }
        return config.packagePrivateMembers;
    }
}
