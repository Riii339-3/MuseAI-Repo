package dev.nativebridge;

import java.io.BufferedReader;
import java.io.IOException;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Compares the generated API with the classes that are really there. */
final class ApiVerifier {
    private final List<ClassLoader> loaders;
    private final Map<String, String> classNames = new HashMap<>();
    private final Map<String, String> memberNames = new HashMap<>();
    private final Map<Class<?>, Set<String>> declared = new HashMap<>();
    private final List<String> problems = new ArrayList<>();

    private ApiVerifier(List<ClassLoader> loaders, String[] mappings) {
        this.loaders = loaders;
        for (String line : mappings) {
            String[] p = line.split("\t");
            if (p[0].equals("C")) {
                classNames.put(p[1], p[2]);
            } else {
                memberNames.put(String.join("\t", p[0], p[1], p[2], p[3]), p[4]);
            }
        }
    }

    static List<String> verify(BufferedReader api, List<ClassLoader> loaders, String[] mappings) throws IOException {
        ApiVerifier v = new ApiVerifier(loaders, mappings);
        String owner = null;
        Set<String> available = null;
        for (String line = api.readLine(); line != null; line = api.readLine()) {
            String[] p = line.split("\t");
            if (p[0].equals("C")) {
                owner = p[1];
                available = v.members(owner, p.length > 2);
            } else if (available != null) {
                String name = v.memberNames.getOrDefault(String.join("\t", p[0], owner, p[1], p[2]), p[1]);
                if (!available.contains(String.join("\t", p[0], name, v.map(p[2]), p[3]))) {
                    v.problems.add("missing " + (p[0].equals("M") ? "method " : "field ") + owner + "." + p[1] + " " + p[2]
                            + (name.equals(p[1]) ? "" : " (runtime name " + name + ")"));
                }
            }
        }
        return v.problems;
    }

    /** All members JNI would find: own, inherited, and from interfaces. */
    private Set<String> members(String compileName, boolean optional) {
        String name = classNames.getOrDefault(compileName, compileName);
        try {
            Set<String> out = new HashSet<>();
            Set<Class<?>> seen = new HashSet<>();
            Deque<Class<?>> todo = new ArrayDeque<>();
            todo.add(find(name.replace('/', '.')));
            while (!todo.isEmpty()) {
                Class<?> c = todo.remove();
                if (!seen.add(c)) {
                    continue;
                }
                out.addAll(declared.computeIfAbsent(c, ApiVerifier::declaredMembers));
                if (c.getSuperclass() != null) {
                    todo.add(c.getSuperclass());
                }
                todo.addAll(List.of(c.getInterfaces()));
            }
            return out;
        } catch (ClassNotFoundException e) {
            if (!optional) { // a compileOnly dependency
                problems.add("missing class " + compileName + (name.equals(compileName) ? "" : " (runtime name " + name + ")"));
            }
        } catch (LinkageError e) {
            problems.add("cannot link class " + compileName + ": " + e);
        }
        return null;
    }

    private Class<?> find(String name) throws ClassNotFoundException {
        for (ClassLoader loader : loaders) {
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException e) {
                // try the next one
            }
        }
        throw new ClassNotFoundException(name);
    }

    private static Set<String> declaredMembers(Class<?> c) {
        Set<String> out = new HashSet<>();
        for (Method m : c.getDeclaredMethods()) {
            out.add(key("M", m.getName(), MethodType.methodType(m.getReturnType(), m.getParameterTypes()).toMethodDescriptorString(), m.getModifiers()));
        }
        for (Constructor<?> m : c.getDeclaredConstructors()) {
            out.add(key("M", "<init>", MethodType.methodType(void.class, m.getParameterTypes()).toMethodDescriptorString(), 0));
        }
        for (Field f : c.getDeclaredFields()) {
            out.add(key("F", f.getName(), MethodType.methodType(f.getType()).toMethodDescriptorString().substring(2), f.getModifiers()));
        }
        return out;
    }

    private static String key(String kind, String name, String descriptor, int modifiers) {
        return String.join("\t", kind, name, descriptor, Modifier.isStatic(modifiers) ? "s" : "i");
    }

    private String map(String descriptor) {
        if (classNames.isEmpty()) {
            return descriptor;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < descriptor.length(); i++) {
            char c = descriptor.charAt(i);
            out.append(c);
            if (c == 'L') {
                int end = descriptor.indexOf(';', i);
                String name = descriptor.substring(i + 1, end);
                out.append(classNames.getOrDefault(name, name)).append(';');
                i = end;
            }
        }
        return out.toString();
    }
}
