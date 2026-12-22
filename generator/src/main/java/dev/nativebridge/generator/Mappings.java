package dev.nativebridge.generator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Compile namespace to runtime namespace.
 *
 * <p>Reads TSRG / TSRG2 (what ModDevGradle writes for legacy Forge), SRG and ProGuard mapping files.
 * Descriptors are always kept in the compile namespace; runtime descriptors are derived from the
 * class names.
 */
public final class Mappings {
    private final Map<String, String> classes = new HashMap<>();
    private final Map<String, String> methods = new HashMap<>();
    private final Map<String, String> fields = new HashMap<>();

    static Mappings identity() {
        return new Mappings();
    }

    public static Mappings read(Path file) throws IOException {
        Mappings out = new Mappings();
        List<String> lines = Files.readAllLines(file);
        String first = lines.stream().filter(l -> !l.isBlank() && !l.startsWith("#")).findFirst().orElse("");
        try {
            if (first.matches("(PK|CL|FD|MD): .*")) {
                out.readSrg(lines);
            } else if (first.contains(" -> ")) {
                out.readProguard(lines);
            } else {
                out.readTsrg(lines);
            }
        } catch (RuntimeException e) {
            throw new IOException("cannot parse mapping file " + file + ": " + e.getMessage(), e);
        }
        return out;
    }

    public boolean isIdentity() {
        return classes.isEmpty() && methods.isEmpty() && fields.isEmpty();
    }

    public String classOrSame(String name) {
        return classes.getOrDefault(name, name);
    }

    /** Runtime name of a member declared in exactly this class, or null if it is not mapped. */
    String method(String owner, String name, String descriptor) {
        return methods.get(owner + ' ' + name + descriptor);
    }

    String field(String owner, String name) {
        return fields.get(owner + ' ' + name);
    }

    private void readTsrg(List<String> lines) {
        String owner = null;
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#") || line.startsWith("tsrg2 ") || line.startsWith("\t\t")) {
                continue; // header, parameter names and "static" markers
            }
            String[] p = line.trim().split(" ");
            if (!Character.isWhitespace(line.charAt(0))) {
                if (p.length < 2) {
                    throw new IllegalArgumentException("bad class line: " + line);
                }
                owner = null;
                if (!p[0].endsWith("/")) { // package lines end with '/'
                    owner = p[0];
                    putIfDifferent(classes, p[0], p[0], p[1]);
                }
            } else if (owner != null) {
                boolean method = p.length >= 3 && p[1].startsWith("(");
                if (method) {
                    putIfDifferent(methods, owner + ' ' + p[0] + p[1], p[0], p[2]);
                } else { // "name mapped" or, in TSRG2, "name descriptor mapped"
                    putIfDifferent(fields, owner + ' ' + p[0], p[0], p[p.length - 1]);
                }
            }
        }
    }

    private void readSrg(List<String> lines) {
        for (String line : lines) {
            String[] p = line.trim().split(" ");
            switch (p[0]) {
                case "CL:":
                    putIfDifferent(classes, p[1], p[1], p[2]);
                    break;
                case "FD:": {
                    String target = p[p.length == 5 ? 3 : 2]; // XSRG carries descriptors
                    putIfDifferent(fields, owner(p[1]) + ' ' + member(p[1]), member(p[1]), member(target));
                    break;
                }
                case "MD:":
                    putIfDifferent(methods, owner(p[1]) + ' ' + member(p[1]) + p[2], member(p[1]), member(p[3]));
                    break;
                default:
                    break;
            }
        }
    }

    private void readProguard(List<String> lines) {
        String owner = null;
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            int arrow = line.indexOf(" -> ");
            String left = line.substring(0, arrow).trim();
            String right = line.substring(arrow + 4).trim();
            if (!Character.isWhitespace(line.charAt(0))) {
                owner = left.replace('.', '/');
                putIfDifferent(classes, owner, owner, right.substring(0, right.length() - 1).replace('.', '/'));
                continue;
            }
            left = left.replaceFirst("^(\\d+:\\d+:)", "");
            int space = left.indexOf(' ');
            String type = left.substring(0, space);
            String rest = left.substring(space + 1);
            int paren = rest.indexOf('(');
            if (paren < 0) {
                putIfDifferent(fields, owner + ' ' + rest, rest, right);
            } else {
                StringBuilder descriptor = new StringBuilder("(");
                String args = rest.substring(paren + 1, rest.indexOf(')'));
                for (String arg : args.isEmpty() ? new String[0] : args.split(",")) {
                    descriptor.append(descriptorOf(arg));
                }
                descriptor.append(')').append(descriptorOf(type));
                String name = rest.substring(0, paren);
                putIfDifferent(methods, owner + ' ' + name + descriptor, name, right);
            }
        }
    }

    private static String descriptorOf(String sourceType) {
        if (sourceType.endsWith("[]")) {
            return "[" + descriptorOf(sourceType.substring(0, sourceType.length() - 2));
        }
        for (char c : "ZBCSIJFDV".toCharArray()) {
            if (GenericType.primitiveName(c).equals(sourceType)) {
                return String.valueOf(c);
            }
        }
        return "L" + sourceType.replace('.', '/') + ";";
    }

    private static String owner(String path) {
        return path.substring(0, path.lastIndexOf('/'));
    }

    private static String member(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static void putIfDifferent(Map<String, String> map, String key, String from, String to) {
        if (!from.equals(to)) {
            map.put(key, to);
        }
    }
}
