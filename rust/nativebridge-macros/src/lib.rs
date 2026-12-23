//! The attributes for Rust code that Java can call. What they mean is defined in `nativebridge-syntax`.

use nativebridge_syntax::{functions, strip, ClassOptions, Kind, NativeFn, Parameter};
use proc_macro::TokenStream;
use proc_macro2::TokenStream as Tokens;
use quote::{format_ident, quote, quote_spanned};
use std::path::Path;
use syn::spanned::Spanned;
use syn::{parse_macro_input, Error, Ident, ItemEnum, ItemImpl, ItemStruct, Result, Type};

/// Java gets a class with this name: `#[native_class(java = "com.example.Counter")]`.
///
/// Needs an impl block with `#[native_methods]`. `access = "package"` hides the class from other packages.
#[proc_macro_attribute]
pub fn native_class(arguments: TokenStream, item: TokenStream) -> TokenStream {
    let original = Tokens::from(item.clone());
    let name = syn::parse::<ItemStruct>(item.clone())
        .map(|s| (s.ident, s.generics))
        .or_else(|_| syn::parse::<ItemEnum>(item).map(|e| (e.ident, e.generics)))
        .map_err(|e| Error::new(e.span(), "#[native_class] belongs to a struct or enum"));
    let result = name.and_then(|(name, generics)| {
        if !generics.params.is_empty() {
            return Err(Error::new(generics.span(), "a native class cannot be generic"));
        }
        class(&name, &ClassOptions::parse(arguments.into())?)
    });
    let generated = result.unwrap_or_else(Error::into_compile_error);
    quote!(#original #generated).into()
}

fn class(name: &Ident, options: &ClassOptions) -> Result<Tokens> {
    let java = &options.java;
    let symbol = options.symbol();
    Ok(quote_spanned! {name.span()=>
        impl ::nativebridge::native::NativeClass for #name {
            const JAVA_NAME: &'static str = #java;
        }
        const _: () = {
            // The registration finds the class by this symbol, so its module can be private.
            #[unsafe(export_name = #symbol)]
            #[allow(improper_ctypes_definitions)]
            extern "C" fn methods(out: &mut ::std::vec::Vec<::nativebridge::native::NativeMethod>) {
                out.extend(<#name as ::nativebridge::native::NativeMethods>::methods());
            }
        };
    })
}

/// Marks the impl block with the functions for Java. In it:
///
/// * `#[native_static]`: a static method.
/// * `#[native_constructor]`: `new` in Java. Returns `Self` or `NativeResult<Self>`.
/// * `#[native_method]`: a method with `&self` or `&mut self`.
///
/// The Java name is the Rust name in camelCase, or `name = "..."`. `access` is `"public"` (the default),
/// `"protected"`, `"package"` or `"private"`. Doc comments become Javadoc.
#[proc_macro_attribute]
pub fn native_methods(_arguments: TokenStream, item: TokenStream) -> TokenStream {
    let mut block = parse_macro_input!(item as ItemImpl);
    let generated = functions(&block).map(|f| methods(&block.self_ty, &f)).unwrap_or_else(Error::into_compile_error);
    strip(&mut block);
    quote!(#block #generated).into()
}

fn methods(class: &Type, all: &[NativeFn]) -> Tokens {
    let functions: Vec<Tokens> = all.iter().map(|f| method(class, f)).collect();
    let has_instances = all.iter().any(|f| f.kind != Kind::Static);
    let destroy = has_instances.then(|| {
        quote! {
            unsafe extern "system" fn nativebridge_destroy(env: *mut JNIEnv, _class: jobject, handle: i64) {
                unsafe { native::boundary(env, move || native::destroy(handle)) }
            }
            out.push(native::NativeMethod {
                name: "nativeDestroy",
                descriptor: ::std::string::String::from("(J)V"),
                function: nativebridge_destroy as *mut ::std::ffi::c_void,
            });
        }
    });
    let borrowed = has_instances.then(|| {
        quote_spanned! {class.span()=>
            /// Lets functions take `&Self`.
            impl ::nativebridge::native::Borrowed for #class {
                type Jni = ::nativebridge::jni::sys::jobject;
                type Held = ::nativebridge::native::Ref<#class>;
                fn descriptor() -> ::std::string::String {
                    ::nativebridge::native::object_descriptor::<#class>()
                }
                unsafe fn receive(raw: Self::Jni, what: &str) -> ::nativebridge::NativeResult<Self::Held> {
                    unsafe { ::nativebridge::native::object::<#class>(raw, what) }
                }
                fn lend(held: &Self::Held) -> &Self {
                    held
                }
            }
        }
    });
    quote! {
        impl ::nativebridge::native::NativeMethods for #class {
            #[allow(clippy::all, clippy::pedantic, unused_mut, unused_variables)]
            fn methods() -> ::std::vec::Vec<::nativebridge::native::NativeMethod> {
                use ::nativebridge::jni::sys::{jobject, JNIEnv};
                use ::nativebridge::native;
                let mut out = ::std::vec::Vec::new();
                #(#functions)*
                #destroy
                out
            }
        }
        #borrowed
    }
}

fn method(class: &Type, f: &NativeFn) -> Tokens {
    let rust = &f.rust;
    let span = rust.span();
    let shim = format_ident!("nativebridge_{}", rust, span = span);
    let mut inputs = Vec::new();
    let mut received = Vec::new();
    let mut passed = Vec::new();
    let mut descriptors = Vec::new();

    if let Some(changes) = f.receiver {
        let get = if changes { quote!(object_mut) } else { quote!(object) };
        received.push(quote!(let mut this = native::#get::<#class>(this, "this")?;));
        passed.push(if changes { quote!(&mut this) } else { quote!(&this) });
    }
    for (i, (name, parameter)) in f.parameters.iter().enumerate() {
        let a = format_ident!("a{i}");
        let t = parameter.ty();
        let at = t.span();
        let what = format!("{name} of {}", f.java);
        let (jni, descriptor, receive, pass) = match parameter {
            Parameter::Value(_) => (
                quote_spanned!(at=> <#t as native::Convert>::Jni),
                quote_spanned!(at=> <#t as native::Convert>::descriptor()),
                quote_spanned!(at=> <#t as native::Convert>::from_java(#a, #what)?),
                quote!(#a),
            ),
            Parameter::Ref(_) => (
                quote_spanned!(at=> <#t as native::Borrowed>::Jni),
                quote_spanned!(at=> <#t as native::Borrowed>::descriptor()),
                quote_spanned!(at=> <#t as native::Borrowed>::receive(#a, #what)?),
                quote_spanned!(at=> <#t as native::Borrowed>::lend(&#a)),
            ),
            Parameter::OptionalRef(_) => (
                quote_spanned!(at=> jobject),
                quote_spanned!(at=> <#t as native::Borrowed>::descriptor()),
                quote_spanned!(at=> if #a.is_null() { ::core::option::Option::None } else {
                    ::core::option::Option::Some(<#t as native::Borrowed>::receive(#a, #what)?)
                }),
                quote_spanned!(at=> #a.as_ref().map(<#t as native::Borrowed>::lend)),
            ),
            Parameter::Mut(_) => (
                quote_spanned!(at=> jobject),
                quote_spanned!(at=> native::object_descriptor::<#t>()),
                quote_spanned!(at=> native::object_mut::<#t>(#a, #what)?),
                quote_spanned!(at=> &mut #a),
            ),
        };
        inputs.push(quote!(#a: #jni));
        received.push(quote!(let mut #a = #receive;));
        passed.push(pass);
        descriptors.push(descriptor);
    }

    let call = quote_spanned!(span=> <#class>::#rust(#(#passed),*));
    let (java, output, result, body) = if f.kind == Kind::Constructor {
        ("nativeCreate", quote!(i64), quote!(::std::string::String::from("J")), quote!(native::create::<#class>(#call)))
    } else {
        let t = f.output.as_ref().map_or_else(|| quote!(()), |t| quote!(#t));
        let at = f.output.as_ref().map_or(span, |t| t.span());
        (
            f.java.as_str(),
            quote_spanned!(at=> <#t as native::Output>::Jni),
            quote_spanned!(at=> <#t as native::Output>::descriptor()),
            quote_spanned!(at=> <#t as native::Output>::finish(#call)),
        )
    };
    let cfgs = &f.cfgs;
    quote! {
        #(#cfgs)*
        {
            unsafe extern "system" fn #shim(env: *mut JNIEnv, this: jobject #(, #inputs)*) -> #output {
                unsafe {
                    native::boundary(env, move || {
                        #(#received)*
                        #body
                    })
                }
            }
            out.push(native::NativeMethod {
                name: #java,
                descriptor: [::std::string::String::from("(") #(, #descriptors)*, ::std::string::String::from(")"), #result].concat(),
                function: #shim as *mut ::std::ffi::c_void,
            });
        }
    }
}

/// Creates `JNI_OnLoad`, which connects the library to Java and registers all native classes.
#[proc_macro]
pub fn library(arguments: TokenStream) -> TokenStream {
    let hook = match hook(arguments.into()) {
        Ok(hook) => hook,
        Err(e) => return e.into_compile_error().into(),
    };
    // This crate is generated too, so the registration has a fixed place next to it.
    let file = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../nativebridge-rust-registration/registration.rs");
    let table = std::fs::read_to_string(&file)
        .map_err(|_| format!("{} is missing: run the Gradle task generateNativeBridge", file.display()))
        .and_then(|text| text.parse::<Tokens>().map_err(|e| format!("{}: {e}", file.display())));
    let table = match table {
        Ok(table) => table,
        Err(message) => return quote!(::core::compile_error!(#message);).into(),
    };
    let file = file.to_string_lossy();
    quote! {
        const _: () = {
            static CLASSES: &[::nativebridge::native::Registration] = #table;
            // Tells Cargo to compile again when the file changes. Not include!, which IDEs do not follow out of the project.
            const _: &[u8] = ::core::include_bytes!(#file);

            #[unsafe(no_mangle)]
            pub unsafe extern "system" fn JNI_OnLoad(
                vm: *mut ::nativebridge::jni::sys::JavaVM,
                _reserved: *mut ::std::ffi::c_void,
            ) -> ::nativebridge::jni::sys::jint {
                unsafe { ::nativebridge::native::on_load(vm, CLASSES, #hook) }
            }
        };
    }
    .into()
}

fn hook(arguments: Tokens) -> Result<Tokens> {
    if arguments.is_empty() {
        return Ok(quote!(::core::option::Option::None));
    }
    let assignment: syn::MetaNameValue = syn::parse2(arguments)?;
    if !assignment.path.is_ident("on_load") {
        return Err(Error::new(assignment.path.span(), "expected on_load = function"));
    }
    let function = assignment.value;
    Ok(quote!(::core::option::Option::Some(#function)))
}
