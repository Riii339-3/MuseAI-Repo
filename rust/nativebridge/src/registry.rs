//! Class loaders, the mapping from compile-time to run-time names, and the classes found so far.

use crate::error::{check, non_null, NativeError, NativeResult};
use crate::object::JavaObject;
use crate::vm::{current, env, jni_call};
use jni::sys;
use std::borrow::Cow;
use std::collections::HashMap;
use std::ffi::CString;
use std::ptr::null_mut;
use std::sync::{PoisonError, RwLock, RwLockReadGuard};

/// A global reference that is never deleted.
#[derive(Clone, Copy)]
struct Forever(sys::jobject);
// SAFETY: global references are valid on every thread.
unsafe impl Send for Forever {}
unsafe impl Sync for Forever {}

#[derive(Default)]
struct Registry {
    loaders: Vec<Forever>,
    class_names: HashMap<String, String>,
    /// "owner\tname\tdescriptor", all with compile-time names, to the run-time name.
    member_names: HashMap<String, String>,
    /// By run-time name.
    classes: HashMap<String, Forever>,
}

static REGISTRY: RwLock<Option<Registry>> = RwLock::new(None);

fn read() -> RwLockReadGuard<'static, Option<Registry>> {
    REGISTRY.read().unwrap_or_else(PoisonError::into_inner)
}

fn update<R>(change: impl FnOnce(&mut Registry) -> R) -> R {
    change(REGISTRY.write().unwrap_or_else(PoisonError::into_inner).get_or_insert_with(Registry::default))
}

pub(crate) fn add_loader(loader: sys::jobject) -> NativeResult<()> {
    if !loader.is_null() {
        let env = env()?;
        // SAFETY: a live reference.
        let global = Forever(non_null(env, unsafe { jni_call!(env, NewGlobalRef, loader) })?);
        update(|r| r.loaders.push(global));
    }
    Ok(())
}

/// One line of mappings.tsv: C, compile class, runtime class; or M / F, compile owner, name, descriptor, runtime name.
pub(crate) fn add_mapping(line: &str) -> NativeResult<()> {
    let fields: Vec<&str> = line.split('\t').collect();
    match fields[..] {
        ["C", compile, runtime] => update(|r| r.class_names.insert(compile.into(), runtime.into())),
        ["M" | "F", owner, name, descriptor, runtime] => update(|r| r.member_names.insert(format!("{owner}\t{name}\t{descriptor}"), runtime.into())),
        [""] => None,
        _ => return Err(NativeError::link(format!("malformed mapping line: {line}"))),
    };
    Ok(())
}

pub(crate) fn runtime_member<'a>(owner: &str, name: &'a str, descriptor: &str) -> Cow<'a, str> {
    let guard = read();
    match guard.as_ref() {
        Some(r) if !r.member_names.is_empty() => {
            r.member_names.get(&format!("{owner}\t{name}\t{descriptor}")).map_or(name.into(), |n| n.clone().into())
        }
        _ => name.into(),
    }
}

/// Replaces every class name inside a descriptor.
pub(crate) fn runtime_descriptor(descriptor: &str) -> Cow<'_, str> {
    let guard = read();
    let Some(r) = guard.as_ref().filter(|r| !r.class_names.is_empty()) else { return descriptor.into() };
    let mut out = String::with_capacity(descriptor.len());
    let mut rest = descriptor;
    while let Some(start) = rest.find('L') {
        let end = rest[start..].find(';').map_or(rest.len(), |i| start + i);
        let name = &rest[start + 1..end];
        out.push_str(&rest[..=start]);
        out.push_str(r.class_names.get(name).map_or(name, String::as_str));
        rest = &rest[end..];
    }
    out.push_str(rest);
    out.into()
}

