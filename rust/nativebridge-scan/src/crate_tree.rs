//! The modules of a crate, read from its files like rustc does.

use nativebridge_syntax::{documentation, is_attribute, ClassOptions};
use proc_macro2::Span;
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::{Path, PathBuf};
use syn::punctuated::Punctuated;
use syn::{Attribute, Ident, ImplItem, Item, ItemImpl, Meta, Token, Type, UseTree};

pub struct Crate {
    pub modules: Vec<Module>,
    pub classes: Vec<Class>,
    /// With the module they are in.
    pub implementations: Vec<(usize, ItemImpl)>,
    cfgs: HashSet<String>,
    problems: Vec<String>,
}

pub struct Module {
    pub parent: Option<usize>,
    pub items: HashMap<String, Definition>,
    /// `use path::*`
    pub globs: Vec<Vec<String>>,
    file: PathBuf,
}

#[derive(Clone)]
pub enum Definition {
    Module(usize),
    /// Index in `classes`.
    Class(usize),
    /// `use path`
    Use(Vec<String>),
    /// `type Name<Parameters> = Type`
    Alias(Vec<String>, Box<Type>),
    /// Exists, but means nothing to Java.
    Other,
}

pub struct Class {
    pub module: usize,
    pub name: Ident,
    pub options: ClassOptions,
    pub doc: Vec<String>,
}

impl Crate {
    pub fn read(root: &Path, cfgs: HashSet<String>) -> Result<Crate, Vec<String>> {
        let mut out = Crate { modules: Vec::new(), classes: Vec::new(), implementations: Vec::new(), cfgs, problems: Vec::new() };
        let folder = root.parent().unwrap_or(Path::new("")).to_owned();
        out.file_module(root, None, &folder);
        if out.problems.is_empty() {
            Ok(out)
        } else {
            Err(out.problems)
        }
    }

    /// "src/main/rust/src/lib.rs:12:5: message"
    pub fn locate(&self, module: usize, span: Span, message: &str) -> String {
        located(&self.modules[module].file, span, message)
    }

    /// Path of the file a module is in, relative to a folder.
    pub fn file(&self, module: usize, base: &str) -> String {
        let file = &self.modules[module].file;
        file.strip_prefix(base).unwrap_or(file).to_string_lossy().replace('\\', "/")
    }

    /// `children`: where the files of nested modules are.
    fn file_module(&mut self, file: &Path, parent: Option<usize>, children: &Path) -> usize {
        let index = self.modules.len();
        self.modules.push(Module { parent, items: HashMap::new(), globs: Vec::new(), file: file.to_owned() });
        let parsed = fs::read_to_string(file).map_err(|e| format!("{}: {e}", file.display()));
        match parsed.and_then(|text| syn::parse_file(&text).map_err(|e| located(file, e.span(), &e.to_string()))) {
            Ok(content) => self.items(index, &content.items, children),
            Err(e) => self.problems.push(e),
        }
        index
    }

    fn items(&mut self, index: usize, items: &[Item], children: &Path) {
        for item in items {
            let (attributes, name): (&[Attribute], Option<&Ident>) = match item {
                Item::Mod(i) => (&i.attrs, Some(&i.ident)),
                Item::Struct(i) => (&i.attrs, Some(&i.ident)),
                Item::Enum(i) => (&i.attrs, Some(&i.ident)),
                Item::Union(i) => (&i.attrs, Some(&i.ident)),
                Item::Trait(i) => (&i.attrs, Some(&i.ident)),
                Item::Type(i) => (&i.attrs, Some(&i.ident)),
                Item::Use(i) => (&i.attrs, None),
                Item::Impl(i) => (&i.attrs, None),
                _ => continue,
            };
            if !attributes.iter().all(|a| self.is_active(a)) {
                continue;
            }
            let definition = match item {
                Item::Mod(m) => match self.module(index, m, children) {
                    Some(module) => Definition::Module(module),
                    None => continue,
                },
                Item::Struct(_) | Item::Enum(_) => match attributes.iter().find(|a| is_attribute(a, "native_class")) {
                    Some(attribute) => {
                        let tokens = attribute.meta.require_list().map(|l| l.tokens.clone()).unwrap_or_default();
                        match ClassOptions::parse(tokens) {
                            Ok(options) => {
                                let name = name.expect("a struct has a name").clone();
                                self.classes.push(Class { module: index, name, options, doc: documentation(attributes) });
                                Definition::Class(self.classes.len() - 1)
                            }
                            Err(e) => {
                                self.problems.push(self.locate(index, attribute.bracket_token.span.open(), &e.to_string()));
                                Definition::Other
                            }
                        }
                    }
                    None => Definition::Other,
                },
                Item::Type(t) => Definition::Alias(t.generics.type_params().map(|p| p.ident.to_string()).collect(), t.ty.clone()),
                Item::Use(u) => {
                    self.import(index, &u.tree, Vec::new());
                    continue;
                }
                Item::Impl(i) => {
                    if i.attrs.iter().any(|a| is_attribute(a, "native_methods")) {
                        let mut block = i.clone();
                        block.items.retain(|item| !matches!(item, ImplItem::Fn(f) if !f.attrs.iter().all(|a| self.is_active(a))));
                        self.implementations.push((index, block));
                    }
                    continue;
                }
                _ => Definition::Other,
            };
            self.modules[index].items.insert(name.expect("items without a name are done").to_string(), definition);
        }
    }

