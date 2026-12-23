//! Lists the functions of a crate that Java can call, for the Gradle plugin.
//!
//! Works on the source alone: the Java classes made from the result are needed before the crate can be
//! built. Whether the types were understood correctly is checked when the library is loaded.

mod crate_tree;
mod resolve;

use crate_tree::Crate;
use nativebridge_syntax::{functions, Kind, NativeFn};
use resolve::{Bindings, JavaType, Resolver};
use std::collections::{HashMap, HashSet};
use std::fmt::Write;
use std::path::PathBuf;
use std::{env, fs, process};

fn main() {
    match run() {
        Ok(()) => {}
        Err(problems) => {
            problems.iter().for_each(|p| eprintln!("{p}"));
            process::exit(1);
        }
    }
}

fn run() -> Result<(), Vec<String>> {
    let mut options: HashMap<String, String> = HashMap::new();
    let mut arguments = env::args().skip(1);
    while let (Some(name), Some(value)) = (arguments.next(), arguments.next()) {
        options.insert(name.trim_start_matches("--").to_owned(), value);
    }
    let option = |name: &str| options.get(name).cloned().ok_or_else(|| vec![format!("--{name} is missing")]);
    let read = |path: &str| fs::read_to_string(path).map_err(|e| vec![format!("{path}: {e}")]);

    let cfgs: HashSet<String> = read(&option("cfgs")?)?.lines().map(str::to_owned).collect();
    let bindings = Bindings::parse(&read(&option("types")?)?);
    let krate = Crate::read(&PathBuf::from(option("crate")?), cfgs)?;
    let json = Scan { krate: &krate, resolver: Resolver::new(&krate, &bindings), problems: Vec::new() }.run(&option("base")?)?;
    fs::write(option("output")?, json).map_err(|e| vec![e.to_string()])
}

/// Methods every Java class has.
const TAKEN: [&str; 6] = ["getClass()", "notify()", "notifyAll()", "wait()", "wait(J)", "wait(JI)"];

struct Scan<'a> {
    krate: &'a Crate,
    resolver: Resolver<'a>,
    problems: Vec<String>,
}

impl Scan<'_> {
    fn run(mut self, base: &str) -> Result<String, Vec<String>> {
        let mut implementations: HashMap<usize, (usize, Vec<NativeFn>)> = HashMap::new();
        for (i, (module, block)) in self.krate.implementations.iter().enumerate() {
            let class = self.resolver.native_class(&block.self_ty, *module);
            match (class, functions(block)) {
                (Some(class), Ok(functions)) => {
                    if implementations.insert(class, (i, functions)).is_some() {
                        self.problem(
                            *module,
                            &block.self_ty,
                            "a class has one impl block with #[native_methods]; other impl blocks are for Rust only",
                        );
                    }
                }
                (None, _) => self.problem(*module, &block.self_ty, "this type has no #[native_class]"),
                (_, Err(errors)) => {
                    for e in errors {
                        self.problems.push(self.krate.locate(*module, e.span(), &e.to_string()));
                    }
                }
            }
        }
        // Which classes have instances decides what their types mean.
        for (class, (_, functions)) in &implementations {
            if functions.iter().any(|f| f.kind == Kind::Constructor) {
                self.resolver.instances.insert(*class);
            }
        }

        let mut names = HashSet::new();
        let mut lines = Vec::new();
        for (i, class) in self.krate.classes.iter().enumerate() {
            if !names.insert(&class.options.java) {
                self.problem(class.module, &class.name, &format!("there is more than one native class {}", class.options.java));
            }
            let Some((block, functions)) = implementations.get(&i) else {
                self.problem(class.module, &class.name, "add an impl block with #[native_methods]");
                continue;
            };
            let module = self.krate.implementations[*block].0;
            let instances = self.resolver.instances.contains(&i);
            let mut signatures = HashSet::new();
            let mut methods = Vec::new();
            for f in functions {
                let mut parameters = Vec::new();
                for (name, p) in &f.parameters {
                    match self.resolver.parameter(p, module) {
                        Ok(t) => parameters.push(t),
                        Err(e) => {
                            let ty = p.ty();
                            self.problem(module, ty, &format!("parameter {name} of {}: {e}", f.rust));
                        }
                    }
                }
                let result = match (&f.output, f.kind) {
                    (None, _) | (_, Kind::Constructor) => JavaType::void(),
                    (Some(t), _) => self.resolver.output(t, module).unwrap_or_else(|e| {
                        self.problem(module, t, &format!("return type of {}: {e}", f.rust));
                        JavaType::void()
                    }),
                };
                let java = if f.kind == Kind::Constructor { "<init>" } else { &f.java };
                let key = format!("{java}({})", parameters.iter().map(|p| p.descriptor.as_str()).collect::<String>());
                if TAKEN.contains(&key.as_str()) || instances && (key == "close()" || java == "nativeCreate" || java == "nativeDestroy") {
                    self.problem(module, &f.rust, &format!("Java classes already have a method {key}, choose another one with name = \"...\""));
                }
                if !signatures.insert(key) {
                    self.problem(module, &f.rust, "looks the same as another function in Java, choose another name with name = \"...\"");
                }
                methods.push(method(f, java, &parameters, &result));
            }
            lines.push(format!(
                "{{\"java\":{},\"cpp\":{},\"access\":{},\"header\":{},\"symbol\":{},\"doc\":{},\"methods\":[{}]}}",
                quote(&class.options.java),
                quote(&class.name.to_string()),
                quote(&class.options.access),
                quote(&self.krate.file(class.module, base)),
                quote(&class.options.symbol()),
                list(&class.doc),
                methods.join(",")
            ));
        }
        if self.problems.is_empty() {
            Ok(format!("[\n{}\n]\n", lines.join(",\n")))
        } else {
            Err(self.problems)
        }
    }

    fn problem(&mut self, module: usize, at: &impl syn::spanned::Spanned, message: &str) {
        self.problems.push(self.krate.locate(module, at.span(), message));
    }
}

fn method(f: &NativeFn, java: &str, parameters: &[JavaType], result: &JavaType) -> String {
    let kind = match f.kind {
        Kind::Static => "STATIC",
        Kind::Method => "METHOD",
        Kind::Constructor => "CONSTRUCTOR",
    };
    // Two Rust names can become the same Java name.
    let mut names: Vec<String> = Vec::new();
    for (i, (name, _)) in f.parameters.iter().enumerate() {
        names.push(if names.contains(name) { format!("{name}{i}") } else { name.clone() });
    }
    format!(
        "{{\"kind\":\"{kind}\",\"java\":{},\"cpp\":{},\"access\":{},\"doc\":{},\"parameterNames\":{},\"parameters\":[{}],\"return\":{}}}",
        quote(java),
        quote(&f.rust.to_string()),
        quote(&f.access),
        list(&f.doc),
        list(&names),
        parameters.iter().map(ty).collect::<Vec<_>>().join(","),
        ty(result)
    )
}

fn ty(t: &JavaType) -> String {
    format!("{{\"cpp\":\"\",\"java\":{},\"descriptor\":{},\"jni\":\"\"}}", quote(&t.source), quote(&t.descriptor))
}

fn list(values: &[String]) -> String {
    format!("[{}]", values.iter().map(|v| quote(v)).collect::<Vec<_>>().join(","))
}

fn quote(text: &str) -> String {
    let mut out = String::from("\"");
    for c in text.chars() {
        match c {
            '"' | '\\' => out.extend(['\\', c]),
            c if c < ' ' => drop(write!(out, "\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}
