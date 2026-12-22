package dev.nativebridge;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds out which names the running game uses, by looking at class files rather than at version numbers.
 * Does not load any class: loading game classes early would get in the way of Mixin.
 */
final class NamespaceProbe {
    private final List<ClassLoader> loaders;

    NamespaceProbe(List<ClassLoader> loaders) {
        this.loaders = loaders;
    }

    boolean usesRuntimeNames(String id, List<String> probes, String[] mappings) throws IOException {
        Map<String, String> classes = new HashMap<>();
        for (String line : mappings) {
            String[] p = line.split("\t");
            if (p[0].equals("C")) {
                classes.put(p[1], p[2]);
            }
        }
        int runtime = 0;
        int compile = 0;
        for (String probe : probes) {
            String[] p = probe.split("\t");
            if (p[0].equals("C")) {
                runtime += classBytes(p[2]) != null ? 1 : 0;
                compile += classBytes(p[1]) != null ? 1 : 0;
            } else {
                byte[] file = classBytes(classes.getOrDefault(p[1], p[1]));
                runtime += file != null && mentions(file, p[4]) ? 1 : 0;
                file = classBytes(p[1]);
                compile += file != null && mentions(file, p[2]) ? 1 : 0;
            }
        }
        if (runtime == compile) {
            throw new UnsatisfiedLinkError("Native library '" + id + "': cannot tell which mapping the running game uses ("
                    + runtime + " runtime names and " + compile + " compile names found in " + probes.size() + " probes)");
        }
        return runtime > compile;
    }

    private byte[] classBytes(String internalName) throws IOException {
        for (ClassLoader loader : loaders) {
            try (InputStream in = loader.getResourceAsStream(internalName + ".class")) {
                if (in != null) {
                    return in.readAllBytes();
                }
            }
        }
        return null;
    }

    /** Whether the constant pool has this string: tag 1, two length bytes, text. */
    private static boolean mentions(byte[] file, String name) {
        byte[] text = name.getBytes(StandardCharsets.UTF_8);
        byte[] entry = new byte[text.length + 3];
        entry[0] = 1;
        entry[1] = (byte) (text.length >> 8);
        entry[2] = (byte) text.length;
        System.arraycopy(text, 0, entry, 3, text.length);
        search:
        for (int i = 0; i <= file.length - entry.length; i++) {
            for (int j = 0; j < entry.length; j++) {
                if (file[i + j] != entry[j]) {
                    continue search;
                }
            }
            return true;
        }
        return false;
    }
}
