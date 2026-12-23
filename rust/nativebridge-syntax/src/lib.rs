//! The meaning of `#[native_class]` and `#[native_methods]`.
//!
//! The macros generate the Rust side from it and the build generates the Java side. Both have to agree, so
//! both use this crate.

use proc_macro2::{Span, TokenStream, TokenTree};
use quote::ToTokens;
use syn::spanned::Spanned;
use syn::{Attribute, Error, FnArg, GenericArgument, Ident, ImplItem, ImplItemFn, ItemImpl, Pat, PathArguments, Result, ReturnType, Type};

const ACCESS: [&str; 4] = ["public", "protected", "package", "private"];

/// Arguments of `#[native_class(java = "com.example.Name", access = "package")]`.
pub struct ClassOptions {
    pub java: String,
    pub access: String,
}

impl ClassOptions {
    pub fn parse(tokens: TokenStream) -> Result<ClassOptions> {
        let mut java = None;
        let mut access = "public".to_owned();
        options(tokens, |name, value| match name {
            "java" => {
                let valid = !value.value().is_empty() && value.value().split('.').all(is_java_identifier);
                java = Some(value.value());
                if valid {
                    Ok(())
                } else {
                    Err(Error::new(value.span(), "expected a class name such as \"com.example.Name\""))
                }
            }
            "access" => {
                access = value.value();
                match access.as_str() {
                    "public" | "package" => Ok(()),
                    _ => Err(Error::new(value.span(), "a class is \"public\" or \"package\"")),
                }
            }
            _ => Err(Error::new(Span::call_site(), format!("unknown option '{name}', expected java or access"))),
        })?;
        let java = java.ok_or_else(|| Error::new(Span::call_site(), "the name of the Java class is missing: java = \"com.example.Name\""))?;
        Ok(ClassOptions { java, access })
    }