/// The class with this compile-time internal name ("java/util/List" or "[I"). Never unloaded.
///
/// `FindClass` alone is not enough: on native threads it only sees the system class loader, while Minecraft
/// and mods live in the one of NeoForge. The loaders handed over by `NativeBridge.load` come first.
pub(crate) fn find_class(name: &str) -> NativeResult<sys::jclass> {
    let runtime = match name.starts_with('[') {
        true => runtime_descriptor(name).into_owned(),
        false => read().as_ref().and_then(|r| r.class_names.get(name).cloned()).unwrap_or_else(|| name.to_owned()),
    };
    let loaders = match read().as_ref() {
        Some(r) => match r.classes.get(&runtime) {
            Some(class) => return Ok(class.0),
            None => r.loaders.clone(),
        },
        None => Vec::new(),
    };
    // Without the lock: loading a class runs Java code that may call back into this library.
    let (env, _) = current()?;
    let Some(found) = load(env, &runtime, &loaders)? else {
        let mapped = if runtime == name { String::new() } else { format!(" (runtime name {runtime})") };
        return Err(NativeError::link(format!("class not found: {name}{mapped}; searched {} ClassLoader(s)", loaders.len())));
    };
    // SAFETY: a live class.
    let global = Forever(non_null(env, unsafe { jni_call!(env, NewGlobalRef, found.as_raw()) })?);
    // If another thread was faster, one global reference too many exists. That happens a few times at most.
    Ok(update(|r| r.classes.entry(runtime).or_insert(global).0))
}

fn load(env: *mut sys::JNIEnv, name: &str, loaders: &[Forever]) -> NativeResult<Option<JavaObject>> {
    let c_name = CString::new(name)?;
    if name.starts_with("java/") {
        return find_with_jni(env, &c_name);
    }
    let frame = current()?.1;
    let dotted = crate::JavaString::new(&name.replace('/', "."))?;
    // SAFETY: fixed names and descriptors, live references.
    unsafe {
        let class = JavaObject::adopt(non_null(env, jni_call!(env, FindClass, c"java/lang/Class".as_ptr()))?, frame);
        let for_name = jni_call!(
            env,
            GetStaticMethodID,
            class.as_raw(),
            c"forName".as_ptr(),
            c"(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;".as_ptr()
        );
        check(env)?;
        for loader in loaders {
            let arguments = [sys::jvalue { l: dotted.as_raw() }, sys::jvalue { z: 0 }, sys::jvalue { l: loader.0 }];
            let found = jni_call!(env, CallStaticObjectMethodA, class.as_raw(), for_name, arguments.as_ptr());
            ignore_not_found(env)?; // also for -Xcheck:jni, which wants to see this after every call
            if !found.is_null() {
                return Ok(Some(JavaObject::adopt(found, frame)));
            }
        }
    }
    find_with_jni(env, &c_name)
}

fn find_with_jni(env: *mut sys::JNIEnv, name: &CString) -> NativeResult<Option<JavaObject>> {
    // SAFETY: zero terminated. Names outside ASCII go through forName first, which does not care about encodings.
    let found = unsafe { jni_call!(env, FindClass, name.as_ptr()) };
    if found.is_null() {
        ignore_not_found(env)?;
        return Ok(None);
    }
    // SAFETY: a new local reference.
    Ok(Some(unsafe { JavaObject::adopt(found, current()?.1) }))
}

/// "Not here" means to try the next loader. Everything else, such as a class that exists but fails to link
/// because of a broken Mixin, has to be reported.
fn ignore_not_found(env: *mut sys::JNIEnv) -> NativeResult<()> {
    // SAFETY: clears the exception before anything else is called; fixed names.
    unsafe {
        let raw = jni_call!(env, ExceptionOccurred);
        if raw.is_null() {
            return Ok(());
        }
        jni_call!(env, ExceptionClear);
        let error = JavaObject::adopt(raw, current()?.1);
        for kind in [c"java/lang/ClassNotFoundException", c"java/lang/NoClassDefFoundError"] {
            let class = JavaObject::adopt(non_null(env, jni_call!(env, FindClass, kind.as_ptr()))?, current()?.1);
            if jni_call!(env, IsInstanceOf, error.as_raw(), class.as_raw()) != 0 {
                return Ok(());
            }
        }
        jni_call!(env, Throw, error.as_raw());
    }
    check(env)
}

/// What to do when `GetMethodID` and its relatives return null.
#[cold]
pub(crate) fn missing_member(env: *mut sys::JNIEnv, what: String) -> NativeError {
    let Err(error) = check(env) else { return NativeError::link(what) };
    match error.java_class() {
        "java.lang.NoSuchMethodError" | "java.lang.NoSuchFieldError" => NativeError::link(what),
        _ => error, // for example an exception in the static initialiser
    }
}

pub(crate) const NO_CLASS: sys::jclass = null_mut();
