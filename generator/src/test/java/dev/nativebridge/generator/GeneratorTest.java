package dev.nativebridge.generator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.ToolProvider;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Compiles small Java sources, runs the generator on them and looks at the output. */
public class GeneratorTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final GeneratorConfig config = new GeneratorConfig();
    private Path out;

    @Before
    public void configure() {
        out = folder.getRoot().toPath().resolve("out");
        config.outputDirectory = out;
        config.includeJdk = false;
        config.javaVersion = 11;
    }

    /** Sources are given as "package/Name", text, ... */
    private Path jar(String name, String... sources) throws IOException {
        Path root = folder.newFolder().toPath();
        List<String> files = new ArrayList<>(List.of("-d", root.resolve("classes").toString()));
        Files.createDirectories(root.resolve("classes"));
        for (int i = 0; i < sources.length; i += 2) {
            Path file = root.resolve("src").resolve(sources[i] + ".java");
            Files.createDirectories(file.getParent());
            Files.writeString(file, sources[i + 1]);
            files.add(file.toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, files.toArray(new String[0])));
        Path jar = root.resolve(name);
        try (JarOutputStream zip = new JarOutputStream(Files.newOutputStream(jar)); Stream<Path> all = Files.walk(root.resolve("classes"))) {
            for (Path file : all.filter(Files::isRegularFile).collect(Collectors.toList())) {
                zip.putNextEntry(new JarEntry(root.resolve("classes").relativize(file).toString().replace('\\', '/')));
                zip.write(Files.readAllBytes(file));
            }
        }
        return jar;
    }

    private NativeBridgeGenerator.Report run() throws IOException {
        return NativeBridgeGenerator.run(config);
    }

    private String declaration(String path) throws IOException {
        return Files.readString(out.resolve("include/nativebridge/detail/decl/" + path + ".hpp"));
    }

    private boolean generated(String path) {
        return Files.exists(out.resolve("include/nativebridge/" + path + ".hpp"));
    }

    @Test
    public void everythingPublicIsGeneratedWithoutConfiguration() throws IOException {
        config.compileClasspath.add(jar("a.jar",
                "net/minecraft/A", "package net.minecraft; public abstract class A { public int f; int hidden; public abstract B b(); void h() {} }",
                "net/minecraft/B", "package net.minecraft; public interface B { enum E { X } }",
                "net/minecraft/C", "package net.minecraft; class C {}",
                "org/lib/D", "package org.lib; public class D {}"));
        run();
        assertTrue(generated("minecraft/A"));
        assertTrue(generated("minecraft/B"));
        assertTrue(generated("minecraft/B_E"));
        assertFalse(generated("minecraft/C"));
        assertTrue(generated("external/org/lib/D"));
        String a = declaration("minecraft/A");
        assertTrue(a, a.contains("inline ::nativebridge::minecraft::B b() const;"));
        assertTrue(a, a.contains("inline int32_t get_f() const;"));
        assertFalse(a, a.contains("hidden") || a.contains(" h("));
        assertFalse("abstract classes have no constructor", a.contains("new_"));
    }

    @Test
    public void publicMethodsOfHiddenSuperclassesAreKept() throws IOException {
        config.compileClasspath.add(jar("a.jar",
                "p/Base", "package p; abstract class Base<T> { public T value() { return null; } public int plain() { return 1; } }",
                "p/A", "package p; public class A extends Base<String> implements Comparable<A> { public int compareTo(A o) { return 0; } }"));
        run();
        String a = declaration("external/p/A");
        assertTrue(a, a.contains("inline ::nativebridge::JavaString value() const;"));
        assertTrue(a, a.contains("inline int32_t plain() const;"));
        assertEquals("the bridge compareTo(Object) is not a method of its own", 1, a.split("compareTo\\(const").length - 1);
    }

    @Test
    public void exclusionsLeaveOpaqueObjects() throws IOException {
        Path library = jar("skipped-1.0.jar", "s/S", "package s; public class S {}");
        config.compileClasspath.addAll(List.of(library, jar("a.jar",
                "p/A", "package p; public class A { public q.B b; public void gone() {} public void gone(int i) {} public int f; public void stays() {} }",
                "p/X", "package p; public class X { public static class In {} }",
                "q/B", "package q; public class B {}")));
        config.excludedPackages.add("q");
        config.excludedClasses.add("p.X");
        config.excludedMethods.add("p.A#gone(I)V");
        config.excludedFields.add("p.*#f");
        config.excludedJars.add("skipped-*.jar");
        run();
        assertFalse(generated("external/q/B") || generated("external/p/X") || generated("external/p/X_In") || generated("external/s/S"));
        String a = declaration("external/p/A");
        assertTrue(a, a.contains("inline ::nativebridge::JavaObject get_b() const;"));
        assertTrue(a, a.contains("void gone() const;"));
        assertFalse(a, a.contains("gone(int32_t") || a.contains("get_f"));
    }

    @Test
    public void reachabilityFollowsTypes() throws IOException {
        config.compileClasspath.add(jar("a.jar",
                "p/A", "package p; public class A { public java.util.List<B[]> b() { return null; } }",
                "p/B", "package p; public class B extends C {}",
                "p/C", "package p; public class C {}",
                "p/D", "package p; public class D {}"));
        config.mode = GeneratorConfig.Mode.REACHABLE;
        config.roots.add("p.A");
        run();
        assertTrue(generated("external/p/A") && generated("external/p/B") && generated("external/p/C"));
        assertFalse(generated("external/p/D"));
    }

    @Test
    public void namesThatAreNotCpp() throws IOException {
        config.compileClasspath.add(jar("a.jar", "p/union/A", "package p.union; public class A { public static final int NULL = 1; "
                + "public void delete(int template) {} public A A() { return this; } public int a; public int get_a() { return 0; } }"));
        run();
        String a = declaration("external/p/union_/A");
        assertTrue(a, a.contains("NULL_{1}"));
        assertTrue(a, a.contains("void delete_(int32_t"));
        assertTrue(a, a.contains("::A A_() const;"));
        assertTrue("field accessor avoids the method", a.contains("int32_t get_a_() const;"));
    }

    @Test
    public void duplicatesAreReportedAndTheFirstWins() throws IOException {
        config.compileClasspath.add(jar("first.jar", "p/A", "package p; public class A { public void first() {} }"));
        config.compileClasspath.add(jar("second.jar", "p/A", "package p; public class A { public void second() {} }"));
        NativeBridgeGenerator.Report report = run();
        assertEquals(1, report.duplicates.size());
        assertEquals("first.jar", report.duplicates.get(0).usedOrigin);
        assertEquals("second.jar", report.duplicates.get(0).ignoredOrigin);
        assertFalse(report.duplicates.get(0).identical);
        assertTrue(declaration("external/p/A").contains("first()"));
    }

    @Test
    public void runtimeClasspathIsComparedAndCompileOnlyIsMarked() throws IOException {
        config.compileClasspath.add(jar("api.jar", "p/A", "package p; public class A { public void a() {} public void b() {} }",
                "p/B", "package p; public class B {}"));
        config.runtimeClasspath.add(jar("runtime.jar", "p/A", "package p; public class A { public void a() {} }"));
        NativeBridgeGenerator.Report report = run();
        assertEquals(report.runtimeDifferences.toString(), 1, report.runtimeDifferences.size());
        assertTrue(report.runtimeDifferences.get(0).startsWith("missing member p/A.b()V"));
        assertEquals("{api.jar=1}", report.compileOnly.toString());
        assertTrue(declaration("external/p/B").contains("may be missing at run time"));
        assertFalse(declaration("external/p/A").contains("may be missing at run time"));
        String database = Files.readString(out.resolve("metadata/classes.json"));
        assertEquals(1, database.split("\"compileOnly\":true", -1).length - 1);
    }

    @Test
    public void databaseDescribesClassesForTheNativeApi() throws IOException {
        config.compileClasspath.add(jar("a.jar", "p/A", "package p; @Mark public class A<T, U> { @Mark public int f; @Mark public void m() {}"
                + " public static class S<V> {} public class I<V> {} }",
                "p/Mark", "package p; public @interface Mark {}"));
        run();
        String database = Files.readString(out.resolve("metadata/classes.json"));
        assertTrue(database, database.contains("\"java\":\"p.A\",\"typeParameters\":2"));
        assertTrue(database, database.contains("\"java\":\"p.A.S\",\"typeParameters\":1"));
        assertTrue("only usable raw", database.contains("\"java\":\"p.A.I\",\"typeParameters\":0"));
        assertEquals("class and field", 2, database.split("\"annotations\":\\[\"p/Mark\"]", -1).length - 1);
        assertTrue(Files.readString(out.resolve("metadata/methods.json")).contains("\"annotations\":[\"p/Mark\"]"));
    }

    @Test
    public void secondRunChangesNothingAndStaleFilesDisappear() throws IOException {
        Path a = jar("a.jar", "p/A", "package p; public class A {}");
        Path b = jar("b.jar", "q/B", "package q; public class B {}");
        config.compileClasspath.addAll(List.of(a, b));
        assertTrue(run().changedFiles > 0);
        assertEquals(0, run().changedFiles);
        config.compileClasspath.remove(b);
        run();
        assertFalse(Files.exists(out.resolve("include/nativebridge/external/q")));
        assertTrue(generated("external/p/A"));
    }

    @Test
    public void mappingsReachTheRuntimeAndChangeTheFingerprint() throws IOException {
        config.compileClasspath.add(jar("a.jar",
                "p/A", "package p; public class A { public int f; public void m(A a) {} }",
                "p/B", "package p; public class B extends A { public void m(A a) {} }"));
        run();
        String before = manifestLine("fingerprint=");
        assertEquals("mapping=identity", manifestLine("mapping="));

        config.mappingFile = folder.newFile().toPath();
        Files.writeString(config.mappingFile, "p/A x/a\n\tf f_1\n\tm (Lp/A;)V m_1\n");
        run();
        List<String> lines = Files.readAllLines(out.resolve("resources/META-INF/nativebridge/nativebridge/mappings.tsv"));
        assertTrue(lines.toString(), lines.contains("C\tp/A\tx/a"));
        assertTrue(lines.toString(), lines.contains("F\tp/A\tf\tI\tf_1"));
        assertTrue(lines.toString(), lines.contains("M\tp/A\tm\t(Lp/A;)V\tm_1"));
        assertTrue("an override has the name of the overridden method", lines.contains("M\tp/B\tm\t(Lp/A;)V\tm_1"));
        assertNotEquals(before, manifestLine("fingerprint="));
        assertEquals("mapping=mapped", manifestLine("mapping="));
    }

    private String manifestLine(String prefix) throws IOException {
        return Files.readAllLines(out.resolve("resources/META-INF/nativebridge/nativebridge/manifest.properties")).stream()
                .filter(l -> l.startsWith(prefix)).findFirst().orElseThrow();
    }

    @Test
    public void mappingFormatsAgree() throws IOException {
        String[] formats = {
            "p/A x/a\n\tf f_1\n\tm (Lp/A;I)V m_1\n",
            "tsrg2 left right\np/A x/a\n\tf I f_1\n\tm (Lp/A;I)V m_1\n\t\tstatic\n",
            "CL: p/A x/a\nFD: p/A/f x/a/f_1\nMD: p/A/m (Lp/A;I)V x/a/m_1 (Lx/a;I)V\n",
            "# comment\np.A -> x.a:\n    int f -> f_1\n    12:14:void m(p.A,int) -> m_1\n",
        };
        for (String text : formats) {
            Path file = folder.newFile().toPath();
            Files.writeString(file, text);
            Mappings m = Mappings.read(file);
            assertEquals(text, "x/a", m.classOrSame("p/A"));
            assertEquals(text, "f_1", m.field("p/A", "f"));
            assertEquals(text, "m_1", m.method("p/A", "m", "(Lp/A;I)V"));
        }
    }

    @Test
    public void jennyGetsOneAnnotationPerClassAndNothingItCannotHandle() throws IOException {
        config.jenny = true;
        config.compileClasspath.add(jar("a.jar",
                "p/A", "package p; public class A { public static class In {} }",
                "p/Quote", "package p; public class Quote { public static final String Q = \"\\\"\"; }",
                "p/Keyword", "package p; public class Keyword { public void union() {} }",
                "p/Same", "package p; public class Same { public static void f(Object o) {} public void f() {} }"));
        NativeBridgeGenerator.Report report = run();
        assertEquals(2, report.jennyClasses);
        assertEquals(report.warnings.toString(), 3, report.warnings.size());
        String source = Files.readString(out.resolve("jenny/dev/nativebridge/generated/GeneratedNativeProxies0.java"));
        assertEquals(source.split("@NativeProxyForClasses").length, source.split("final class ").length);
        assertTrue(source, source.contains("p.A.In.class"));
        assertFalse(source, source.contains("Quote") || source.contains("Keyword") || source.contains("Same"));
    }

    @Test
    public void jdkClassesAreTyped() throws IOException {
        config.includeJdk = true;
        config.compileClasspath.add(jar("a.jar", "p/A", "package p; public class A { public java.util.List<A> all() { return null; } }"));
        run();
        assertTrue(declaration("external/p/A").contains("::nativebridge::java::util::List<::nativebridge::external::p::A> all() const;"));
        assertTrue(generated("java/util/List"));
    }

    @Test
    public void headersReachReturnedTypesUpToTheLimit() throws IOException {
        config.includeJdk = true;
        config.maxIncludes = 2;
        config.compileClasspath.add(jar("a.jar",
                "p/A", "package p; public class A { public B b() { return null; } public C c() { return null; } }",
                "p/B", "package p; public class B { public java.util.List<C> all() { return null; } }",
                "p/C", "package p; public class C {}"));
        run();
        String header = Files.readString(out.resolve("include/nativebridge/external/p/A.hpp"));
        assertTrue(header, header.contains("impl/external/p/B.hpp") && header.contains("impl/java/util/List.hpp"));
        assertFalse(header, header.contains("impl/external/p/C.hpp"));
    }

    // ------------------------------------------------------------------ Rust

    private String rust(String path) throws IOException {
        return Files.readString(out.resolve("nativebridge/src/generated/" + path + ".rs"));
    }

    @Test
    public void rustGetsTheSameApiInItsOwnStyle() throws IOException {
        config.compileClasspath.add(jar("a.jar",
                "net/minecraft/A", "package net.minecraft; public class A extends Base<B> { public static final int MAX_SIZE = 3; public static final A ONE = null; public B b; "
                        + "public A(int i) {} public void sendMessage(String text) {} public void sendMessage(String text, boolean loud) {} "
                        + "@Nullable public B findIt() { return null; } "
                        + "public void match(int type) {} public A clone() { return this; } void hidden() {} }",
                "net/minecraft/Base", "package net.minecraft; public class Base<T> { public T value() { return null; } public static class In {} }",
                "net/minecraft/B", "package net.minecraft; public interface B { enum E { X } }",
                "net/minecraft/Nullable", "package net.minecraft; @interface Nullable {}"));
        config.language = GeneratorConfig.Language.RUST;
        run();
        String a = rust("minecraft/A");
        for (String part : List.of(
                "pub const MAX_SIZE: i32 = 3;",
                "pub fn max_size() -> crate::NativeResult<i32>",
                "pub fn one() -> crate::NativeResult<crate::rt::Option<crate::minecraft::A>>",
                "pub fn new(arg0: i32) -> crate::NativeResult<Self>",
                "pub fn send_message(&self, arg0: impl crate::Arg<crate::JavaString>) -> crate::NativeResult<()>",
                "pub fn send_message_string_bool(&self, arg0: impl crate::Arg<crate::JavaString>, arg1: bool)",
                "pub fn r#match(&self, arg0: i32)",
                "pub fn find_it(&self) -> crate::NativeResult<crate::rt::Option<crate::minecraft::B>>",
                "pub fn java_clone(&self)",
                "pub fn b(&self) -> crate::NativeResult<crate::rt::Option<crate::minecraft::B>>",
                "pub fn get_b(&self) -> crate::NativeResult<crate::minecraft::B>",
                "pub fn set_b(&self, value: impl crate::NullableArg<crate::minecraft::B>)",
                "crate::Is<crate::minecraft::Base<")) {
            assertTrue(part + " not in " + a, a.contains(part));
        }
        assertFalse(a, a.contains("hidden"));
        assertTrue(rust("minecraft/mod").contains("B_E"));
        String types = Files.readString(out.resolve("metadata/types.tsv"));
        assertTrue(types, types.contains("minecraft::Base_In\tnet.minecraft.Base.In\tnet/minecraft/Base$In\t0\n"));
        assertTrue(types, types.contains("minecraft::Base\tnet.minecraft.Base\tnet/minecraft/Base\t1\n"));
        assertTrue(Files.exists(out.resolve("nativebridge/Cargo.toml")) && Files.exists(out.resolve("nativebridge-macros/src/lib.rs")));
        assertFalse(generated("minecraft/A"));
    }

    private String rustOf(String... sources) throws IOException {
        config.compileClasspath.clear();
        config.compileClasspath.add(jar("a.jar", sources));
        config.language = GeneratorConfig.Language.RUST;
        run();
        return rust("external/" + sources[0]);
    }

    private static void assertHas(String text, String... parts) {
        for (String part : parts) {
            assertTrue(part + " not in " + text, text.contains(part));
        }
    }

    private static void assertHasNot(String text, String... parts) {
        for (String part : parts) {
            assertFalse(part + " in " + text, text.contains(part));
        }
    }

    @Test
    public void fieldsBecomeGettersAndSetters() throws IOException {
        String a = rustOf("p/A", "package p; public class A { public int playerName; public char letter; public String text; public int[] ids; "
                + "public final int id = Integer.parseInt(\"1\"); public static long count; public static final int START = Integer.parseInt(\"1\"); "
                + "public boolean isRemoved; public int type; int packagePrivate; private int secret; protected int guarded; "
                + "public class In { } }");
        assertHas(a, "pub fn player_name(&self) -> crate::NativeResult<i32>", "pub fn set_player_name(&self, value: i32) -> crate::NativeResult<()>",
                "#[doc(alias = \"playerName\")]",
                "pub fn letter(&self) -> crate::NativeResult<crate::JavaChar>",
                "pub fn text(&self) -> crate::NativeResult<crate::rt::Option<::std::string::String>>",
                "pub fn set_text(&self, value: impl crate::NullableText)",
                "pub fn ids(&self) -> crate::NativeResult<crate::rt::Option<crate::JavaArray<i32>>>",
                "pub fn id(&self)", "pub fn count() -> crate::NativeResult<i64>", "pub fn set_count(value: i64)", "pub fn start()",
                "pub fn is_removed(&self)", "pub fn set_is_removed(&self", "pub fn r#type(&self)", "pub fn set_type(&self");
        assertHasNot(a, "set_id(", "set_start(", "package_private", "secret", "guarded");

        config.protectedMembers = true;
        assertHas(rustOf("p/A", "package p; public class A { protected int guarded; }"), "pub fn guarded(&self)", "pub fn set_guarded(&self");
    }

    @Test
    public void compilerMadeFieldsAreOnlyThereOnRequest() throws IOException {
        String[] source = {"p/A_In", "package p; public class A_In { public class X { public int size() { return A_In.this.hashCode(); } } }"};
        config.packagePrivateMembers = true;
        rustOf(source);
        assertHasNot(rust("external/p/A_In_X"), "this$0");
        config.syntheticFields = true;
        rustOf(source);
        String in = rust("external/p/A_In_X");
        assertHas(in, "\"this$0\"", "-> crate::NativeResult<crate::external::p::A_In>");
        assertHasNot(in, "Sets `this$0`");
    }

    @Test
    public void methodsKeepTheirNameIfAFieldHasTheSame() throws IOException {
        String a = rustOf("p/A", "package p; public class A { public int value; public int value() { return 1; } "
                + "public int size; public void setSize(int s) {} public int maxValue; public static int MAX_VALUE; }");
        assertHas(a, "C.call(self, ", "pub fn value(&self)", "pub fn field_value(&self) -> crate::NativeResult<i32>", "pub fn set_value(&self, value: i32)",
                "pub fn set_size(&self, arg0: i32)", "pub fn set_field_size(&self, value: i32)");
        // Two fields with the same name in Rust: one of them has to differ, whichever.
        List<String> names = a.lines().filter(l -> l.contains("pub fn ") && l.contains("max_value") && !l.contains("get_") && !l.contains("set_"))
                .map(l -> l.replaceAll(".*pub fn (\\w+).*", "$1")).collect(Collectors.toList());
        assertEquals(names.toString(), 2, names.stream().distinct().count());
        assertEquals(names.toString(), 2, names.size());
    }

    @Test
    public void hiddenFieldsAreNamedAfterTheirClass() throws IOException {
        String a = rustOf("p/Child", "package p; public class Child extends Parent { public int value; public static int count; }",
                "p/Parent", "package p; public class Parent extends Root { public String value; public static int count; public int only; }",
                "p/Root", "package p; class Root { public long value; public final long top = System.nanoTime(); }");
        assertHas(a, "Class::new(\"p/Parent\")", "pub fn value(&self) -> crate::NativeResult<i32>",
                "pub fn parent_value(&self) -> crate::NativeResult<crate::rt::Option<::std::string::String>>", "pub fn set_parent_value(&self",
                "pub fn parent_count() -> crate::NativeResult<i32>", "pub fn set_parent_count(");
        assertHasNot(a, "only");
        // Root is not public and not generated.
        assertHas(rust("external/p/Parent"), "pub fn root_value(&self) -> crate::NativeResult<i64>", "pub fn top(&self)");
        assertHasNot(rust("external/p/Parent"), "set_top");
    }

    @Test
    public void nullabilityOfFields() throws IOException {
        String[] sources = {"p/A", "package p; import q.*; public class A { @NotNull public String a; @Nullable public String b; public String c; "
                + "public static final A D = new A(); public static final A E = make(); static A make() { return null; } "
                + "@Nullable public static final A F = new A(); public String g; }",
                "p/Marked", "package p; import q.*; @NullMarked public class Marked<T> { public String a; @Nullable public String b; public T c; public static class In { public String d; } }",
                "p/Color", "package p; public enum Color { RED }",
                "q/NotNull", "package q; public @interface NotNull {}", "q/Nullable", "package q; public @interface Nullable {}",
                "q/NullMarked", "package q; public @interface NullMarked {}"};
        config.nonNullFields.add("p.A#g");
        String a = rustOf(sources);
        String text = "::std::string::String", self = "crate::external::p::A";
        assertHas(a, "pub fn a(&self) -> crate::NativeResult<" + text + ">", "pub fn set_a(&self, value: impl crate::Arg<crate::JavaString> + crate::Present)",
                "pub fn b(&self) -> crate::NativeResult<crate::rt::Option<", "pub fn c(&self) -> crate::NativeResult<crate::rt::Option<",
                "pub fn d() -> crate::NativeResult<" + self + ">", "pub fn e() -> crate::NativeResult<crate::rt::Option<" + self,
                "pub fn f() -> crate::NativeResult<crate::rt::Option<" + self, "pub fn g(&self) -> crate::NativeResult<" + text + ">");
        assertHas(rust("external/p/Marked"), "pub fn a(&self) -> crate::NativeResult<" + text, "pub fn b(&self) -> crate::NativeResult<crate::rt::Option<",
                "pub fn c(&self) -> crate::NativeResult<crate::rt::Option<T>>");
        assertHas(rust("external/p/Marked_In"), "pub fn d(&self) -> crate::NativeResult<" + text);
        assertHas(rust("external/p/Color"), "pub fn red() -> crate::NativeResult<crate::external::p::Color>");

        config.nullableFields.add("p.A#*");
        assertHas(rustOf(sources), "pub fn a(&self) -> crate::NativeResult<crate::rt::Option<", "pub fn g(&self) -> crate::NativeResult<crate::rt::Option<");
    }

    @Test
    public void chosenFieldNames() throws IOException {
        String[] source = {"p/A", "package p; public class A { public int value; public int other() { return 1; } }"};
        config.rustFieldNames.put("p.A#value", "raw");
        config.rustFieldNames.put("p.A#typo", "x");
        config.compileClasspath.add(jar("a.jar", source));
        config.language = GeneratorConfig.Language.RUST;
        assertEquals(List.of("p.A#typo"), run().unknownFieldNames);
        assertHas(rust("external/p/A"), "pub fn raw(&self)", "pub fn set_raw(&self", "#[doc(alias = \"value\")]");
        for (String bad : List.of("other", "1x", "a b", "")) {
            config.rustFieldNames.put("p.A#value", bad);
            String message = "";
            try {
                run();
            } catch (IllegalArgumentException | IllegalStateException e) {
                message = String.valueOf(e.getMessage());
            }
            assertHas(message, "p.A#value");
        }
    }

    @Test
    public void fieldsWithTheSameNameAreMappedByDescriptor() throws IOException {
        Path file = folder.newFile("m.tsrg").toPath();
        Files.writeString(file, "tsrg2 left right\np/A x/a\n\tvalue I f_1_\n\tvalue J f_2_\n\tother f_3_\n");
        Mappings mappings = Mappings.read(file);
        assertEquals("f_1_", mappings.field("p/A", "value", "I"));
        assertEquals("f_2_", mappings.field("p/A", "value", "J"));
        assertEquals("not the one of another type", null, mappings.field("p/A", "value", "Z"));
        assertEquals("no descriptor in the file", "f_3_", mappings.field("p/A", "other", "Z"));
    }

    @Test
    public void metadataOfFields() throws IOException {
        config.compileClasspath.add(jar("a.jar", "p/A", "package p; public class A { public volatile int v; public transient String t; public final int f = 1; }"));
        run();
        String classes = Files.readString(out.resolve("metadata/classes.json"));
        assertHas(classes, "\"volatile\":true", "\"transient\":true", "\"final\":true", "\"nullability\":\"unknown\"");
        assertHasNot(classes, "\"synthetic\":true");
    }

    @Test
    public void bothLanguagesFitTheSameManifest() throws IOException {
        config.compileClasspath.add(jar("a.jar", "p/A", "package p; public class A { public void m() {} }"));
        run();
        String fingerprint = manifestLine("fingerprint=").substring("fingerprint=".length());
        config.language = GeneratorConfig.Language.RUST;
        out = folder.getRoot().toPath().resolve("rust");
        config.outputDirectory = out;
        run();
        assertTrue(fingerprint, rust("mod").contains('"' + fingerprint + '"'));
        assertEquals("nothing to compile again", 0, run().changedFiles);
    }
}
