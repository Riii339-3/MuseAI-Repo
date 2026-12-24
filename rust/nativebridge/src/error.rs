//! Errors in both directions.

use crate::object::JavaObject;
use crate::reference::Global;
use crate::registry;
use crate::string::JavaString;
use crate::vm::{current, jni_call};
use jni::sys;
use std::any::Any;
use std::fmt;

/// Result of everything that involves Java.
pub type NativeResult<T = ()> = Result<T, NativeError>;

/// What went wrong, see [`NativeError::kind`].
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[non_exhaustive]
pub enum ErrorKind {
    /// A class of the generated API does not exist at run time.
    ClassNotFound,
    /// The class has no such field, or one of another type.
    FieldNotFound,
    /// The class has no such method, or one with other parameters.
    MethodNotFound,
    ConstructorNotFound,
    /// An object is not an instance of the class it was used as.
    TypeMismatch,
    /// Null where an object is needed.
    NullReference,
    /// Java does not allow this, for example writing a final field.
    AccessDenied,
    ArrayIndexOutOfBounds,
    /// Java code threw an exception, see [`NativeError::exception`]. Whatever class it has, it is this kind.
    JavaException,
    /// The JVM cannot be used as intended: an object used after its native call, a thread that is ending,
    /// an error of the `jni` crate.
    JniError,
    /// A panic in Rust, on its way to Java.
    NativePanic,
    /// Made by the project itself, with [`NativeError::new`], [`NativeError::throw`] or from another error.
    Other,
}

/// Why a call failed. Returned from a native method it becomes a Java exception.
///
/// Every `std` error converts into it with `?`. For that reason it does not implement
/// `std::error::Error` itself.
pub struct NativeError(Box<Kind>);

enum Kind {
    Java(JavaException),
    /// Class name with dots, message.
    Throw(ErrorKind, String, String),
    Rust(Box<dyn std::error::Error + Send + Sync>),
}

impl NativeError {
    /// Becomes a `RuntimeException` in Java.
    pub fn new(message: impl Into<String>) -> NativeError {
        NativeError::throw("java.lang.RuntimeException", message)
    }

    /// Becomes an exception of this class, which needs a constructor that takes a String.
    pub fn throw(class: impl Into<String>, message: impl Into<String>) -> NativeError {
        NativeError::of(ErrorKind::Other, class, message)
    }

    pub(crate) fn of(kind: ErrorKind, class: impl Into<String>, message: impl Into<String>) -> NativeError {
        NativeError(Box::new(Kind::Throw(kind, class.into(), message.into())))
    }

    pub(crate) fn null(message: impl Into<String>) -> NativeError {
        NativeError::of(ErrorKind::NullReference, "java.lang.NullPointerException", message)
    }

    pub(crate) fn link(kind: ErrorKind, message: impl Into<String>) -> NativeError {
        NativeError::of(kind, "java.lang.LinkageError", message)
    }

    pub(crate) fn expired(message: impl Into<String>) -> NativeError {
        NativeError::of(ErrorKind::JniError, "java.lang.IllegalStateException", message)
    }

    pub(crate) fn cast(message: impl Into<String>) -> NativeError {
        NativeError::of(ErrorKind::TypeMismatch, "java.lang.ClassCastException", message)
    }

    /// What went wrong, to react to it: `if error.kind() == ErrorKind::NullReference { .. }`.
    pub fn kind(&self) -> ErrorKind {
        match &*self.0 {
            Kind::Java(_) => ErrorKind::JavaException,
            Kind::Throw(kind, ..) => *kind,
            Kind::Rust(e) if e.is::<jni::errors::Error>() => ErrorKind::JniError,
            Kind::Rust(_) => ErrorKind::Other,
        }
    }

    /// The Java exception, if one was thrown by Java.
    pub fn exception(&self) -> Option<&JavaException> {
        match &*self.0 {
            Kind::Java(e) => Some(e),
            _ => None,
        }
    }

    /// Name of the Java class this error has, or will have when it reaches Java.
    pub fn java_class(&self) -> &str {
        match &*self.0 {
            Kind::Java(e) => &e.class,
            Kind::Throw(_, class, _) => class,
            Kind::Rust(_) => "java.lang.RuntimeException",
        }
    }
}

impl fmt::Display for NativeError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match &*self.0 {
            Kind::Java(e) => e.fmt(f),
            Kind::Throw(_, _, message) => f.write_str(message),
            Kind::Rust(e) => {
                e.fmt(f)?;
                let mut source = e.source();
                while let Some(e) = source {
                    write!(f, ": {e}")?;
                    source = e.source();
                }
                Ok(())
            }
        }
    }
}

impl fmt::Debug for NativeError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{}: {}", self.java_class(), self)
    }
}

impl<E: std::error::Error + Send + Sync + 'static> From<E> for NativeError {
    fn from(error: E) -> NativeError {
        NativeError(Box::new(Kind::Rust(Box::new(error))))
    }
}

