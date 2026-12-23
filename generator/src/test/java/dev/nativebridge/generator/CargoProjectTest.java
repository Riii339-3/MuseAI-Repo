package dev.nativebridge.generator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The output of Cargo, reduced to what is read. */
public class CargoProjectTest {
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private Path root;
    private Path bindings;

    @Before
    public void folders() throws IOException {
        root = folder.getRoot().toPath().toRealPath();
        bindings = root.resolve("build/nativebridge");
        Files.createDirectories(bindings);
        Files.createFile(bindings.resolve("Cargo.toml"));
    }

    private String json(Path path) {
        return path.toString().replace("\\", "\\\\");
    }

    private String pkg(String name, String folder, String type, boolean local) {
        Path at = root.resolve(folder);
        return "{\"id\":\"" + name + "\",\"name\":\"" + name + "\",\"source\":" + (local ? "null" : "\"registry\"") + ",\"manifest_path\":\"" + json(at.resolve("Cargo.toml"))
                + "\",\"targets\":[{\"crate_types\":[\"" + type + "\"],\"src_path\":\"" + json(at.resolve("src/lib.rs"))
                + "\"},{\"crate_types\":[\"bin\"],\"src_path\":\"" + json(at.resolve("build.rs")) + "\"}]}";
    }

    private static String node(String name, String... dependencies) {
        String all = dependencies.length == 0 ? "" : "\"" + String.join("\",\"", dependencies) + "\"";
        return "{\"id\":\"" + name + "\",\"features\":[\"" + name + "-feature\"],\"dependencies\":[" + all + "]}";
    }

    private String metadata(String main, String mainType, String... mainDependencies) {
        return "{\"packages\":[" + String.join(",", pkg("mod", "mod", mainType, true), pkg("helper", "helper", "lib", true), pkg("unused", "unused", "lib", true),
                pkg("syn", "registry/syn", "lib", false), pkg("nativebridge", "build/nativebridge", "lib", true))
                + "],\"workspace_members\":[\"mod\",\"helper\",\"unused\"],\"resolve\":{\"root\":" + main + ",\"nodes\":["
                + String.join(",", node("mod", mainDependencies), node("helper", "nativebridge", "syn"), node("unused"), node("syn"), node("nativebridge")) + "]}}";
    }

    @Test
    public void findsTheLibraryAndItsLocalSources() throws IOException {
        for (String main : List.of("null", "\"mod\"")) {
            CargoProject project = CargoProject.read(metadata(main, "cdylib", "helper"), null, bindings);
            assertEquals("mod", project.packageName);
            assertEquals(root.resolve("mod/src/lib.rs"), project.crateRoot);
            assertEquals(List.of(root.resolve("helper/src"), root.resolve("mod/src")), project.sourceFolders);
            assertEquals(List.of("mod-feature"), project.features);
        }
    }

    private String problem(String metadata, String wanted) throws IOException {
        try {
            CargoProject.read(metadata, wanted, bindings);
        } catch (NativeApiException e) {
            return e.getMessage();
        }
        fail("accepted");
        return null;
    }

    @Test
    public void explainsWhatIsMissing() throws IOException {
        String noLibrary = problem(metadata("\"mod\"", "lib", "helper"), null);
        assertTrue(noLibrary, noLibrary.contains("crate-type = [\"cdylib\"]"));
        String noBindings = problem(metadata("\"mod\"", "cdylib"), null);
        assertTrue(noBindings, noBindings.contains("nativebridge = { path = \"../build/nativebridge\" }"));
        String unknown = problem(metadata("null", "cdylib", "helper"), "other");
        assertTrue(unknown, unknown.contains("no package 'other'"));
    }

    @Test
    public void findsWhatCargoBuilt() throws IOException {
        Path source = root.resolve("mod/src/lib.rs");
        String message = "{\"reason\":\"compiler-artifact\",\"target\":{\"crate_types\":[\"cdylib\"],\"src_path\":\"" + json(source)
                + "\"},\"filenames\":[\"/t/mod.dll.lib\",\"/t/mod.dll\",\"/t/mod.pdb\"]}\n{\"reason\":\"build-finished\",\"success\":true}\n";
        assertEquals(Path.of("/t/mod.dll"), CargoProject.builtLibrary(message, source));
        assertNull(CargoProject.builtLibrary(message, root.resolve("other/src/lib.rs")));
    }

    @Test
    public void namesOfPlatformsAndFiles() {
        assertEquals("windows-x86_64", CargoProject.platform("x86_64-pc-windows-msvc"));
        assertEquals("linux-aarch64", CargoProject.platform("aarch64-unknown-linux-gnu"));
        assertEquals("macos-aarch64", CargoProject.platform("aarch64-apple-darwin"));
        assertEquals("a.dll", CargoProject.libraryFile("a", "x86_64-pc-windows-msvc"));
        assertEquals("liba.dylib", CargoProject.libraryFile("a", "x86_64-apple-darwin"));
        assertEquals("liba.so", CargoProject.libraryFile("a", "x86_64-unknown-linux-gnu"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void platformsWithoutJavaAreRejected() {
        CargoProject.platform("wasm32-unknown-unknown");
    }

    @Test
    public void registrationListsWhatJavaExpects() throws IOException {
        Path scan = root.resolve("scan.json");
        String nothing = "{\"cpp\":\"\",\"java\":\"void\",\"descriptor\":\"V\",\"jni\":\"\"}";
        String number = "{\"cpp\":\"\",\"java\":\"int\",\"descriptor\":\"I\",\"jni\":\"\"}";
        String rest = "\"access\":\"public\",\"doc\":[],\"parameterNames\":[\"a\"],\"parameters\":[" + number + "],\"return\":" + nothing + "}";
        Files.writeString(scan, "[{\"java\":\"p.C\",\"cpp\":\"C\",\"access\":\"public\",\"header\":\"src/lib.rs\",\"symbol\":\"sym\",\"doc\":[],\"methods\":["
                + "{\"kind\":\"CONSTRUCTOR\",\"java\":\"<init>\",\"cpp\":\"new\"," + rest + ",{\"kind\":\"METHOD\",\"java\":\"m\",\"cpp\":\"m\"," + rest + "]}]");
        NativeApiGenerator.rustDeclarations(scan, root.resolve("java"));
        String java = Files.readString(root.resolve("java/java/p/C.java"));
        assertTrue(java, java.contains("public C(int a)") && java.contains("public native void m(int a);") && java.contains("the Rust object"));
        NativeApiGenerator.rustRegistration(root.resolve("java/metadata/natives.json"), root.resolve("registration"));
        String rust = Files.readString(root.resolve("registration/registration.rs"));
        for (String part : List.of("fn sym(", "class: \"p/C\"", "(\"nativeCreate\", \"(I)J\")", "(\"m\", \"(I)V\")", "(\"nativeDestroy\", \"(J)V\")")) {
            assertTrue(part + " not in " + rust, rust.contains(part));
        }
    }
}
