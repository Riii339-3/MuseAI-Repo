//! References to Java objects and the relation between their types.

use crate::error::{NativeError, NativeResult};
use crate::member::{Class, Return, Value};
use crate::reference::Global;
use crate::registry;
use crate::string::JavaString;
use crate::vm::{current, env, env_for_delete, is_alive, jni_call, GLOBAL};
use jni::sys;
use std::borrow::Cow;
use std::fmt;
use std::marker::PhantomData;
use std::mem::ManuallyDrop;

/// Any Java object, or null.
///
/// Owns a JNI local reference and deletes it when dropped. It belongs to one thread and to the native call
/// it was created in. Rust cannot see that end coming, for example when the value is moved into a
/// `thread_local!`, so it is checked: later use fails with an `IllegalStateException`.
#[repr(transparent)]
pub struct JavaObject(Reference);

struct Reference {
    raw: sys::jobject,
    frame: u64,
    /// Neither Send nor Sync.
    _thread: PhantomData<*const ()>,
}

/// A class that Java knows. Implemented by the generated classes and the built-in ones.
///
/// # Safety
/// The type must be `repr(transparent)` around a [`JavaObject`], and [`JavaType::jclass`] must return the
/// class it stands for.
pub unsafe trait JavaType: Sized {
    /// "Ljava/lang/String;", with compile-time names.
    fn descriptor() -> Cow<'static, str>;

    /// The class, loaded on first use.
    #[doc(hidden)]
    fn jclass() -> NativeResult<JavaObject>;

    /// This value as a plain object.
    fn as_object(&self) -> &JavaObject {
        // SAFETY: repr(transparent).
        unsafe { &*(self as *const Self).cast() }
    }

    #[doc(hidden)]
    fn into_object(self) -> JavaObject {
        let this = ManuallyDrop::new(self);
        // SAFETY: repr(transparent), and the original is not dropped.
        unsafe { std::ptr::read((&raw const *this).cast()) }
    }

    /// # Safety
    /// The object must be null or an instance of this class.
    #[doc(hidden)]
    unsafe fn from_object(object: JavaObject) -> Self {
        let object = ManuallyDrop::new(object);
        std::ptr::read((&raw const *object).cast())
    }

    /// `None` for null.
    fn optional(self) -> Option<Self> {
        if self.as_object().is_null() {
            None
        } else {
            Some(self)
        }
    }

    /// Java's `instanceof`. False for null.
    fn instance_of<T: JavaType>(&self) -> NativeResult<bool> {
        let raw = self.as_object().live()?;
        if raw.is_null() {
            return Ok(false);
        }
        let class = T::jclass()?;
        // SAFETY: a live reference and a loaded class.
        Ok(unsafe { jni_call!(env()?, IsInstanceOf, raw, class.as_raw()) } != 0)
    }

    /// Java's cast: another reference to the same object. Null can be cast to everything.
    fn cast<T: JavaType>(&self) -> NativeResult<T> {
        let object = self.as_object();
        if object.is_null() || self.instance_of::<T>()? {
            // SAFETY: just checked.
            return Ok(unsafe { T::from_object(object.clone()) });
        }
        Err(NativeError::cast(format!("{} is not a {}", object.get_class()?.get_name()?, class_name::<T>())))
    }

    /// Keeps the object beyond this call and for other threads.
    fn to_global(&self) -> NativeResult<Global<Self>> {
        Global::new(self)
    }
}

/// `T: Is<U>` if Java accepts a T where it wants a U.
///
/// # Safety
/// It must be true.
#[diagnostic::on_unimplemented(message = "in Java, `{Self}` is not a `{T}`")]
pub unsafe trait Is<T>: JavaType {}

// SAFETY: every reference is an Object.
unsafe impl<T: JavaType> Is<JavaObject> for T {}

/// "java.lang.String"
pub(crate) fn class_name<T: JavaType>() -> String {
    let descriptor = T::descriptor();
    descriptor.strip_prefix('L').and_then(|d| d.strip_suffix(';')).unwrap_or(&descriptor).replace('/', ".")
}

/// Whether a class exists at run time. Dependencies that are `compileOnly` in Gradle may be missing.
pub fn is_available<T: JavaType>() -> bool {
    T::jclass().is_ok()
}

// SAFETY: transparent, and everything is an Object.
unsafe impl JavaType for JavaObject {
    fn descriptor() -> Cow<'static, str> {
        "Ljava/lang/Object;".into()
    }

    fn jclass() -> NativeResult<JavaObject> {
        OBJECT.get()
    }
}

static OBJECT: Class<4> = Class::new("java/lang/Object");

impl JavaObject {
    /// Takes over a local reference.
    ///
    /// # Safety
    /// `raw` must be null or a local reference of that frame, or a global one with the number for those.
    pub(crate) unsafe fn adopt(raw: sys::jobject, frame: u64) -> JavaObject {
        JavaObject(Reference { raw, frame, _thread: PhantomData })
    }