/// An exception thrown by Java.
pub struct JavaException {
    throwable: Global<JavaObject>,
    class: String,
    text: String,
}

impl JavaException {
    /// The `Throwable`.
    pub fn throwable(&self) -> &JavaObject {
        &self.throwable
    }
}

impl fmt::Display for JavaException {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.text)
    }
}

/// Turns a pending Java exception into an error.
pub(crate) fn check(env: *mut sys::JNIEnv) -> NativeResult<()> {
    // SAFETY: called with the environment of this thread.
    if unsafe { jni_call!(env, ExceptionCheck) } == 0 {
        Ok(())
    } else {
        Err(take(env))
    }
}

/// The pending exception, no longer pending.
#[cold]
fn take(env: *mut sys::JNIEnv) -> NativeError {
    // SAFETY: as above; ExceptionOccurred returns a new local reference.
    let thrown = unsafe {
        let raw = jni_call!(env, ExceptionOccurred);
        jni_call!(env, ExceptionClear);
        match current() {
            Ok((_, frame)) => JavaObject::adopt(raw, frame),
            Err(e) => return e,
        }
    };
    // Reading the text runs Java code that may throw again. That must not hide the first exception.
    let class = thrown.get_class().and_then(|c| c.get_name()).unwrap_or_else(|_| "java.lang.Throwable".into());
    let text = thrown.to_java_string().and_then(|s| s.to_rust()).unwrap_or_else(|_| class.clone());
    match Global::new(&thrown) {
        Ok(throwable) => NativeError(Box::new(Kind::Java(JavaException { throwable, class, text }))),
        Err(e) => e,
    }
}

/// Makes the error the pending exception of this thread.
pub(crate) fn throw(env: *mut sys::JNIEnv, error: &NativeError) {
    if let Kind::Java(e) = &*error.0 {
        // SAFETY: a throwable that Java threw before.
        unsafe { jni_call!(env, Throw, e.throwable.as_raw()) };
        return;
    }
    let message = error.to_string();
    if create(env, error.java_class(), &message).is_err() {
        // Out of memory, or the class does not exist or has no such constructor.
        let text = format!("{}: {message}", error.java_class());
        if create(env, "java.lang.RuntimeException", &text).is_err() {
            // SAFETY: both are zero terminated.
            unsafe {
                let class = jni_call!(env, FindClass, c"java/lang/Error".as_ptr());
                if !class.is_null() {
                    jni_call!(env, ThrowNew, class, c"error in native code".as_ptr());
                }
            }
        }
    }
}

fn create(env: *mut sys::JNIEnv, class: &str, message: &str) -> NativeResult<()> {
    let class = registry::find_class(&class.replace('.', "/"))?;
    let text = JavaString::new(message)?;
    // SAFETY: the class is loaded and the constructor takes one String.
    unsafe {
        let constructor = jni_call!(env, GetMethodID, class.as_raw(), c"<init>".as_ptr(), c"(Ljava/lang/String;)V".as_ptr());
        check(env)?;
        let raw = jni_call!(env, NewObjectA, class.as_raw(), constructor, &sys::jvalue { l: text.as_raw() });
        check(env)?;
        let object = JavaObject::adopt(raw, current()?.1);
        if jni_call!(env, Throw, object.as_raw()) != 0 {
            return Err(NativeError::link(ErrorKind::JniError, "not a Throwable"));
        }
    }
    Ok(())
}

pub(crate) fn from_panic(payload: Box<dyn Any + Send>) -> NativeError {
    let message = match payload.downcast::<String>() {
        Ok(text) => *text,
        Err(payload) => match payload.downcast::<&'static str>() {
            Ok(text) => (*text).to_owned(),
            Err(other) => {
                std::mem::forget(other); // dropping an unknown value could panic again
                "unknown reason".to_owned()
            }
        },
    };
    NativeError::of(ErrorKind::NativePanic, "java.lang.RuntimeException", format!("Rust panic: {message}"))
}

/// Fails for null, which JNI functions return together with an exception.
pub(crate) fn non_null<T>(env: *mut sys::JNIEnv, raw: *mut T) -> NativeResult<*mut T> {
    if raw.is_null() {
        check(env)?;
        return Err(NativeError::of(ErrorKind::JniError, "java.lang.RuntimeException", "out of memory in Java"));
    }
    Ok(raw)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn kinds() {
        assert_eq!(NativeError::null("a").kind(), ErrorKind::NullReference);
        assert_eq!(NativeError::new("a").kind(), ErrorKind::Other);
        assert_eq!(NativeError::from("x".parse::<i32>().unwrap_err()).kind(), ErrorKind::Other);
        assert_eq!(NativeError::from(jni::errors::Error::JavaException).kind(), ErrorKind::JniError);
        assert_eq!(from_panic(Box::new("a")).kind(), ErrorKind::NativePanic);
    }
}
