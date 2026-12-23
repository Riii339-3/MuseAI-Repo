//! Runs the program on small crates.

use std::path::PathBuf;
use std::process::Command;
use std::{env, fs, process};

const TYPES: &str = "\
minecraft::server::MinecraftServer\tnet.minecraft.server.MinecraftServer\tnet/minecraft/server/MinecraftServer\t0
minecraft::server::level::ServerPlayer\tnet.minecraft.server.level.ServerPlayer\tnet/minecraft/server/level/ServerPlayer\t0
java::util::List\tjava.util.List\tjava/util/List\t1
java::util::Map_Entry\tjava.util.Map.Entry\tjava/util/Map$Entry\t2
";

/// The output, or the problems.
fn scan(name: &str, files: &[(&str, &str)]) -> Result<String, String> {
    let folder: PathBuf = env::temp_dir().join(format!("nativebridge-scan-{}-{name}", process::id()));
    let write = |path: &str, text: &str| {
        let file = folder.join(path);
        fs::create_dir_all(file.parent().unwrap()).unwrap();
        fs::write(file, text).unwrap();
    };
    files.iter().for_each(|(path, text)| write(path, text));
    write("types.tsv", TYPES);
    write("cfgs", "unix\ntarget_os=\"linux\"\nfeature=\"extra\"");
    let path = |p: &str| folder.join(p).to_str().unwrap().to_owned();
    let result = Command::new(env!("CARGO_BIN_EXE_nativebridge-scan"))
        .args(["--crate", &path("src/lib.rs"), "--cfgs", &path("cfgs"), "--types", &path("types.tsv")])
        .args(["--base", &path(""), "--output", &path("out.json")])
        .output()
        .unwrap();
    let text = fs::read_to_string(folder.join("out.json"));
    fs::remove_dir_all(&folder).unwrap();
    if result.status.success() {
        Ok(text.unwrap())
    } else {
        Err(String::from_utf8(result.stderr).unwrap())
    }
}

/// The problems of one class with these functions.
fn problems(functions: &str) -> String {
    let source = format!(
        "use nativebridge::prelude::*;\nuse nativebridge::minecraft::server::level::ServerPlayer;\n\
         #[native_class(java = \"a.B\")]\npub struct B;\n#[native_methods]\nimpl B {{\n{functions}\n}}\n"
    );
    let name = functions.chars().filter(char::is_ascii_alphanumeric).take(60).collect::<String>();
    scan(&name, &[("src/lib.rs", &source)]).expect_err("accepted")
}

#[test]
fn follows_modules_imports_and_cfg() {
    let json = scan(
        "modules",
        &[
            ("src/lib.rs", "mod game;\n#[cfg(windows)]\nmod missing;\nnativebridge::library!();\n"),
            (
                "src/game/mod.rs",
                "mod inner;\npub use nativebridge::minecraft::server as mc;\n\
                 pub type Players<T> = nativebridge::java::util::List<T>;\n",
            ),
            (
                "src/game/inner.rs",
                r#"
                use super::*;
                use nativebridge::{java::util::Map_Entry, prelude::*};
                /// Says "hi".
                #[native_class(java = "com.example.Natives")]
                pub struct Natives;
                #[native_methods]
                impl Natives {
                    #[native_static]
                    pub fn count_players(server: &mc::MinecraftServer, r#type: Option<&str>) -> NativeResult<i32> { todo!() }
                    #[native_static(name = "all", access = "package")]
                    fn list(p: Players<mc::level::ServerPlayer>) -> Vec<Vec<u16>> { todo!() }
                    #[native_static]
                    fn entry(e: Map_Entry<JavaString, JavaObject>) -> Option<JavaArray<f64>> { todo!() }
                    #[cfg(not(target_os = "linux"))]
                    #[native_static]
                    fn elsewhere(x: Unknown) {}
                    #[cfg(all(unix, feature = "extra"))]
                    #[native_static]
                    fn here() {}
                    fn rust_only(x: Unknown) {}
                }
                "#,
            ),
        ],
    )
    .unwrap();
    for part in [
        r#""java":"com.example.Natives""#,
        r#""header":"src/game/inner.rs""#,
        r#""doc":["Says \"hi\"."]"#,
        r#""java":"countPlayers""#,
        r#""parameterNames":["server","type"]"#,
        r#""descriptor":"Lnet/minecraft/server/MinecraftServer;""#,
        r#""java":"all","cpp":"list","access":"package""#,
        r#""java":"java.util.List<net.minecraft.server.level.ServerPlayer>""#,
        r#""descriptor":"[[C""#,
        r#""java":"java.util.Map.Entry<String, ?>""#,
        r#""descriptor":"Ljava/util/Map$Entry;""#,
        r#""descriptor":"[D""#,
        r#""java":"here""#,
    ] {
        assert!(json.contains(part), "{part} not in {json}");
    }
    assert!(!json.contains("elsewhere") && !json.contains("rustOnly"), "{json}");
}

#[test]
fn a_crate_without_native_classes_is_fine() {
    assert_eq!(scan("empty", &[("src/lib.rs", "nativebridge::library!();")]).unwrap().split_whitespace().collect::<String>(), "[]");
}

#[test]
fn problems_have_a_place_and_a_reason() {
    let unknown = problems("#[native_static] fn f(x: u32) {}");
    assert!(unknown.contains("lib.rs:7:") && unknown.contains("parameter x of f"), "{unknown}");
    assert!(problems("#[native_static] fn f() -> ServerPlayerr { todo!() }").contains("return type of f"));
    assert!(problems("#[native_static] fn a_b() {}\n#[native_static(name = \"aB\")] fn c() {}").contains("lib.rs:8:"));
    assert!(problems("#[native_static] fn get_class() {}").contains("getClass()"));
    assert!(problems("#[native_method] fn f(&self) {}").contains("needs a #[native_constructor]"));
    assert!(problems("#[native_constructor] fn new() -> B { B }\n#[native_method] fn close(&self) {}").contains("close()"));
    assert!(problems("fn f() {}").contains("nothing for Java"));
    assert!(problems("#[native_static] fn f() -> B { B }").contains("return type of f"));
}

#[test]
fn a_class_needs_functions_and_a_name_of_its_own() {
    let source = "use nativebridge::prelude::*;\n#[native_class(java = \"a.B\")]\nstruct B;\n#[native_class(java = \"a.B\")]\nstruct C;\n";
    let found = scan("classes", &[("src/lib.rs", source)]).unwrap_err();
    assert!(found.contains("more than one native class a.B") && found.contains("add an impl block"), "{found}");
    let broken = scan("syntax", &[("src/lib.rs", "fn f( {}")]).unwrap_err();
    assert!(broken.contains("lib.rs:1:"), "{broken}");
}
