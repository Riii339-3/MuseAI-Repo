//! References that outlive a native call.

use crate::error::{check, non_null, NativeResult};
use crate::object::{JavaObject, JavaType};
use crate::vm::{current, env, jni_call, GLOBAL};
use jni::sys;
use std::fmt;
use std::marker::PhantomData;
use std::ops::Deref;

/// Keeps a Java object alive until dropped, on any thread. Use it like the object itself.
///
/// Java's garbage collector does not see through it: an object that refers back to Rust code holding a
/// `Global` to it stays forever. See [`Weak`].
pub struct Global<T: JavaType>(T);

// SAFETY: JNI allows global references on every thread. Only `&T` is handed out, and all operations on it
// use the environment of the calling thread.
unsafe impl<T: JavaType> Send for Global<T> {}
unsafe impl<T: JavaType> Sync for Global<T> {}

impl<T: JavaType> Global<T> {
    pub fn new(object: &T) -> NativeResult<Global<T>> {
        let env = env()?;
        let raw = object.as_object().live()?;
        // SAFETY: a live reference of a T.
        unsafe {
            let global = if raw.is_null() { raw } else { non_null(env, jni_call!(env, NewGlobalRef, raw))? };
            Ok(Global(T::from_object(JavaObject::adopt(global, GLOBAL))))
        }
    }

    /// A reference for the current call.
    pub fn to_local(&self) -> T {
        // SAFETY: the same object.
        unsafe { T::from_object(self.0.as_object().clone()) }
    }
}

impl<T: JavaType> Deref for Global<T> {
    type Target = T;
    fn deref(&self) -> &T {
        &self.0
    }
}

impl<T: JavaType> Drop for Global<T> {
    fn drop(&mut self) {
        if let (Ok(env), false) = (env_anywhere(), self.0.as_object().is_null()) {
            // SAFETY: created in `new` and not used any more.
            unsafe { jni_call!(env, DeleteGlobalRef, self.0.as_object().as_raw()) };
        }
    }
}

impl<T: JavaType> fmt::Debug for Global<T> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        fmt::Display::fmt(self.0.as_object(), f)
    }
}

/// Also works on a Java thread outside of any NativeBridge call; deleting needs no frame.
fn env_anywhere() -> NativeResult<*mut sys::JNIEnv> {
    let attached = crate::vm::attached_env();
    if attached.is_null() {
        env()
    } else {
        Ok(attached)
    }
}

/// Refers to a Java object without keeping it alive.
pub struct Weak<T: JavaType>(sys::jobject, PhantomData<T>);

// SAFETY: as for Global; nothing but the reference is stored.
unsafe impl<T: JavaType> Send for Weak<T> {}
unsafe impl<T: JavaType> Sync for Weak<T> {}

impl<T: JavaType> Weak<T> {
    pub fn new(object: &T) -> NativeResult<Weak<T>> {
        let env = env()?;
        let raw = object.as_object().live()?;
        // SAFETY: a live reference.
        let weak = if raw.is_null() { raw } else { non_null(env, unsafe { jni_call!(env, NewWeakGlobalRef, raw) })? };
        Ok(Weak(weak, PhantomData))
    }

    /// The object, or `None` if it was garbage collected.
    pub fn upgrade(&self) -> NativeResult<Option<T>> {
        let (env, frame) = current()?;
        if self.0.is_null() {
            return Ok(None);
        }
        // SAFETY: created in `new` from a T.
        let object = unsafe { T::from_object(JavaObject::adopt(jni_call!(env, NewLocalRef, self.0), frame)) };
        check(env)?;
        Ok(object.optional())
    }
}

impl<T: JavaType> Drop for Weak<T> {
    fn drop(&mut self) {
        if let (Ok(env), false) = (env_anywhere(), self.0.is_null()) {
            // SAFETY: created in `new`.
            unsafe { jni_call!(env, DeleteWeakGlobalRef, self.0) };
        }
    }
}
