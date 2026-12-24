//! The side Java calls. Used by the code that the macros generate.

use crate::character::JavaChar;
use crate::error::{self, check, ErrorKind, NativeError, NativeResult};
use crate::member::Class;
use crate::object::{JavaObject, JavaType};
use crate::string::JavaString;
use crate::vm::{self, jni_call, Entered};
use crate::{array::ArrayElement, peer, registry, JavaArray};
use jni::sys;
use std::ffi::c_void;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// Creates the entry point of the library. Belongs into `lib.rs`, exactly once.
///
/// `nativebridge::library!(on_load = setup);` also runs `fn setup() -> NativeResult<()>` while
/// `NativeBridge.load` is loading the library.
pub use nativebridge_macros::library;

/// Implemented by `#[native_class]`.
pub trait NativeClass: 'static {
    /// "com.example.Counter"
    const JAVA_NAME: &'static str;
}

/// Implemented by `#[native_methods]`.
#[diagnostic::on_unimplemented(message = "`{Self}` has #[native_class], but no impl block with #[native_methods]")]
pub trait NativeMethods: NativeClass {
    #[doc(hidden)]
    fn methods() -> Vec<NativeMethod>;
}

#[doc(hidden)]
pub struct NativeMethod {
    pub name: &'static str,
    pub descriptor: String,
    pub function: *mut c_void,
}

// ---------------------------------------------------------------- the border

/// A type of the JNI.
#[doc(hidden)]
pub trait JniValue {
    const ZERO: Self;
}
macro_rules! jni_value {
    ($($t:ty = $zero:expr),+) => { $(impl JniValue for $t { const ZERO: $t = $zero; })+ };
}
jni_value!(() = (), u8 = 0, i8 = 0, u16 = 0, i16 = 0, i32 = 0, i64 = 0, f32 = 0.0, f64 = 0.0, sys::jobject = std::ptr::null_mut());

/// Runs a function for Java. Errors and panics become exceptions.
///
/// # Safety
/// `env` must be what Java passed to the native method that is running.
#[doc(hidden)]
pub unsafe fn boundary<R: JniValue>(env: *mut sys::JNIEnv, body: impl FnOnce() -> NativeResult<R>) -> R {
    let _entered = Entered::new(env);
    let error = match catch_unwind(AssertUnwindSafe(body)) {
        Ok(Ok(value)) => return value,
        Ok(Err(error)) => error,
        Err(payload) => error::from_panic(payload),
    };
    // Nothing in here panics on purpose, but an abort is better than an unwind into the JVM.
    if catch_unwind(AssertUnwindSafe(|| error::throw(env, &error))).is_err() {
        std::process::abort();
    }
    R::ZERO
}

/// By value: numbers, `String`, `Vec`, Java objects, and `Option` for everything that can be null.
#[diagnostic::on_unimplemented(
    message = "`{Self}` cannot be exchanged with Java",
    note = "use numbers, bool, JavaChar or u16 for char, String, Vec, Option, JavaObject, JavaString, JavaArray or a generated class"
)]
pub trait Convert: Sized {
    type Jni: JniValue;
    #[doc(hidden)]
    fn descriptor() -> String;
    /// Leaves the reference to its owner.
    ///
    /// # Safety
    /// `raw` must be what Java passed for this type.
    #[doc(hidden)]
    unsafe fn from_java(raw: Self::Jni, what: &str) -> NativeResult<Self>;
    #[doc(hidden)]
    fn to_java(self) -> NativeResult<Self::Jni>;
    #[doc(hidden)]
    fn from_array(array: &JavaObject, what: &str) -> NativeResult<Vec<Self>>;
    #[doc(hidden)]
    fn to_array(values: Vec<Self>) -> NativeResult<JavaObject>;
}

fn is_null(what: &str) -> NativeError {
    NativeError::null(format!("{what} is null"))
}

macro_rules! numbers {
    ($($rust:ty, $jni:ty, $letter:literal, $from:expr, $to:expr;)+) => {
        $(#[allow(clippy::redundant_closure_call)]
        impl Convert for $rust {
            type Jni = $jni;
            fn descriptor() -> String {
                $letter.into()
            }
            #[inline]
            unsafe fn from_java(raw: $jni, _what: &str) -> NativeResult<$rust> {
                Ok($from(raw))
            }
            #[inline]
            fn to_java(self) -> NativeResult<$jni> {
                Ok($to(self))
            }
            fn from_array(array: &JavaObject, _what: &str) -> NativeResult<Vec<$rust>> {
                let length = unsafe { jni_call!(vm::env()?, GetArrayLength, array.live()?) }; // SAFETY: a live array
                ArrayElement::read(array, 0, length as usize)
            }
            fn to_array(values: Vec<$rust>) -> NativeResult<JavaObject> {
                Ok(JavaArray::from_slice(&values)?.into_object())
            }
        })+
    };
}
numbers! {
    bool, sys::jboolean, "Z", |v| v != 0, u8::from;
    i8, i8, "B", |v| v, |v| v;
    u16, u16, "C", |v| v, |v| v;
    JavaChar, u16, "C", JavaChar, u16::from;
    i16, i16, "S", |v| v, |v| v;
    i32, i32, "I", |v| v, |v| v;
    i64, i64, "J", |v| v, |v| v;
    f32, f32, "F", |v| v, |v| v;
    f64, f64, "D", |v| v, |v| v;
}