    fn module(&mut self, parent: usize, m: &syn::ItemMod, children: &Path) -> Option<usize> {
        let name = m.ident.to_string();
        let name = name.trim_start_matches("r#");
        if let Some((_, items)) = &m.content {
            let index = self.modules.len();
            let file = self.modules[parent].file.clone();
            self.modules.push(Module { parent: Some(parent), items: HashMap::new(), globs: Vec::new(), file });
            self.items(index, items, &children.join(name));
            return Some(index);
        }
        let path = m.attrs.iter().find(|a| a.path().is_ident("path")).and_then(|a| match &a.meta {
            Meta::NameValue(syn::MetaNameValue { value: syn::Expr::Lit(syn::ExprLit { lit: syn::Lit::Str(s), .. }), .. }) => Some(s.value()),
            _ => None,
        });
        if let Some(path) = path {
            // Relative to the file, and its own modules are next to it, as for mod.rs.
            let file = self.modules[parent].file.parent().unwrap_or(Path::new("")).join(path);
            let folder = file.parent().unwrap_or(Path::new("")).to_owned();
            return Some(self.file_module(&file, Some(parent), &folder));
        }
        let folder = children.join(name);
        for file in [children.join(format!("{name}.rs")), folder.join("mod.rs")] {
            if file.is_file() {
                return Some(self.file_module(&file, Some(parent), &folder));
            }
        }
        // rustc will complain; until then the rest stays usable.
        None
    }

    fn import(&mut self, index: usize, tree: &UseTree, mut path: Vec<String>) {
        match tree {
            UseTree::Path(p) => {
                path.push(p.ident.to_string());
                self.import(index, &p.tree, path);
            }
            UseTree::Name(n) => {
                if n.ident != "self" {
                    path.push(n.ident.to_string());
                }
                if let Some(name) = path.last().cloned() {
                    self.modules[index].items.insert(name, Definition::Use(path));
                }
            }
            UseTree::Rename(r) => {
                if r.ident != "self" {
                    path.push(r.ident.to_string());
                }
                self.modules[index].items.insert(r.rename.to_string(), Definition::Use(path));
            }
            UseTree::Glob(_) => self.modules[index].globs.push(path),
            UseTree::Group(g) => g.items.iter().for_each(|t| self.import(index, t, path.clone())),
        }
    }

    fn is_active(&self, attribute: &Attribute) -> bool {
        !attribute.path().is_ident("cfg") || attribute.parse_args::<Meta>().map_or(true, |m| self.evaluate(&m))
    }

    fn evaluate(&self, condition: &Meta) -> bool {
        match condition {
            Meta::Path(p) => p.get_ident().is_some_and(|i| self.cfgs.contains(&i.to_string())),
            Meta::NameValue(v) => match (&v.value, v.path.get_ident()) {
                (syn::Expr::Lit(syn::ExprLit { lit: syn::Lit::Str(s), .. }), Some(name)) => self.cfgs.contains(&format!("{name}=\"{}\"", s.value())),
                _ => false,
            },
            Meta::List(l) => {
                let parts = l.parse_args_with(Punctuated::<Meta, Token![,]>::parse_terminated).unwrap_or_default();
                match l.path.get_ident().map(Ident::to_string).as_deref() {
                    Some("all") => parts.iter().all(|p| self.evaluate(p)),
                    Some("any") => parts.iter().any(|p| self.evaluate(p)),
                    Some("not") => !parts.iter().any(|p| self.evaluate(p)),
                    _ => false,
                }
            }
        }
    }
}

fn located(file: &Path, span: Span, message: &str) -> String {
    let at = span.start();
    format!("{}:{}:{}: {message}", file.display(), at.line, at.column + 1)
}
