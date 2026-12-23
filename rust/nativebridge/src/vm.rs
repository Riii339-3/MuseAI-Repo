//! The JVM, the current thread's JNI environment and the lifetime of local references.

use crate::error::{NativeError, NativeResult};
use jni::sys;
use std::cell::{Cell, RefCell};
use std::ptr::null_mut;
use std::sync::OnceLock;

static VM: OnceLock<jni::JavaVM> = OnceLock::new();

/// Owner of local references. Each has a number that this thread never uses again.
struct Frame {
    id: u64,
    /// Null for the bottom frame of a thread that Rust attached: its environment has to be looked up,
    /// because the thread is detached before the last thread-local values are dropped.
    env: *mut sys::JNIEnv,
}

thread_local! {
    static FRAMES: RefCell<Vec<Frame>> = const { RefCell::new(Vec::new()) };
    static LAST_ID: Cell<u64> = const { Cell::new(GLOBAL) };
}

/// Frame number of global references, which never end.
pub(crate) const GLOBAL: u64 = 0;

/// Calls a JNI function.
macro_rules! jni_call {
    ($env:expr, $name:ident $(, $arg:expr)* $(,)?) => {{
        let env: *mut ::jni::sys::JNIEnv = $env;
        // Every JVM fills in the whole table.
        ((**env).$name.unwrap_unchecked())(env $(, $arg)*)
    }};
}
pub(crate) use jni_call;

pub(crate) fn set_vm(vm: *mut sys::JavaVM) {
    // SAFETY: the pointer comes from JNI_OnLoad.
    if let Ok(vm) = unsafe { jni::JavaVM::from_raw(vm) } {
        let _ = VM.set(vm);
    }
}

fn vm() -> NativeResult<&'static jni::JavaVM> {
    VM.get().ok_or_else(|| NativeError::expired("Java is not available: the library was not loaded with NativeBridge.load"))
}

/// The environment if this thread is attached to the JVM, without attaching it.
pub(crate) fn attached_env() -> *mut sys::JNIEnv {
    VM.get().and_then(|vm| vm.get_env().ok()).map_or(null_mut(), |env| env.get_raw())
}

fn next_id() -> u64 {
    LAST_ID.with(|last| {
        last.set(last.get() + 1);
        last.get()
    })
}

/// Environment and number of the innermost frame. A thread started by Rust is attached first.
pub(crate) fn current() -> NativeResult<(*mut sys::JNIEnv, u64)> {
    match FRAMES.with(|f| f.borrow().last().map(|f| (f.env, f.id))) {
        Some((env, id)) if !env.is_null() => Ok((env, id)),
        Some((_, id)) => match attached_env() {
            env if env.is_null() => Err(NativeError::expired("this thread is ending and no longer attached to Java")),
            env => Ok((env, id)),
        },
        None => {
            if !attached_env().is_null() {
                return Err(NativeError::expired(
                    "this code was called from Java, but not through NativeBridge: wrap it in nativebridge::scope",
                ));
            }
            // As a daemon, so that the JVM can exit while the thread runs. Detached when the thread ends.
            vm()?.attach_current_thread_as_daemon()?;
            let id = next_id();
            FRAMES.with(|f| f.borrow_mut().push(Frame { id, env: null_mut() }));
            Ok((attached_env(), id))
        }
    }
}

pub(crate) fn env() -> NativeResult<*mut sys::JNIEnv> {
    current().map(|c| c.0)
}

/// Environment for deleting a reference of this frame; null if the frame has ended and Java already did.
pub(crate) fn env_for_delete(frame: u64) -> *mut sys::JNIEnv {
    let alive = FRAMES.try_with(|f| f.try_borrow().is_ok_and(|f| find(&f, frame))).unwrap_or(false);
    if alive { current().map_or(null_mut(), |c| c.0) } else { null_mut() }
}

fn find(frames: &[Frame], id: u64) -> bool {
    frames.last().is_some_and(|f| f.id == id) || frames.binary_search_by_key(&id, |f| f.id).is_ok()
}

pub(crate) fn is_alive(frame: u64) -> bool {
    frame == GLOBAL || FRAMES.with(|f| find(&f.borrow(), frame))
}

/// A frame that ends when this is dropped.
pub(crate) struct Entered(());

impl Entered {
    /// # Safety
    /// `env` must belong to this thread and stay valid until the drop, and local references created in
    /// between must stay valid until then.
    pub(crate) unsafe fn new(env: *mut sys::JNIEnv) -> Entered {
        let id = next_id();
        FRAMES.with(|f| f.borrow_mut().push(Frame { id, env }));
        Entered(())
    }
}

impl Drop for Entered {
    fn drop(&mut self) {
        FRAMES.with(|f| f.borrow_mut().pop());
    }
}

/// Runs code whose Java objects are released at the end, even if they were not dropped.
///
/// Needed in two places: in a function that Java calls directly because it was registered by hand, and in
/// threads that run for a long time and keep objects in places that are never cleaned up. Objects created
/// inside cannot be used afterwards; use [`crate::Global`] or [`crate::JavaType::to_global`] for those.
pub fn scope<R>(body: impl FnOnce() -> NativeResult<R>) -> NativeResult<R> {
    const CAPACITY: sys::jint = 16;
    struct Popped(*mut sys::JNIEnv);
    impl Drop for Popped {
        fn drop(&mut self) {
            // SAFETY: pushed below, on this thread.
            unsafe { jni_call!(self.0, PopLocalFrame, null_mut()) };
        }
    }
    let env = match attached_env() {
        env if env.is_null() => current()?.0,
        env => env,
    };
    // SAFETY: the environment is that of this thread. Drop order: first our frame ends, then that of the JVM.
    unsafe {
        if jni_call!(env, PushLocalFrame, CAPACITY) != 0 {
            crate::error::check(env)?;
        }
        let _popped = Popped(env);
        let _entered = Entered::new(env);
        body()
    }
}

/// Gives access to the `jni` crate, for everything the generated classes do not cover.
///
/// Get the `JObject` of a typed value with [`crate::JavaObject::as_jobject`].
pub fn with_jni<R>(body: impl FnOnce(&mut jni::JNIEnv<'_>) -> jni::errors::Result<R>) -> NativeResult<R> {
    let raw = env()?;
    // SAFETY: valid for this thread and call.
    let result = unsafe { jni::JNIEnv::from_raw(raw) }.and_then(|mut env| body(&mut env));
    crate::error::check(raw)?; // jni leaves exceptions pending
    Ok(result?)
}