/// Arrays of everything that is an object in Java, element by element.
fn read_objects<T: Convert<Jni = sys::jobject>>(array: &JavaObject, what: &str) -> NativeResult<Vec<T>> {
    let (env, _) = vm::current()?;
    // SAFETY: Java passed an array of objects.
    unsafe {
        let raw = array.live()?;
        let length = jni_call!(env, GetArrayLength, raw);
        let mut out = Vec::with_capacity(length as usize);
        for i in 0..length {
            let element = jni_call!(env, GetObjectArrayElement, raw, i);
            check(env)?;
            let value = T::from_java(element, &format!("element {i} of {what}"));
            if !element.is_null() {
                jni_call!(env, DeleteLocalRef, element);
            }
            out.push(value?);
        }
        Ok(out)
    }
}

fn write_objects<T: Convert<Jni = sys::jobject>>(values: Vec<T>) -> NativeResult<JavaObject> {
    let (env, frame) = vm::current()?;
    let descriptor = T::descriptor();
    let class = registry::find_class(descriptor.strip_prefix('L').and_then(|d| d.strip_suffix(';')).unwrap_or(&descriptor))?;
    // SAFETY: a loaded class, new references, and elements of that class.
    unsafe {
        let raw = jni_call!(env, NewObjectArray, i32::try_from(values.len())?, class.as_raw(), std::ptr::null_mut());
        let array = JavaObject::adopt(error::non_null(env, raw)?, frame);
        for (i, value) in values.into_iter().enumerate() {
            let element = JavaObject::adopt(value.to_java()?, frame);
            jni_call!(env, SetObjectArrayElement, raw, i as i32, element.as_raw());
            check(env)?;
        }
        Ok(array)
    }
}

/// A reference of our own: that of a parameter belongs to the JVM and must not be deleted.
unsafe fn parameter(raw: sys::jobject) -> NativeResult<JavaObject> {
    let (env, frame) = vm::current()?;
    Ok(JavaObject::adopt(error::non_null(env, jni_call!(env, NewLocalRef, raw))?, frame))
}

impl Convert for String {
    type Jni = sys::jobject;
    fn descriptor() -> String {
        "Ljava/lang/String;".into()
    }
    unsafe fn from_java(raw: sys::jobject, what: &str) -> NativeResult<String> {
        JavaString::from_java(raw, what)?.to_rust()
    }
    fn to_java(self) -> NativeResult<sys::jobject> {
        JavaString::new(&self)?.to_java()
    }
    fn from_array(array: &JavaObject, what: &str) -> NativeResult<Vec<String>> {
        read_objects(array, what)
    }
    fn to_array(values: Vec<String>) -> NativeResult<JavaObject> {
        write_objects(values)
    }
}

impl<T: JavaType> Convert for T {
    type Jni = sys::jobject;
    fn descriptor() -> String {
        <T as JavaType>::descriptor().into_owned()
    }
    unsafe fn from_java(raw: sys::jobject, what: &str) -> NativeResult<T> {
        if raw.is_null() {
            return Err(is_null(what));
        }
        Ok(T::from_object(parameter(raw)?))
    }
    fn to_java(self) -> NativeResult<sys::jobject> {
        self.into_object().into_raw()
    }
    fn from_array(array: &JavaObject, what: &str) -> NativeResult<Vec<T>> {
        read_objects(array, what)
    }
    fn to_array(values: Vec<T>) -> NativeResult<JavaObject> {
        write_objects(values)
    }
}

impl<T: Convert<Jni = sys::jobject>> Convert for Option<T> {
    type Jni = sys::jobject;
    fn descriptor() -> String {
        T::descriptor()
    }
    unsafe fn from_java(raw: sys::jobject, what: &str) -> NativeResult<Option<T>> {
        if raw.is_null() {
            Ok(None)
        } else {
            T::from_java(raw, what).map(Some)
        }
    }
    fn to_java(self) -> NativeResult<sys::jobject> {
        self.map_or(Ok(std::ptr::null_mut()), T::to_java)
    }
    fn from_array(array: &JavaObject, what: &str) -> NativeResult<Vec<Option<T>>> {
        read_objects(array, what)
    }
    fn to_array(values: Vec<Option<T>>) -> NativeResult<JavaObject> {
        write_objects(values)
    }
}