    /// Takes over a local reference, for example one made with [`crate::with_jni`].
    ///
    /// # Safety
    /// `raw` must be null or a local reference created in the current native call, and nobody else may
    /// delete it.
    pub unsafe fn from_raw(raw: sys::jobject) -> NativeResult<JavaObject> {
        Ok(JavaObject::adopt(raw, current()?.1))
    }

    /// Null.
    pub fn null() -> JavaObject {
        // SAFETY: null needs no frame.
        unsafe { JavaObject::adopt(std::ptr::null_mut(), GLOBAL) }
    }

    pub fn is_null(&self) -> bool {
        self.0.raw.is_null()
    }

    /// The JNI reference. Valid as long as this value, but not after the end of the native call.
    pub fn as_raw(&self) -> sys::jobject {
        self.0.raw
    }

    /// For the `jni` crate, see [`crate::with_jni`].
    pub fn as_jobject(&self) -> NativeResult<ManuallyDrop<jni::objects::JObject<'_>>> {
        // SAFETY: checked to be alive, and not deleted while borrowed.
        Ok(ManuallyDrop::new(unsafe { jni::objects::JObject::from_raw(self.live()?) }))
    }

    /// Gives the reference to Java as a return value.
    pub(crate) fn into_raw(self) -> NativeResult<sys::jobject> {
        self.live()?;
        Ok(ManuallyDrop::new(self).0.raw)
    }

    /// The reference, or an error if its native call is over.
    pub(crate) fn live(&self) -> NativeResult<sys::jobject> {
        if is_alive(self.0.frame) || self.is_null() {
            Ok(self.0.raw)
        } else {
            Err(NativeError::expired("this Java object belongs to a native call that has ended, keep a Global instead"))
        }
    }

    /// True if both are the same object, like `==` in Java.
    pub fn is_same(&self, other: &impl JavaType) -> NativeResult<bool> {
        // SAFETY: both are alive.
        Ok(unsafe { jni_call!(env()?, IsSameObject, self.live()?, other.as_object().live()?) } != 0)
    }

    pub fn get_class(&self) -> NativeResult<JavaClass> {
        OBJECT.call(self, 0, "getClass", "()Ljava/lang/Class;", &[])
    }

    pub fn equals(&self, other: impl crate::Arg<JavaObject>) -> NativeResult<bool> {
        let other = other.pass()?;
        OBJECT.call(self, 1, "equals", "(Ljava/lang/Object;)Z", &[other.value()])
    }

    pub fn hash_code(&self) -> NativeResult<i32> {
        OBJECT.call(self, 2, "hashCode", "()I", &[])
    }

    /// `toString()`. For a Rust `String` use `to_string()`, which writes failures into the text.
    pub fn to_java_string(&self) -> NativeResult<JavaString> {
        OBJECT.call(self, 3, "toString", "()Ljava/lang/String;", &[])
    }

    /// Calls a method that was not generated. With a mapping file, the name is the one at run time; classes in the
    /// descriptor have their compile-time names.
    ///
    /// # Safety
    /// `R` and the arguments must be what the descriptor says.
    pub unsafe fn call<R: Return>(&self, name: &str, descriptor: &str, arguments: &[Value]) -> NativeResult<R> {
        crate::member::call_dynamic(self, name, descriptor, arguments)
    }

    /// Reads a field that was not generated.
    ///
    /// # Safety
    /// `R` must be what the descriptor says.
    pub unsafe fn get_field<R: Return>(&self, name: &str, descriptor: &str) -> NativeResult<R> {
        crate::member::field_dynamic(self, name, descriptor)
    }

    /// Writes a field that was not generated. Fails with [`crate::ErrorKind::AccessDenied`] if it is final.
    ///
    /// # Safety
    /// The value must be what the descriptor says.
    pub unsafe fn set_field(&self, name: &str, descriptor: &str, value: impl Into<Value>) -> NativeResult<()> {
        crate::member::set_field_dynamic(self, name, descriptor, value.into())
    }
}

/// Another reference to the same object.
impl Clone for JavaObject {
    fn clone(&self) -> JavaObject {
        let raw = self.live().unwrap_or(self.0.raw);
        match current() {
            // SAFETY: a live reference; the new one belongs to the current frame.
            Ok((env, frame)) if is_alive(self.0.frame) => unsafe { JavaObject::adopt(jni_call!(env, NewLocalRef, raw), frame) },
            // Still expired, and its drop does nothing.
            _ => unsafe { JavaObject::adopt(raw, self.0.frame) },
        }
    }
}

impl Drop for Reference {
    fn drop(&mut self) {
        // Global references are deleted by their owner.
        if self.raw.is_null() || self.frame == GLOBAL {
            return;
        }
        let env = env_for_delete(self.frame);
        if !env.is_null() {
            // SAFETY: a local reference of a frame that still exists. Allowed with a pending exception.
            unsafe { jni_call!(env, DeleteLocalRef, self.raw) };
        }
    }
}