    /// Name under which the class can be found by the linker, wherever its module is.
    pub fn symbol(&self) -> String {
        let mut out = "nativebridge_class".to_owned();
        for c in self.java.chars() {
            match c {
                '.' => out.push('_'),
                _ if c.is_ascii_alphanumeric() => out.push(c),
                _ => out.push_str(&format!("_{:x}_", c as u32)),
            }
        }
        out
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    Static,
    Method,
    Constructor,
}

/// How a parameter is written, which decides how Rust gets it.
pub enum Parameter {
    /// `i32`, `String`
    Value(Type),
    /// `&str`, `&ServerPlayer`
    Ref(Type),
    /// `&mut Counter`
    Mut(Type),
    /// `Option<&ServerPlayer>`
    OptionalRef(Type),
}

impl Parameter {
    pub fn ty(&self) -> &Type {
        match self {
            Parameter::Value(t) | Parameter::Ref(t) | Parameter::Mut(t) | Parameter::OptionalRef(t) => t,
        }
    }
}

pub struct NativeFn {
    pub kind: Kind,
    pub rust: Ident,
    pub java: String,
    pub access: String,
    pub doc: Vec<String>,
    /// `#[cfg(...)]`, which the macro has to repeat and the build to evaluate.
    pub cfgs: Vec<Attribute>,
    /// `Some(true)` for `&mut self`.
    pub receiver: Option<bool>,
    /// Java names and types.
    pub parameters: Vec<(String, Parameter)>,
    pub output: Option<Type>,
}

/// The marked functions of an impl block. `Self` in their types is replaced by the class.
pub fn functions(block: &ItemImpl) -> Result<Vec<NativeFn>> {
    if let Some((_, path, _)) = &block.trait_ {
        return Err(Error::new(path.span(), "#[native_methods] belongs to an impl block of the class itself, not of a trait"));
    }
    if !block.generics.params.is_empty() {
        return Err(Error::new(block.generics.span(), "a native class cannot be generic"));
    }
    let mut out = Vec::new();
    let mut errors: Option<Error> = None;
    for item in &block.items {
        let ImplItem::Fn(f) = item else { continue };
        match function(f, &block.self_ty) {
            Ok(Some(f)) => out.push(f),
            Ok(None) => {}
            Err(e) => match &mut errors {
                Some(all) => all.combine(e),
                None => errors = Some(e),
            },
        }
    }
    if errors.is_none() && out.is_empty() {
        errors = Some(Error::new(
            block.self_ty.span(),
            "nothing for Java in here: mark functions with #[native_static], #[native_method] or #[native_constructor]",
        ));
    }
    if errors.is_none() && out.iter().any(|f| f.kind == Kind::Method) && !out.iter().any(|f| f.kind == Kind::Constructor) {
        errors = Some(Error::new(block.self_ty.span(), "Java cannot create this class: #[native_method] needs a #[native_constructor]"));
    }
    match errors {
        Some(e) => Err(e),
        None => Ok(out),
    }
}

/// Removes the markers, which only `functions` understands.
pub fn strip(block: &mut ItemImpl) {
    for item in &mut block.items {
        if let ImplItem::Fn(f) = item {
            f.attrs.retain(|a| kind(a).is_none());
        }
    }
}

/// Whether an attribute is the one with this name, written with or without the crate.
pub fn is_attribute(attribute: &Attribute, name: &str) -> bool {
    let path: Vec<String> = attribute.path().segments.iter().map(|s| s.ident.to_string()).collect();
    match path.as_slice() {
        [only] => only == name,
        [first, last] => first == "nativebridge" && last == name,
        _ => false,
    }
}

/// The text of `///` comments.
pub fn documentation(attributes: &[Attribute]) -> Vec<String> {
    let mut out = Vec::new();
    for a in attributes.iter().filter(|a| a.path().is_ident("doc")) {
        if let syn::Meta::NameValue(v) = &a.meta {
            if let syn::Expr::Lit(syn::ExprLit { lit: syn::Lit::Str(text), .. }) = &v.value {
                out.extend(text.value().lines().map(|l| l.strip_prefix(' ').unwrap_or(l).trim_end().to_owned()));
            }
        }
    }
    out
}

/// "count_players" to "countPlayers"
pub fn camel_case(name: &str) -> String {
    let name = name.strip_prefix("r#").unwrap_or(name);
    let mut out = String::new();
    let mut upper = false;
    for c in name.chars() {
        match c {
            '_' if !out.is_empty() => upper = true,
            '_' => {}
            _ if upper => {
                out.extend(c.to_uppercase());
                upper = false;
            }
            _ => out.push(c),
        }
    }
    if is_java_identifier(&out) {
        out
    } else {
        format!("{out}_")
    }
}

fn kind(attribute: &Attribute) -> Option<Kind> {
    [("native_static", Kind::Static), ("native_method", Kind::Method), ("native_constructor", Kind::Constructor)]
        .into_iter()
        .find(|(name, _)| is_attribute(attribute, name))
        .map(|(_, kind)| kind)
}

fn function(f: &ImplItemFn, class: &Type) -> Result<Option<NativeFn>> {
    let mut found = None;
    for a in &f.attrs {
        if let Some(kind) = kind(a) {
            if found.replace((a, kind)).is_some() {
                return Err(Error::new(a.span(), "a function can only be one of static, method and constructor"));
            }
        }
    }
    let Some((attribute, kind)) = found else { return Ok(None) };

    let mut java = camel_case(&f.sig.ident.to_string());
    let mut access = "public".to_owned();
    if let syn::Meta::List(list) = &attribute.meta {
        options(list.tokens.clone(), |name, value| match name {
            "name" if kind == Kind::Constructor => Err(Error::new(value.span(), "constructors have no name in Java")),
            "name" => {
                java = value.value();
                if is_java_identifier(&java) {
                    Ok(())
                } else {
                    Err(Error::new(value.span(), "not a valid name in Java"))
                }
            }
            "access" => {
                access = value.value();
                if ACCESS.contains(&access.as_str()) {
                    Ok(())
                } else {
                    Err(Error::new(value.span(), format!("expected one of {}", ACCESS.join(", "))))
                }
            }
            _ => Err(Error::new(attribute.span(), format!("unknown option '{name}', expected name or access"))),
        })?;
    }

    let sig = &f.sig;
    if !sig.generics.params.is_empty() {
        return Err(Error::new(sig.generics.span(), "a function for Java cannot be generic or have lifetimes"));
    }
    if sig.asyncness.is_some() || sig.unsafety.is_some() || sig.abi.is_some() || sig.variadic.is_some() {
        return Err(Error::new(sig.fn_token.span, "a function for Java cannot be async, unsafe, extern or variadic"));
    }
    let mut receiver = None;
    let mut parameters = Vec::new();
    for (i, argument) in sig.inputs.iter().enumerate() {
        match argument {
            FnArg::Receiver(r) => {
                if r.reference.is_none() || r.colon_token.is_some() {
                    return Err(Error::new(r.span(), "the object belongs to Java: take &self or &mut self"));
                }
                receiver = Some(r.mutability.is_some());
            }
            FnArg::Typed(p) => {
                let name = match &*p.pat {
                    Pat::Ident(name) => camel_case(&name.ident.to_string()),
                    _ => format!("arg{i}"),
                };
                parameters.push((name, parameter(replace_self(&p.ty, class)?)?));
            }
        }
    }
    match (kind, receiver) {
        (Kind::Method, None) => return Err(Error::new(sig.ident.span(), "#[native_method] needs &self or &mut self, use #[native_static]")),
        (Kind::Static | Kind::Constructor, Some(_)) => return Err(Error::new(sig.ident.span(), "only a #[native_method] has self")),
        _ => {}
    }
    let output = match &sig.output {
        ReturnType::Default => None,
        ReturnType::Type(_, t) => Some(replace_self(t, class)?),
    };
    if kind == Kind::Constructor && output.is_none() {
        return Err(Error::new(sig.ident.span(), "a constructor returns Self or NativeResult<Self>"));
    }
    let doc = documentation(&f.attrs);
    let cfgs = f.attrs.iter().filter(|a| a.path().is_ident("cfg")).cloned().collect();
    Ok(Some(NativeFn { kind, rust: sig.ident.clone(), java, access, doc, cfgs, receiver, parameters, output }))
}

fn parameter(ty: Type) -> Result<Parameter> {
    if let Type::Reference(r) = ty {
        return Ok(if r.mutability.is_some() { Parameter::Mut(*r.elem) } else { Parameter::Ref(*r.elem) });
    }
    if let Type::Path(p) = &ty {
        if let Some(last) = p.path.segments.last().filter(|s| s.ident == "Option") {
            if let PathArguments::AngleBracketed(a) = &last.arguments {
                if let Some(GenericArgument::Type(Type::Reference(r))) = a.args.first() {
                    if r.mutability.is_some() {
                        return Err(Error::new(r.span(), "an optional &mut is not supported"));
                    }
                    return Ok(Parameter::OptionalRef((*r.elem).clone()));
                }
            }
        }
    }
    Ok(Parameter::Value(ty))
}

/// The generated function stands outside of the impl block, where `Self` means nothing.
fn replace_self(ty: &Type, class: &Type) -> Result<Type> {
    fn replace(tokens: TokenStream, class: &TokenStream) -> TokenStream {
        tokens
            .into_iter()
            .flat_map(|t| match t {
                TokenTree::Ident(i) if i == "Self" => class.clone(),
                TokenTree::Group(g) => {
                    let mut out = proc_macro2::Group::new(g.delimiter(), replace(g.stream(), class));
                    out.set_span(g.span());
                    TokenTree::Group(out).into()
                }
                other => other.into(),
            })
            .collect()
    }
    syn::parse2(replace(ty.to_token_stream(), &class.to_token_stream()))
}

fn options(tokens: TokenStream, mut each: impl FnMut(&str, &syn::LitStr) -> Result<()>) -> Result<()> {
    syn::parse::Parser::parse2(
        syn::meta::parser(|meta| {
            let name = meta.path.get_ident().map(Ident::to_string).unwrap_or_default();
            each(&name, &meta.value()?.parse()?).map_err(|e| if name.is_empty() { meta.error("expected name = \"value\"") } else { e })
        }),
        tokens,
    )
}

fn is_java_identifier(name: &str) -> bool {
    const KEYWORDS: &str = " abstract assert boolean break byte case catch char class const continue default do double else enum extends \
        final finally float for goto if implements import instanceof int interface long native new package private protected public return \
        short static strictfp super switch synchronized this throw throws transient try void volatile while true false null _ ";
    let mut chars = name.chars();
    chars.next().is_some_and(|c| c.is_alphabetic() || c == '_' || c == '$')
        && chars.all(|c| c.is_alphanumeric() || c == '_' || c == '$')
        && !KEYWORDS.contains(&format!(" {name} "))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names() {
        for (rust, java) in [("count_players", "countPlayers"), ("r#type", "type"), ("class", "class_"), ("_x__y", "xY"), ("new2_a", "new2A")] {
            assert_eq!(camel_case(rust), java);
        }
    }

    #[test]
    fn symbols_are_unique() {
        let symbol = |java: &str| ClassOptions { java: java.into(), access: "public".into() }.symbol();
        assert_eq!(symbol("a.Bc"), "nativebridge_classa_Bc");
        assert_ne!(symbol("a.b.C"), symbol("a.b_C"));
        assert!(symbol("a.\u{6771}").is_ascii());
    }
}