impl<E: Convert> Convert for Vec<E> {
    type Jni = sys::jobject;
    fn descriptor() -> String {
        format!("[{}", E::descriptor())
    }
    unsafe fn from_java(raw: sys::jobject, what: &str) -> NativeResult<Vec<E>> {
        E::from_array(&JavaObject::from_java(raw, what)?, what)
    }
    fn to_java(self) -> NativeResult<sys::jobject> {
        E::to_array(self)?.into_raw()
    }
    fn from_array(array: &JavaObject, what: &str) -> NativeResult<Vec<Vec<E>>> {
        read_objects(array, what)
    }
    fn to_array(values: Vec<Vec<E>>) -> NativeResult<JavaObject> {
        write_objects(values)
    }
}

/// By reference: `&str`, `&[T]`, `&MinecraftServer` and references to native classes.
#[diagnostic::on_unimplemented(message = "`&{Self}` cannot be passed from Java")]
pub trait Borrowed {
    type Jni: JniValue;
    /// Owns what is borrowed during the call.
    type Held;
    #[doc(hidden)]
    fn descriptor() -> String;
    /// # Safety
    /// `raw` must be what Java passed for this type.
    #[doc(hidden)]
    unsafe fn receive(raw: Self::Jni, what: &str) -> NativeResult<Self::Held>;
    #[doc(hidden)]
    fn lend(held: &Self::Held) -> &Self;
}

macro_rules! borrowed {
    ($([$($p:tt)*] $t:ty, $held:ty;)+) => {
        $(impl $($p)* Borrowed for $t {
            type Jni = sys::jobject;
            type Held = $held;
            fn descriptor() -> String {
                <$held as Convert>::descriptor()
            }
            unsafe fn receive(raw: sys::jobject, what: &str) -> NativeResult<$held> {
                Convert::from_java(raw, what)
            }
            fn lend(held: &$held) -> &$t {
                held
            }
        })+
    };
}
borrowed! {
    [] str, String;
    [<E: Convert>] [E], Vec<E>;
    [<T: JavaType>] T, T;
}

/// What a native function can return.
#[diagnostic::on_unimplemented(
    message = "`{Self}` cannot be returned to Java",
    note = "return (), a type that Java can receive, or NativeResult of those"
)]
pub trait Output {
    type Jni: JniValue;
    #[doc(hidden)]
    fn descriptor() -> String;
    #[doc(hidden)]
    fn finish(self) -> NativeResult<Self::Jni>;
}

impl Output for () {
    type Jni = ();
    fn descriptor() -> String {
        "V".into()
    }
    fn finish(self) -> NativeResult<()> {
        Ok(())
    }
}

impl<T: Convert> Output for T {
    type Jni = T::Jni;
    fn descriptor() -> String {
        T::descriptor()
    }
    fn finish(self) -> NativeResult<T::Jni> {
        self.to_java()
    }
}

impl<T: Output, E: Into<NativeError>> Output for Result<T, E> {
    type Jni = T::Jni;
    fn descriptor() -> String {
        T::descriptor()
    }
    fn finish(self) -> NativeResult<T::Jni> {
        self.map_err(Into::into)?.finish()
    }
}

// ---------------------------------------------------------------- objects

pub use peer::{Ref, RefMut};

/// What a constructor can return: the object, or a Result with it.
#[doc(hidden)]
pub trait Constructed<T> {
    fn finish(self) -> NativeResult<T>;
}

impl<T: NativeClass> Constructed<T> for T {
    fn finish(self) -> NativeResult<T> {
        Ok(self)
    }
}

impl<T: NativeClass, E: Into<NativeError>> Constructed<T> for Result<T, E> {
    fn finish(self) -> NativeResult<T> {
        self.map_err(Into::into)
    }
}

/// Java creates, uses and destroys these on any thread, therefore they must be Send and Sync.
#[doc(hidden)]
pub fn create<T: NativeClass + Send + Sync>(value: impl Constructed<T>) -> NativeResult<i64> {
    Ok(peer::create(value.finish()?))
}

#[doc(hidden)]
pub fn destroy(handle: i64) -> NativeResult<()> {
    peer::destroy(handle);
    Ok(())
}

unsafe fn handle(raw: sys::jobject, what: &str) -> NativeResult<i64> {
    if raw.is_null() {
        return Err(is_null(what));
    }
    let (env, frame) = vm::current()?;
    // Generated Java classes are final and declare this field themselves.
    let class = JavaObject::adopt(jni_call!(env, GetObjectClass, raw), frame);
    let id = jni_call!(env, GetFieldID, class.as_raw(), c"nativeHandle".as_ptr(), c"J".as_ptr());
    check(env)?;
    Ok(jni_call!(env, GetLongField, raw, id))
}

