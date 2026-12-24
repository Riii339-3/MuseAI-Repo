//! Picks the generated classes that the project uses.
//!
//! Compiling all of Minecraft takes minutes and gigabytes, although a mod uses a few hundred classes. Which
//! ones can be read from its source: a class or method that is used without its name appearing somewhere is
//! reached through one whose name does. Editors get to see everything, see `mod generated` in lib.rs.

use std::collections::HashSet;
use std::fmt::Write;
use std::path::{Path, PathBuf};
use std::{env, fs, io};

/// Written by the Gradle plugin: one folder with Rust code per line, or "*" to compile everything.
const SOURCES: &str = "../../nativebridge-rust-local/sources.txt";
const INDEX: &str = "index.tsv";

fn main() -> io::Result<()> {
    println!("cargo:rustc-check-cfg=cfg(nativebridge_everything, rust_analyzer)");
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed={INDEX}");
    println!("cargo:rerun-if-changed={SOURCES}");
    println!("cargo:rerun-if-env-changed=NATIVEBRIDGE_EVERYTHING");
    println!("cargo:rerun-if-env-changed=RUSTC_WRAPPER");

    // JetBrains IDEs run build scripts with a wrapper of their own that compiles nothing, just to learn the cfgs.
    let ide = env::var_os("RUSTC_WRAPPER").is_some_and(|w| Path::new(&w).file_name().is_some_and(|n| n.to_string_lossy().contains("intellij")));
    let sources = fs::read_to_string(SOURCES).unwrap_or_else(|_| "*".into());
    if ide || env::var_os("NATIVEBRIDGE_EVERYTHING").is_some() || sources.trim() == "*" || !Path::new(INDEX).is_file() {
        println!("cargo:rustc-cfg=nativebridge_everything");
        return Ok(());
    }

    let mut words = HashSet::new();
    for folder in sources.lines().filter(|l| !l.is_empty()) {
        println!("cargo:rerun-if-changed={folder}");
        collect_words(Path::new(folder), &mut words)?;
    }
    let index = fs::read_to_string(INDEX)?;
    let out = PathBuf::from(env::var_os("OUT_DIR").expect("set by Cargo")).join("generated.rs");
    let text = Index::parse(&index).select(&words)?;
    if fs::read_to_string(&out).ok().as_deref() != Some(&text) {
        fs::write(out, text)?;
    }
    Ok(())
}

/// Everything that looks like an identifier. Names in comments and strings do no harm.
fn collect_words(path: &Path, words: &mut HashSet<String>) -> io::Result<()> {
    if path.is_dir() {
        for entry in fs::read_dir(path)? {
            collect_words(&entry?.path(), words)?;
        }
    } else if path.extension().is_some_and(|e| e == "rs") {
        let text = String::from_utf8_lossy(&fs::read(path)?).into_owned();
        words.extend(text.split(|c: char| !c.is_alphanumeric() && c != '_').filter(|w| !w.is_empty()).map(str::to_owned));
    }
    Ok(())
}

#[derive(Default)]
struct Index<'a> {
    fingerprint: &'a str,
    /// For the hand written types: class it depends on, code.
    built_in: Vec<(usize, &'a str)>,
    classes: Vec<Class<'a>>,
}

struct Class<'a> {
    module: &'a str,
    name: &'a str,
    file: &'a str,
    /// Superclasses and what iterating yields.
    required: Vec<usize>,
    members: Vec<Member<'a>>,
    /// Line, and the class that must be there for it.
    lines: Vec<(usize, usize)>,
}

struct Member<'a> {
    name: &'a str,
    first: usize,
    last: usize,
    mentions: Vec<usize>,
}

impl<'a> Index<'a> {
    fn parse(text: &'a str) -> Index<'a> {
        let number = |s: &str| s.parse::<usize>().expect("malformed index.tsv, run generateNativeBridge again");
        let numbers = |s: &str| s.split_ascii_whitespace().map(number).collect::<Vec<usize>>();
        let mut out = Index::default();
        for line in text.lines() {
            let fields: Vec<&str> = line.split('\t').collect();
            match (fields.as_slice(), out.classes.last_mut()) {
                (["F", fingerprint], _) => out.fingerprint = fingerprint,
                (["B", class, code], _) => out.built_in.push((number(class), code)),
                (["C", module, name, file, required], _) => {
                    out.classes.push(Class { module, name, file, required: numbers(required), members: Vec::new(), lines: Vec::new() })
                }
                (["M", name, first, last, mentions], Some(c)) => {
                    c.members.push(Member { name, first: number(first), last: number(last), mentions: numbers(mentions) })
                }
                (["I", line, class], Some(c)) => c.lines.push((number(line), number(class))),
                _ => panic!("malformed index.tsv, run generateNativeBridge again: {line}"),
            }
        }
        out
    }

    fn select(&self, words: &HashSet<String>) -> io::Result<String> {
        let mut selected = vec![false; self.classes.len()];
        let mut queue: Vec<usize> = (0..self.classes.len()).filter(|i| words.contains(self.classes[*i].name)).collect();
        while let Some(i) = queue.pop() {
            if !std::mem::replace(&mut selected[i], true) {
                let c = &self.classes[i];
                queue.extend(&c.required);
                queue.extend(c.members.iter().filter(|m| words.contains(m.name)).flat_map(|m| &m.mentions));
            }
        }

        let mut classes: Vec<(usize, &Class)> = self.classes.iter().enumerate().filter(|(i, _)| selected[*i]).collect();
        classes.sort_by_key(|(_, c)| c.module.split("::").collect::<Vec<_>>());
        let mut out = format!("pub(crate) const FINGERPRINT: &str = \"{}\";\n", self.fingerprint);
        for (_, code) in self.built_in.iter().filter(|(i, _)| selected[*i]) {
            out += code;
            out.push('\n');
        }
        let mut open: Vec<&str> = Vec::new();
        for (i, c) in classes {
            let module: Vec<&str> = c.module.split("::").collect();
            let common = open.iter().zip(&module).take_while(|(a, b)| a == b).count();
            out += &"}\n".repeat(open.len() - common);
            for m in &module[common..] {
                let _ = writeln!(out, "pub mod {m} {{");
            }
            open = module;
            let _ = writeln!(out, "pub use class_{i}::{};\nmod class_{i} {{", c.name);
            // The index stays the same if only the content of a line changes, such as the type of a field.
            println!("cargo:rerun-if-changed=src/generated/{}", c.file);
            let text = fs::read_to_string(Path::new("src/generated").join(c.file))?;
            let mut skip = HashSet::new();
            for m in c.members.iter().filter(|m| !words.contains(m.name)) {
                skip.extend(m.first..=m.last);
            }
            skip.extend(c.lines.iter().filter(|(_, needed)| !selected[*needed]).map(|(line, _)| *line));
            for (_, line) in text.lines().enumerate().filter(|(n, _)| !skip.contains(&(n + 1))) {
                out += line;
                out.push('\n');
            }
            out += "}\n";
        }
        out += &"}\n".repeat(open.len());
        Ok(out)
    }
}
