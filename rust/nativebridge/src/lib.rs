//! NativeBridge for Rust: typed access to Java classes, and Rust functions that Java can call.
//!
//! The modules `java`, `minecraft`, `neoforge` and `external` are generated from the compile classpath.
//! Only the parts that the project uses are compiled. Everything else is the runtime:
//!
//! * [`JavaObject`] and the generated classes own a JNI local reference. They stay on their thread, and
//!   using one after its native call has ended is an error instead of undefined behaviour.
//! * [`Global`] keeps an object for longer and may be sent to other threads.
//! * Java exceptions, null and missing classes arrive as [`NativeError`]. Returned from a native method
//!   they are thrown in Java. So are panics.

#[cfg(panic = "abort")]
compile_error!("NativeBridge turns panics into Java exceptions, which needs panic = \"unwind\" in the Cargo profile");

mod array;
mod character;
mod error;
#[cfg(any(nativebridge_everything, rust_analyzer))]
#[allow(
    clippy::all,
    clippy::pedantic,
    clippy::missing_safety_doc,
    dead_code,
    non_camel_case_types,
    non_snake_case,
    non_upper_case_globals,
    unused_imports
)]
mod generated;
/// Only what the project uses, see build.rs.
#[cfg(not(any(nativebridge_everything, rust_analyzer)))]
#[allow(
    clippy::all,
    clippy::pedantic,
    clippy::missing_safety_doc,
    dead_code,
    non_camel_case_types,
    non_snake_case,
    non_upper_case_globals,
    unused_imports
)]
mod generated {
    include!(concat!(env!("OUT_DIR"), "/generated.rs"));
}
mod iterate;
mod member;
pub mod native;
mod object;
mod pass;
mod peer;
mod reference;
mod registry;
mod string;
mod vm;

/// The `jni` crate this one is built on, for everything NativeBridge does not cover. See [`with_jni`].
pub use jni;

pub use array::{ArrayElement, JavaArray};
pub use character::JavaChar;
pub use error::{ErrorKind, JavaException, NativeError, NativeResult};
#[allow(unused_imports)] // nothing in it without generated classes
pub use generated::*;
pub use iterate::JavaIter;
pub use member::Value;
pub use native::library;
pub use nativebridge_macros::{native_class, native_methods};
pub use object::{is_available, Is, JavaClass, JavaObject, JavaType};
pub use pass::{Arg, Null, NullableArg, NullableText, Present};
pub use reference::{Global, Weak};
pub use string::JavaString;
pub use vm::{scope, with_jni};

/// Everything a file that works with Java usually needs, except the generated classes.
pub mod prelude {
    pub use crate::{
        native_class, native_methods, Arg, ErrorKind, Global, JavaArray, JavaChar, JavaClass, JavaObject, JavaString, JavaType, NativeError,
        NativeResult, Null, Weak,
    };
}

/// Building blocks of the generated code. Not meant for anything else.
#[doc(hidden)]
pub mod rt {
    pub use crate::iterate::JavaIter;
    pub use crate::member::{Checked, Class, Return, Stored, Value};
    pub use crate::object::{Is, JavaObject, JavaType};
    pub use crate::pass::{Arg, NullableArg, NullableText, Passed, Present};
    pub use crate::NativeResult;
    pub use core::marker::PhantomData;
    pub use core::option::Option;
}
