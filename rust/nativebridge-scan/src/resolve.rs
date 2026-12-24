//! From Rust types to Java types.

use crate::crate_tree::{Crate, Definition};
use nativebridge_syntax::Parameter;
use std::collections::{HashMap, HashSet};
use syn::{GenericArgument, Path, PathArguments, Type};

/// A type as Java sees it.
#[derive(Clone)]
pub struct JavaType {
    /// "java.util.List<String>"
    pub source: String,
    pub descriptor: String,
}

impl JavaType {
    fn new(source: impl Into<String>, descriptor: impl Into<String>) -> JavaType {
        JavaType { source: source.into(), descriptor: descriptor.into() }
    }

    pub fn void() -> JavaType {
        JavaType::new("void", "V")
    }

    fn array(self) -> JavaType {
        JavaType { source: self.source + "[]", descriptor: format!("[{}", self.descriptor) }
    }

    fn is_primitive(&self) -> bool {
        self.descriptor.len() == 1
    }
}

/// The generated classes, from types.tsv.
pub struct Bindings {
    /// "java::util::List" to Java name, internal name and number of type arguments.
    types: HashMap<String, (String, String, usize)>,
    modules: HashSet<String>,
}

impl Bindings {
    pub fn parse(text: &str) -> Bindings {
        let mut out = Bindings { types: HashMap::new(), modules: HashSet::new() };
        for line in text.lines() {
            if let [rust, java, internal, arity] = line.split('\t').collect::<Vec<_>>()[..] {
                for (end, _) in rust.match_indices("::") {
                    out.modules.insert(rust[..end].to_owned());
                }
                out.types.insert(rust.to_owned(), (java.to_owned(), internal.to_owned(), arity.parse().unwrap_or(0)));
            }
        }
        out
    }
}

/// What a path leads to.
#[derive(Clone, Debug)]
enum Target {
    Module(usize),
    Class(usize),
    Alias(usize, String),
    /// Path inside the crate nativebridge, empty for its root.
    Bridge(String),
    /// Last part of a name from the standard library: String, Vec, Option, Result.
    Standard(String),
}

const PRIMITIVES: [(&str, &str, &str); 8] = [
    ("bool", "boolean", "Z"),
    ("i8", "byte", "B"),
    ("u16", "char", "C"),
    ("i16", "short", "S"),
    ("i32", "int", "I"),
    ("i64", "long", "J"),
    ("f32", "float", "F"),
    ("f64", "double", "D"),
];
const STANDARD: [&str; 5] = ["String", "Vec", "Option", "Result", "str"];
const RUNTIME: [&str; 6] = ["JavaObject", "JavaString", "JavaChar", "JavaClass", "JavaArray", "NativeResult"];
const DEPTH: usize = 32;

/// Values of the parameters of a generic type alias.
type Arguments = HashMap<String, JavaType>;

pub struct Resolver<'a> {
    krate: &'a Crate,
    bindings: &'a Bindings,
    /// Native classes with a constructor.
    pub instances: HashSet<usize>,
}