/// # Safety
/// `raw` must be null or an object of the Java class of T.
#[doc(hidden)]
pub unsafe fn object<T: NativeClass + Send + Sync>(raw: sys::jobject, what: &str) -> NativeResult<Ref<T>> {
    Ref::new(handle(raw, what)?, T::JAVA_NAME)
}

/// # Safety
/// As for [`object`].
#[doc(hidden)]
pub unsafe fn object_mut<T: NativeClass + Send + Sync>(raw: sys::jobject, what: &str) -> NativeResult<RefMut<T>> {
    RefMut::new(handle(raw, what)?, T::JAVA_NAME)
}

/// "Lcom/example/Counter;"
#[doc(hidden)]
pub fn object_descriptor<T: NativeClass>() -> String {
    format!("L{};", T::JAVA_NAME.replace('.', "/"))
}

// ---------------------------------------------------------------- loading

/// A native class as the build saw it.
#[doc(hidden)]
pub struct Registration {
    /// "com/example/Counter"
    pub class: &'static str,
    pub methods: unsafe extern "C" fn(&mut Vec<NativeMethod>),
    /// Names and descriptors in the generated Java class.
    pub expected: &'static [(&'static str, &'static str)],
}

static BOOTSTRAP: Class<1> = Class::new("dev/nativebridge/NativeBridge");

/// Body of `JNI_OnLoad`.
///
/// # Safety
/// `vm` must be what Java passed to it.
#[doc(hidden)]
pub unsafe fn on_load(vm: *mut sys::JavaVM, classes: &[Registration], hook: Option<fn() -> NativeResult<()>>) -> sys::jint {
    vm::set_vm(vm);
    let env = vm::attached_env();
    if env.is_null() {
        return sys::JNI_ERR;
    }
    let version = boundary(env, || {
        // The Java side parks its class loaders and mappings before System.load, and they are collected here.
        // NativeBridge.load runs on this thread, so FindClass finds its class.
        let fingerprint = JavaString::new(crate::generated::FINGERPRINT)?;
        let context: JavaArray<JavaObject> =
            BOOTSTRAP.call_static(0, "handshake", "(Ljava/lang/String;)[Ljava/lang/Object;", &[(&fingerprint).into()])?;
        for loader in context.get(0)?.cast::<JavaArray<JavaObject>>()?.to_vec()? {
            registry::add_loader(&loader)?;
        }
        for line in context.get(1)?.cast::<JavaArray<JavaString>>()?.to_vec()? {
            registry::add_mapping(&line.to_rust()?)?;
        }
        for class in classes {
            register(class)?;
        }
        hook.map_or(Ok(()), |f| f())?;
        Ok(sys::JNI_VERSION_1_8)
    });
    if version == 0 {
        sys::JNI_ERR
    } else {
        version
    }
}

fn register(class: &Registration) -> NativeResult<()> {
    let mut methods = Vec::new();
    // SAFETY: the function that #[native_class] made for this class.
    unsafe { (class.methods)(&mut methods) };
    let mut names = Vec::new();
    for m in &methods {
        if !class.expected.iter().any(|(name, descriptor)| *name == m.name && *descriptor == m.descriptor) {
            let java: Vec<&str> = class.expected.iter().filter(|(name, _)| *name == m.name).map(|(_, d)| *d).collect();
            return Err(NativeError::link(
                ErrorKind::JniError,
                format!(
                    "{}.{} is {} in Rust, but {} in the generated Java class. Run generateNativeBridge again; if that does not \
                 help, write the types of this function without macros and aliases",
                    class.class,
                    m.name,
                    m.descriptor,
                    if java.is_empty() { "missing".into() } else { java.join(" or ") }
                ),
            ));
        }
        names.push((crate::member::to_modified_utf8(m.name)?, crate::member::to_modified_utf8(&registry::runtime_descriptor(&m.descriptor))?));
    }
    let table: Vec<sys::JNINativeMethod> = names
        .iter()
        .zip(&methods)
        .map(|((name, descriptor), m)| sys::JNINativeMethod {
            name: name.as_ptr().cast_mut(),
            signature: descriptor.as_ptr().cast_mut(),
            fnPtr: m.function,
        })
        .collect();
    let target = registry::find_class(class.class)?;
    let env = vm::env()?;
    // SAFETY: the macros derive descriptor and function from the same types.
    let status = unsafe { jni_call!(env, RegisterNatives, target.as_raw(), table.as_ptr(), table.len() as i32) };
    check(env)?;
    if status != sys::JNI_OK {
        return Err(NativeError::link(ErrorKind::JniError, format!("RegisterNatives failed for {}", class.class)));
    }
    Ok(())
}