impl fmt::Display for JavaObject {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        if self.is_null() {
            return f.write_str("null");
        }
        match self.to_java_string().and_then(|s| s.optional().map_or(Ok("null".into()), |s| s.to_rust())) {
            Ok(text) => f.write_str(&text),
            Err(e) => write!(f, "<{e:?}>"),
        }
    }
}

impl fmt::Debug for JavaObject {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        fmt::Display::fmt(self, f)
    }
}

/// Implements what all classes around a JavaObject have in common.
#[doc(hidden)]
#[macro_export]
macro_rules! java_type {
    ($name:ident $(<$($p:ident),+>)?, $parent:ty, $descriptor:expr, $class:expr) => {
        // SAFETY: the callers define transparent wrappers.
        unsafe impl $(<$($p: $crate::JavaType),+>)? $crate::JavaType for $name $(<$($p),+>)? {
            fn descriptor() -> ::std::borrow::Cow<'static, str> { ::std::borrow::Cow::Borrowed($descriptor) }
            fn jclass() -> $crate::NativeResult<$crate::JavaObject> { $class.get() }
        }
        $crate::java_value!($name $(<$($p),+>)?, $parent);
    };
}

#[doc(hidden)]
#[macro_export]
macro_rules! java_value {
    ($name:ident $(<$($p:ident),+>)?, $parent:ty) => {
        impl $(<$($p),+>)? ::core::ops::Deref for $name $(<$($p),+>)? {
            type Target = $parent;
            #[inline]
            fn deref(&self) -> &$parent { &self.0 }
        }
        impl $(<$($p: $crate::JavaType),+>)? ::core::clone::Clone for $name $(<$($p),+>)? {
            #[inline]
            fn clone(&self) -> Self {
                // SAFETY: the same object has the same class.
                unsafe { $crate::JavaType::from_object($crate::JavaType::as_object(self).clone()) }
            }
        }
        impl $(<$($p: $crate::JavaType),+>)? ::core::fmt::Display for $name $(<$($p),+>)? {
            #[inline]
            fn fmt(&self, f: &mut ::core::fmt::Formatter<'_>) -> ::core::fmt::Result {
                ::core::fmt::Display::fmt($crate::JavaType::as_object(self), f)
            }
        }
        impl $(<$($p: $crate::JavaType),+>)? ::core::fmt::Debug for $name $(<$($p),+>)? {
            #[inline]
            fn fmt(&self, f: &mut ::core::fmt::Formatter<'_>) -> ::core::fmt::Result {
                ::core::fmt::Display::fmt($crate::JavaType::as_object(self), f)
            }
        }
        $crate::java_argument!($name $(<$($p),+>)?);
    };
}

/// A `java.lang.Class`.
#[repr(transparent)]
pub struct JavaClass(JavaObject);

static CLASS: Class<1> = Class::new("java/lang/Class");
java_type!(JavaClass, JavaObject, "Ljava/lang/Class;", CLASS);
// SAFETY: itself.
unsafe impl Is<JavaClass> for JavaClass {}

impl JavaClass {
    /// The class with this name ("com.example.Thing"), found like all generated classes.
    pub fn for_name(name: &str) -> NativeResult<JavaClass> {
        Ok(JavaClass(registry::find_class(&name.replace('.', "/"))?.clone()))
    }

    /// The class a Rust type stands for.
    pub fn of<T: JavaType>() -> NativeResult<JavaClass> {
        Ok(JavaClass(T::jclass()?.clone()))
    }

    /// "java.util.List"
    pub fn get_name(&self) -> NativeResult<String> {
        let name: JavaString = CLASS.call(self, 0, "getName", "()Ljava/lang/String;", &[])?;
        name.to_rust()
    }

    /// Calls a static method that was not generated.
    ///
    /// # Safety
    /// `R` and the arguments must be what the descriptor says.
    pub unsafe fn call_static<R: Return>(&self, name: &str, descriptor: &str, arguments: &[Value]) -> NativeResult<R> {
        crate::member::call_static_dynamic(self, name, descriptor, arguments)
    }

    /// Reads a static field that was not generated.
    ///
    /// # Safety
    /// `R` must be what the descriptor says.
    pub unsafe fn get_static_field<R: Return>(&self, name: &str, descriptor: &str) -> NativeResult<R> {
        crate::member::static_field_dynamic(self, name, descriptor)
    }

    /// Writes a static field that was not generated. Fails with [`crate::ErrorKind::AccessDenied`] if it is final.
    ///
    /// # Safety
    /// The value must be what the descriptor says.
    pub unsafe fn set_static_field(&self, name: &str, descriptor: &str, value: impl Into<Value>) -> NativeResult<()> {
        crate::member::set_static_field_dynamic(self, name, descriptor, value.into())
    }
}