impl<'a> Resolver<'a> {
    pub fn new(krate: &'a Crate, bindings: &'a Bindings) -> Resolver<'a> {
        Resolver { krate, bindings, instances: HashSet::new() }
    }

    pub fn native_class(&self, ty: &Type, module: usize) -> Option<usize> {
        match self.path(plain(ty), module)? {
            Target::Class(i) => Some(i),
            Target::Alias(at, name) => match &self.krate.modules[at].items[&name] {
                Definition::Alias(_, ty) => self.native_class(ty, at),
                _ => None,
            },
            _ => None,
        }
    }

    pub fn parameter(&self, p: &Parameter, module: usize) -> Result<JavaType, String> {
        let native = self.native_class(p.ty(), module);
        match (p, native) {
            (Parameter::Value(_), Some(_)) => Err("take a native class by reference, its object belongs to Java".into()),
            (Parameter::Mut(_), None) => Err("Java cannot receive changes through &mut, only native classes can be taken that way".into()),
            (_, Some(class)) if self.instances.contains(&class) => {
                let java = &self.krate.classes[class].options.java;
                Ok(JavaType::new(java, format!("L{};", java.replace('.', "/"))))
            }
            (_, Some(_)) => Err("this native class has no #[native_constructor], so there are no objects of it".into()),
            (Parameter::Value(t), None) => self.value(t, module, &Arguments::new(), 0),
            (Parameter::Ref(t) | Parameter::OptionalRef(t), None) => match plain(t) {
                Type::Slice(s) => Ok(self.value(&s.elem, module, &Arguments::new(), 0)?.array()),
                t => {
                    let name = self.standard_name(t, module);
                    let java = self.value(t, module, &Arguments::new(), 0);
                    match (name.as_deref(), java) {
                        (Some("str"), _) => Ok(string()),
                        (Some("String"), _) => Err("use &str instead of &String".into()),
                        (Some("Vec"), _) => Err("use a slice &[T] instead of &Vec<T>".into()),
                        (_, Ok(java)) if java.is_primitive() => Err("numbers are passed by value, without &".into()),
                        (Some("Option"), _) => Err("use Option<&T> instead of &Option<T>".into()),
                        (_, java) => java,
                    }
                }
            },
        }
    }

    pub fn output(&self, ty: &Type, module: usize) -> Result<JavaType, String> {
        if self.native_class(ty, module).is_some() {
            return Err("returning a native class is not supported, create it from Java with new".into());
        }
        self.output_in(ty, module, &Arguments::new(), 0)
    }

    fn output_in(&self, ty: &Type, module: usize, arguments: &Arguments, depth: usize) -> Result<JavaType, String> {
        let ty = plain(ty);
        if matches!(ty, Type::Tuple(t) if t.elems.is_empty()) {
            return Ok(JavaType::void());
        }
        if let Type::Path(p) = ty {
            match self.path(ty, module) {
                Some(Target::Standard(n)) if n == "Result" => return self.first(&p.path, module, arguments, depth),
                Some(Target::Bridge(n)) if n == "NativeResult" => return self.first(&p.path, module, arguments, depth),
                Some(Target::Alias(at, name)) => return self.alias(&p.path, module, at, &name, arguments, depth, true),
                _ => {}
            }
        }
        self.value(ty, module, arguments, depth)
    }

    /// The first type argument of a Result, or () if there is none.
    fn first(&self, path: &Path, module: usize, arguments: &Arguments, depth: usize) -> Result<JavaType, String> {
        match type_arguments(path).first() {
            None => Ok(JavaType::void()),
            Some(t) => self.output_in(t, module, arguments, depth + 1),
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn alias(&self, path: &Path, module: usize, at: usize, name: &str, outer: &Arguments, depth: usize, output: bool) -> Result<JavaType, String> {
        if depth > DEPTH {
            return Err("this type alias refers to itself".into());
        }
        let Definition::Alias(parameters, ty) = &self.krate.modules[at].items[name] else { return Err("not a type".into()) };
        let mut values = Arguments::new();
        for (parameter, argument) in parameters.iter().zip(type_arguments(path)) {
            // An error type is of no interest, and a use as something else fails below.
            let value = if output { self.output_in(argument, module, outer, depth + 1) } else { self.value(argument, module, outer, depth + 1) };
            if let Ok(value) = value {
                values.insert(parameter.clone(), value);
            }
        }
        if output {
            self.output_in(ty, at, &values, depth + 1)
        } else {
            self.value(ty, at, &values, depth + 1)
        }
    }

    fn value(&self, ty: &Type, module: usize, arguments: &Arguments, depth: usize) -> Result<JavaType, String> {
        let ty = plain(ty);
        let text = quote::ToTokens::to_token_stream(ty).to_string().replace(' ', "");
        let Type::Path(p) = ty else { return Err(unknown(&text)) };
        if let Some(value) = p.path.get_ident().and_then(|i| arguments.get(&i.to_string())) {
            return Ok(value.clone());
        }
        let only = || type_arguments(&p.path).first().copied().ok_or_else(|| format!("{text} needs a type argument"));
        match self.path(ty, module) {
            Some(Target::Standard(name)) => match name.as_str() {
                "String" => Ok(string()),
                "Vec" => Ok(self.value(only()?, module, arguments, depth + 1)?.array()),
                "Option" => {
                    let value = self.value(only()?, module, arguments, depth + 1)?;
                    if value.is_primitive() {
                        return Err(format!("{text}: Java's {} cannot be null", value.source));
                    }
                    Ok(value)
                }
                _ => PRIMITIVES.iter().find(|p| p.0 == name).map(|p| JavaType::new(p.1, p.2)).ok_or_else(|| unknown(&text)),
            },
            Some(Target::Bridge(name)) => match name.as_str() {
                "JavaObject" => Ok(JavaType::new("Object", "Ljava/lang/Object;")),
                "JavaString" => Ok(string()),
                "JavaChar" => Ok(JavaType::new("char", "C")),
                "JavaClass" => Ok(JavaType::new("Class<?>", "Ljava/lang/Class;")),
                "JavaArray" => Ok(self.value(only()?, module, arguments, depth + 1)?.array()),
                name => self.generated(name, &p.path, module, arguments, depth).ok_or_else(|| unknown(&text))?,
            },
            Some(Target::Alias(at, name)) => self.alias(&p.path, module, at, &name, arguments, depth, false),
            Some(Target::Class(_)) => Err(format!("{text} is a native class and only possible as a parameter, by reference")),
            _ => Err(unknown(&text)),
        }
    }

    fn generated(&self, name: &str, path: &Path, module: usize, arguments: &Arguments, depth: usize) -> Option<Result<JavaType, String>> {
        let (java, internal, arity) = self.bindings.types.get(name)?;
        let given = type_arguments(path);
        let mut source = java.clone();
        if *arity > 0 {
            // JavaObject also stands for "unknown", and so does an argument left out.
            let mut parts = Vec::new();
            for i in 0..*arity {
                match given.get(i).map(|t| self.value(t, module, arguments, depth + 1)) {
                    None => parts.push("?".to_owned()),
                    Some(Err(e)) => return Some(Err(e)),
                    Some(Ok(t)) if t.is_primitive() => return Some(Err(format!("{} cannot be a type argument in Java", t.source))),
                    Some(Ok(t)) => parts.push(if t.source == "Object" { "?".to_owned() } else { t.source }),
                }
            }
            source += &format!("<{}>", parts.join(", "));
        }
        Some(Ok(JavaType::new(source, format!("L{internal};"))))
    }

    fn standard_name(&self, ty: &Type, module: usize) -> Option<String> {
        match self.path(ty, module) {
            Some(Target::Standard(name)) => Some(name),
            _ => None,
        }
    }

    // ------------------------------------------------------------ names

    fn path(&self, ty: &Type, module: usize) -> Option<Target> {
        let Type::Path(p) = ty else { return None };
        if p.qself.is_some() {
            return None;
        }
        let segments: Vec<String> = p.path.segments.iter().map(|s| s.ident.to_string()).collect();
        if p.path.leading_colon.is_some() {
            self.external(&segments)
        } else {
            self.follow(&segments, module, 0)
        }
    }

    fn follow(&self, path: &[String], module: usize, depth: usize) -> Option<Target> {
        let (first, rest) = path.split_first()?;
        if depth > DEPTH {
            return None;
        }
        let mut target = match first.as_str() {
            "crate" => Target::Module(0),
            "self" => Target::Module(module),
            "super" => Target::Module(self.krate.modules[module].parent?),
            _ => match self.item(first, module, depth) {
                Some(target) => target,
                None => return self.external(path),
            },
        };
        for name in rest {
            target = match (target, name.as_str()) {
                (Target::Module(m), "super") => Target::Module(self.krate.modules[m].parent?),
                (Target::Module(m), _) => self.item(name, m, depth)?,
                (Target::Bridge(path), _) => self.bridge(&path, name)?,
                _ => return None,
            };
        }
        Some(target)
    }

    /// An item or import of a module, without what is visible everywhere.
    fn item(&self, name: &str, module: usize, depth: usize) -> Option<Target> {
        let m = &self.krate.modules[module];
        match m.items.get(name) {
            Some(Definition::Module(i)) => return Some(Target::Module(*i)),
            Some(Definition::Class(i)) => return Some(Target::Class(*i)),
            Some(Definition::Alias(..)) => return Some(Target::Alias(module, name.to_owned())),
            Some(Definition::Use(path)) => {
                // `use nativebridge;` and `use a::a;` must not find themselves.
                return if path.first().is_some_and(|f| f == name) { self.external(path) } else { self.follow(path, module, depth + 1) };
            }
            Some(Definition::Other) => return None,
            None => {}
        }
        m.globs.iter().find_map(|path| match self.follow(path, module, depth + 1)? {
            Target::Module(other) if other != module && depth < DEPTH => self.item(name, other, depth + 1),
            Target::Bridge(path) => self.bridge(&path, name),
            _ => None,
        })
    }

    /// A path that starts with a crate, or a name that needs no import.
    fn external(&self, path: &[String]) -> Option<Target> {
        let (first, rest) = path.split_first()?;
        match first.as_str() {
            "nativebridge" => rest.iter().try_fold(Target::Bridge(String::new()), |target, name| match target {
                Target::Bridge(path) => self.bridge(&path, name),
                _ => None,
            }),
            "std" | "core" | "alloc" => standard(rest.last()?),
            _ if rest.is_empty() => standard(first),
            _ => None,
        }
    }

    fn bridge(&self, path: &str, name: &str) -> Option<Target> {
        if path.is_empty() && name == "prelude" {
            return Some(Target::Bridge("prelude".into()));
        }
        if path.is_empty() || path == "prelude" {
            if RUNTIME.contains(&name) {
                return Some(Target::Bridge(name.to_owned()));
            }
            if path == "prelude" {
                return None;
            }
        }
        let full = if path.is_empty() { name.to_owned() } else { format!("{path}::{name}") };
        (self.bindings.types.contains_key(&full) || self.bindings.modules.contains(&full)).then_some(Target::Bridge(full))
    }
}

fn standard(name: &str) -> Option<Target> {
    (STANDARD.contains(&name) || PRIMITIVES.iter().any(|p| p.0 == name)).then(|| Target::Standard(name.to_owned()))
}

fn string() -> JavaType {
    JavaType::new("String", "Ljava/lang/String;")
}

/// Without parentheses, visible and invisible ones.
fn plain(ty: &Type) -> &Type {
    match ty {
        Type::Paren(t) => plain(&t.elem),
        Type::Group(t) => plain(&t.elem),
        _ => ty,
    }
}

fn type_arguments(path: &Path) -> Vec<&Type> {
    match path.segments.last().map(|s| &s.arguments) {
        Some(PathArguments::AngleBracketed(a)) => {
            a.args.iter().filter_map(|a| if let GenericArgument::Type(t) = a { Some(t) } else { None }).collect()
        }
        _ => Vec::new(),
    }
}

fn unknown(text: &str) -> String {
    let hint = match text {
        "u8" => ": use i8 for bytes",
        "u32" | "u64" | "usize" | "isize" | "u128" | "i128" => ": it has no such number, use i32 or i64",
        "char" => ": use u16 for Java's char, or String",
        _ if text.starts_with('&') => ": a reference can only be the type of a parameter or in Option<&T>",
        _ => {
            ": possible are bool, i8, u16 (char), i16, i32, i64, f32, f64, String, &str, Vec<T>, &[T], Option<T>, JavaObject, JavaString, \
              JavaClass, JavaArray<T>, classes of the crate nativebridge and references to native classes with a constructor"
        }
    };
    format!("'{text}' has no counterpart in Java{hint}")
}
