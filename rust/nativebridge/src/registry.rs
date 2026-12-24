//! Class loaders, the mapping from compile-time to run-time names, and the classes found so far.

use crate::error::{check, non_null, ErrorKind, NativeError, NativeResult};
use crate::object::JavaObject;
use crate::vm::{current, env, jni_call, GLOBAL};
use jni::sys;
use std::borrow::Cow;
use std::collections::HashMap;
use std::ffi::CString;
use std::ptr::null_mut;
use std::sync::{PoisonError, RwLock, RwLockReadGuard};

/// A reference to a class loader or class that lasts as long as this library.
///
/// The library must not be what keeps a mod in memory: a strong reference to its class loader would prevent
/// all its classes from ever being unloaded. Therefore only classes of the JDK, which stay anyway, are held.
#[derive(Clone, Copy)]
pub(crate) enum Kept {
    Strong(sys::jobject),
    Weak(sys::jobject),
}
// SAFETY: global and weak global references are valid on every thread.
unsafe impl Send for Kept {}
unsafe impl Sync for Kept {}

impl Kept {
    fn new(env: *mut sys::JNIEnv, object: &JavaObject, strong: bool) -> NativeResult<Kept> {
        // SAFETY: a live reference.
        unsafe {
            Ok(match strong {
                true => Kept::Strong(non_null(env, jni_call!(env, NewGlobalRef, object.as_raw()))?),
                false => Kept::Weak(non_null(env, jni_call!(env, NewWeakGlobalRef, object.as_raw()))?),
            })
        }
    }

    /// Keeps the object alive while in use. `None` if Java has collected it.
    pub(crate) fn get(self) -> NativeResult<Option<JavaObject>> {
        match self {
            // SAFETY: never deleted.
            Kept::Strong(raw) => Ok(Some(unsafe { JavaObject::adopt(raw, GLOBAL) })),
            Kept::Weak(raw) => {
                let (env, frame) = current()?;
                // SAFETY: a new reference, or null.
                let object = unsafe { JavaObject::adopt(jni_call!(env, NewLocalRef, raw), frame) };
                Ok(if object.is_null() { None } else { Some(object) })
            }
        }
    }

    #[inline]
    pub(crate) fn is_alive(self, env: *mut sys::JNIEnv) -> bool {
        match self {
            Kept::Strong(_) => true,
            // SAFETY: a weak reference that is never deleted.
            Kept::Weak(raw) => unsafe { jni_call!(env, IsSameObject, raw, null_mut()) == 0 },
        }
    }
}

/// Classes of the JDK, and arrays of them or of primitives. Nothing unloads those.
fn is_permanent(name: &str) -> bool {
    let element = name.trim_start_matches('[');
    let is_array = element.len() < name.len();
    match (is_array, element.strip_prefix('L')) {
        (true, None) => true,
        (true, Some(class)) => class.starts_with("java/"),
        (false, _) => name.starts_with("java/"),
    }
}

#[derive(Default)]
struct Registry {
    loaders: Vec<Kept>,
    class_names: HashMap<String, String>,
    /// "owner\tname\tdescriptor", all with compile-time names, to the run-time name.
    member_names: HashMap<String, String>,
    /// By run-time name.
    classes: HashMap<String, Kept>,
}

static REGISTRY: RwLock<Option<Registry>> = RwLock::new(None);

fn read() -> RwLockReadGuard<'static, Option<Registry>> {
    REGISTRY.read().unwrap_or_else(PoisonError::into_inner)
}

fn update<R>(change: impl FnOnce(&mut Registry) -> R) -> R {
    change(REGISTRY.write().unwrap_or_else(PoisonError::into_inner).get_or_insert_with(Registry::default))
}

pub(crate) fn add_loader(loader: &JavaObject) -> NativeResult<()> {
    if !loader.is_null() {
        let kept = Kept::new(env()?, loader, false)?;
        update(|r| r.loaders.push(kept));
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
        _ => return Err(NativeError::link(ErrorKind::JniError, format!("malformed mapping line: {line}"))),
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

/// The class with this compile-time internal name ("java/util/List" or "[I").
///
/// `FindClass` alone is not enough: on native threads it only sees the system class loader, while Minecraft
/// and mods live in the one of NeoForge. The loaders handed over by `NativeBridge.load` come first.
pub(crate) fn find_class(name: &str) -> NativeResult<JavaObject> {
    find_kept(name).map(|(_, class)| class)
}

/// Also returns the reference for caches. The object keeps the class loaded until it is used.
pub(crate) fn find_kept(name: &str) -> NativeResult<(Kept, JavaObject)> {
    let runtime = match name.starts_with('[') {
        true => runtime_descriptor(name).into_owned(),
        false => read().as_ref().and_then(|r| r.class_names.get(name).cloned()).unwrap_or_else(|| name.to_owned()),
    };
    let (known, loaders) = read().as_ref().map_or((None, Vec::new()), |r| (r.classes.get(&runtime).copied(), r.loaders.clone()));
    if let Some(kept) = known {
        if let Some(class) = kept.get()? {
            return Ok((kept, class));
        }
    }
    // Without the lock: loading a class runs Java code that may call back into this library.
    let (env, _) = current()?;
    let Some(found) = load(env, &runtime, &loaders)? else {
        let mapped = if runtime == name { String::new() } else { format!(" (runtime name {runtime})") };
        let message = format!("class not found: {name}{mapped}; searched {} ClassLoader(s)", loaders.len());
        return Err(NativeError::link(ErrorKind::ClassNotFound, message));
    };
    // If another thread was faster, one small reference too many exists. That happens a few times at most.
    let kept = Kept::new(env, &found, is_permanent(&runtime))?;
    update(|r| r.classes.insert(runtime, kept));
    Ok((kept, found))
}

fn load(env: *mut sys::JNIEnv, name: &str, loaders: &[Kept]) -> NativeResult<Option<JavaObject>> {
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
            let Some(loader) = loader.get()? else { continue }; // Java no longer uses it
            let arguments = [sys::jvalue { l: dotted.as_raw() }, sys::jvalue { z: 0 }, sys::jvalue { l: loader.as_raw() }];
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
pub(crate) fn missing_member(env: *mut sys::JNIEnv, kind: ErrorKind, what: String) -> NativeError {
    let Err(error) = check(env) else { return NativeError::link(kind, what) };
    match error.java_class() {
        "java.lang.NoSuchMethodError" | "java.lang.NoSuchFieldError" => NativeError::link(kind, what),
        _ => error, // for example an exception in the static initialiser
    }
}

#[cfg(test)]
mod tests {
    use super::is_permanent;

    #[test]
    fn only_the_jdk_stays() {
        assert!(["java/lang/String", "[I", "[[Ljava/util/List;", "[J"].iter().all(|n| is_permanent(n)));
        assert!(!["javax/X", "net/minecraft/A", "[Lnet/minecraft/A;", "I", "Lava"].iter().any(|n| is_permanent(n)));
    }
}
