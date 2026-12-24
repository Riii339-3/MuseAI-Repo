//! Calls to Java.

use crate::character::JavaChar;
use crate::error::{check, ErrorKind, NativeError, NativeResult};
use crate::object::{class_name, JavaClass, JavaObject, JavaType};
use crate::registry::{find_kept, missing_member, runtime_descriptor, runtime_member, Kept};
use crate::string::JavaString;
use crate::vm::{current, jni_call};
use jni::sys;
use std::ffi::{c_void, CString};
use std::ptr::null_mut;
use std::sync::atomic::{AtomicPtr, Ordering};

/// A Java class and the ids of its N members, both looked up on first use, by whatever thread is first.
///
/// Every class loader that loads a mod gets its own copy of the library and with it its own caches. Ids are
/// valid until Java unloads their class, so they are stored together with it and never used without it.
#[doc(hidden)]
pub struct Class<const N: usize> {
    name: &'static str,
    loaded: AtomicPtr<Loaded<N>>,
}

struct Loaded<const N: usize> {
    class: Kept,
    ids: [AtomicPtr<c_void>; N],
}

/// An argument. Made with `from` / `into`.
#[derive(Clone, Copy)]
#[repr(transparent)]
pub struct Value(pub(crate) sys::jvalue);

macro_rules! value {
    ($($rust:ty, $field:ident, $convert:expr;)+) => {
        $(impl From<$rust> for Value {
            #[inline]
            fn from(value: $rust) -> Value {
                #[allow(clippy::redundant_closure_call)]
                Value(sys::jvalue { $field: $convert(value) })
            }
        })+
    };
}
value! {
    bool, z, u8::from;
    i8, b, |v| v;
    u16, c, |v| v;
    JavaChar, c, u16::from;
    i16, s, |v| v;
    i32, i, |v| v;
    i64, j, |v| v;
    f32, f, |v| v;
    f64, d, |v| v;
}

/// Valid until the object is dropped.
impl<T: JavaType> From<&T> for Value {
    fn from(object: &T) -> Value {
        Value(sys::jvalue { l: object.as_object().live().unwrap_or(null_mut()) })
    }
}

/// How a result gets from Java to Rust.
#[doc(hidden)]
pub enum How {
    Method(sys::jobject, sys::jmethodID),
    /// Without virtual dispatch there is only this and the constructor.
    Static(sys::jclass, sys::jmethodID),
    Field(sys::jobject, sys::jfieldID),
    StaticField(sys::jclass, sys::jfieldID),
}

/// What a Java method can return.
#[diagnostic::on_unimplemented(message = "`{Self}` cannot be returned by a Java method")]
pub trait Return: Sized {
    /// # Safety
    /// References, id and arguments must fit together. The result must be discarded if an exception is pending.
    #[doc(hidden)]
    unsafe fn invoke(env: *mut sys::JNIEnv, how: &How, arguments: *const sys::jvalue) -> Self;
}

macro_rules! returns {
    ($($rust:ty, $method:ident, $static:ident, $field:ident, $static_field:ident, $convert:expr;)+) => {
        $(impl Return for $rust {
            unsafe fn invoke(env: *mut sys::JNIEnv, how: &How, arguments: *const sys::jvalue) -> $rust {
                let raw = match *how {
                    How::Method(object, id) => jni_call!(env, $method, object, id, arguments),
                    How::Static(class, id) => jni_call!(env, $static, class, id, arguments),
                    How::Field(object, id) => jni_call!(env, $field, object, id),
                    How::StaticField(class, id) => jni_call!(env, $static_field, class, id),
                };
                #[allow(clippy::redundant_closure_call)]
                $convert(raw)
            }
        })+
    };
}
returns! {
    bool, CallBooleanMethodA, CallStaticBooleanMethodA, GetBooleanField, GetStaticBooleanField, |v| v != 0;
    i8, CallByteMethodA, CallStaticByteMethodA, GetByteField, GetStaticByteField, |v| v;
    u16, CallCharMethodA, CallStaticCharMethodA, GetCharField, GetStaticCharField, |v| v;
    JavaChar, CallCharMethodA, CallStaticCharMethodA, GetCharField, GetStaticCharField, JavaChar;
    i16, CallShortMethodA, CallStaticShortMethodA, GetShortField, GetStaticShortField, |v| v;
    i32, CallIntMethodA, CallStaticIntMethodA, GetIntField, GetStaticIntField, |v| v;
    i64, CallLongMethodA, CallStaticLongMethodA, GetLongField, GetStaticLongField, |v| v;
    f32, CallFloatMethodA, CallStaticFloatMethodA, GetFloatField, GetStaticFloatField, |v| v;
    f64, CallDoubleMethodA, CallStaticDoubleMethodA, GetDoubleField, GetStaticDoubleField, |v| v;
}

impl Return for () {
    unsafe fn invoke(env: *mut sys::JNIEnv, how: &How, arguments: *const sys::jvalue) {
        match *how {
            How::Method(object, id) => jni_call!(env, CallVoidMethodA, object, id, arguments),
            How::Static(class, id) => jni_call!(env, CallStaticVoidMethodA, class, id, arguments),
            How::Field(..) | How::StaticField(..) => {}
        }
    }
}

impl<T: JavaType> Return for T {
    unsafe fn invoke(env: *mut sys::JNIEnv, how: &How, arguments: *const sys::jvalue) -> T {
        let raw = match *how {
            How::Method(object, id) => jni_call!(env, CallObjectMethodA, object, id, arguments),
            How::Static(class, id) => jni_call!(env, CallStaticObjectMethodA, class, id, arguments),
            How::Field(object, id) => jni_call!(env, GetObjectField, object, id),
            How::StaticField(class, id) => jni_call!(env, GetStaticObjectField, class, id),
        };
        let frame = current().map_or(crate::vm::GLOBAL, |c| c.1); // the call was made with that environment
        T::from_object(JavaObject::adopt(raw, frame))
    }
}

impl<T: JavaType> Return for Option<T> {
    unsafe fn invoke(env: *mut sys::JNIEnv, how: &How, arguments: *const sys::jvalue) -> Option<T> {
        T::invoke(env, how, arguments).optional()
    }
}

/// A result whose class Java's generics promise but do not guarantee.
#[doc(hidden)]
pub trait Checked: Return {
    fn check(self) -> NativeResult<Self>;
}

impl<T: JavaType> Checked for T {
    fn check(self) -> NativeResult<T> {
        if self.as_object().is_null() || self.instance_of::<T>()? {
            return Ok(self);
        }
        Err(NativeError::cast(format!("{} is not a {}", self.as_object().get_class()?.get_name()?, class_name::<T>())))
    }
}

impl<T: JavaType> Checked for Option<T> {
    fn check(self) -> NativeResult<Option<T>> {
        self.map(Checked::check).transpose()
    }
}

enum Kind {
    Method,
    StaticMethod,
    Field,
    StaticField,
}

/// What a field is in Rust. A field that is null although its type says that it cannot be is an error.
#[doc(hidden)]
pub trait Stored: Sized {
    type Raw: Return;
    fn convert(raw: Self::Raw, missing: impl FnOnce() -> NativeError) -> NativeResult<Self>;
}

macro_rules! stored {
    ($($t:ty),+) => { $(impl Stored for $t {
        type Raw = $t;
        #[inline]
        fn convert(raw: $t, _missing: impl FnOnce() -> NativeError) -> NativeResult<$t> {
            Ok(raw)
        }
    })+ };
}
stored!(bool, i8, u16, JavaChar, i16, i32, i64, f32, f64);

impl<T: JavaType> Stored for T {
    type Raw = Option<T>;
    fn convert(raw: Option<T>, missing: impl FnOnce() -> NativeError) -> NativeResult<T> {
        raw.ok_or_else(missing)
    }
}

impl<T: JavaType> Stored for Option<T> {
    type Raw = Option<T>;
    fn convert(raw: Option<T>, _missing: impl FnOnce() -> NativeError) -> NativeResult<Option<T>> {
        Ok(raw)
    }
}

impl Stored for String {
    type Raw = Option<JavaString>;
    fn convert(raw: Option<JavaString>, missing: impl FnOnce() -> NativeError) -> NativeResult<String> {
        raw.ok_or_else(missing)?.to_rust()
    }
}

impl Stored for Option<String> {
    type Raw = Option<JavaString>;
    fn convert(raw: Option<JavaString>, _missing: impl FnOnce() -> NativeError) -> NativeResult<Option<String>> {
        raw.map(|text| text.to_rust()).transpose()
    }
}

impl<const N: usize> Class<N> {
    pub const fn new(name: &'static str) -> Class<N> {
        Class { name, loaded: AtomicPtr::new(null_mut()) }
    }

    /// The class, which stays loaded as long as the result.
    pub fn get(&self) -> NativeResult<JavaObject> {
        self.strong().map(|(_, class)| class)
    }

    /// The caches, if they belong to a class that still exists.
    #[inline]
    fn known(&self, env: *mut sys::JNIEnv) -> Option<&'static Loaded<N>> {
        // SAFETY: null or a leaked box.
        unsafe { self.loaded.load(Ordering::Acquire).as_ref() }.filter(|l| l.class.is_alive(env))
    }

    fn strong(&self) -> NativeResult<(&'static Loaded<N>, JavaObject)> {
        // SAFETY: null or a leaked box.
        if let Some(loaded) = unsafe { self.loaded.load(Ordering::Acquire).as_ref() } {
            if let Some(class) = loaded.class.get()? {
                return Ok((loaded, class));
            }
        }
        self.load()
    }

    #[cold]
    fn load(&self) -> NativeResult<(&'static Loaded<N>, JavaObject)> {
        let (kept, class) = find_kept(self.name)?;
        // Leaked, because other threads may be using the previous one. That exists only if a class was unloaded.
        let loaded = Box::leak(Box::new(Loaded { class: kept, ids: [const { AtomicPtr::new(null_mut()) }; N] }));
        self.loaded.store(loaded, Ordering::Release);
        Ok((loaded, class))
    }

    /// Id of an instance member. The object it is used on keeps the class loaded.
    #[inline]
    fn id(&self, env: *mut sys::JNIEnv, index: usize, kind: Kind, name: &str, descriptor: &str) -> NativeResult<*mut c_void> {
        if let Some(loaded) = self.known(env) {
            let id = loaded.ids[index].load(Ordering::Acquire);
            if !id.is_null() {
                return Ok(id);
            }
        }
        self.id_and_class(env, index, kind, name, descriptor).map(|(id, _)| id)
    }

    fn id_and_class(&self, env: *mut sys::JNIEnv, index: usize, kind: Kind, name: &str, descriptor: &str) -> NativeResult<(*mut c_void, JavaObject)> {
        let (loaded, class) = self.strong()?;
        let mut id = loaded.ids[index].load(Ordering::Acquire);
        if id.is_null() {
            // Two threads may do this at once. Both get the same id.
            id = look_up(env, class.as_raw(), self.name, kind, name, descriptor)?;
            loaded.ids[index].store(id, Ordering::Release);
        }
        Ok((id, class))
    }

    pub fn call<R: Return>(&self, this: &impl JavaType, index: usize, name: &str, descriptor: &str, arguments: &[Value]) -> NativeResult<R> {
        let this = receiver(this, self.name, name)?;
        let env = current()?.0;
        let id = self.id(env, index, Kind::Method, name, descriptor)?;
        invoke(env, How::Method(this, id.cast()), arguments)
    }

    pub fn call_static<R: Return>(&self, index: usize, name: &str, descriptor: &str, arguments: &[Value]) -> NativeResult<R> {
        let env = current()?.0;
        let (id, class) = self.id_and_class(env, index, Kind::StaticMethod, name, descriptor)?;
        invoke(env, How::Static(class.as_raw(), id.cast()), arguments)
    }

    pub fn construct<T: JavaType>(&self, index: usize, descriptor: &str, arguments: &[Value]) -> NativeResult<T> {
        let (env, frame) = current()?;
        let (id, class) = self.id_and_class(env, index, Kind::Method, "<init>", descriptor)?;
        // SAFETY: id and arguments belong to this constructor.
        unsafe {
            let raw = jni_call!(env, NewObjectA, class.as_raw(), id.cast(), arguments.as_ptr().cast());
            check(env)?;
            Ok(T::from_object(JavaObject::adopt(raw, frame)))
        }
    }

    pub fn get_field<R: Return>(&self, this: &impl JavaType, index: usize, name: &str, descriptor: &str) -> NativeResult<R> {
        let this = receiver(this, self.name, name)?;
        let env = current()?.0;
        let id = self.id(env, index, Kind::Field, name, descriptor)?;
        invoke(env, How::Field(this, id.cast()), &[])
    }

    pub fn get_static<R: Return>(&self, index: usize, name: &str, descriptor: &str) -> NativeResult<R> {
        let env = current()?.0;
        let (id, class) = self.id_and_class(env, index, Kind::StaticField, name, descriptor)?;
        invoke(env, How::StaticField(class.as_raw(), id.cast()), &[])
    }

    pub fn read<F: Stored>(&self, this: &impl JavaType, index: usize, name: &str, descriptor: &str) -> NativeResult<F> {
        F::convert(self.get_field(this, index, name, descriptor)?, || self.is_null(name))
    }

    pub fn read_static<F: Stored>(&self, index: usize, name: &str, descriptor: &str) -> NativeResult<F> {
        F::convert(self.get_static(index, name, descriptor)?, || self.is_null(name))
    }

    #[cold]
    fn is_null(&self, name: &str) -> NativeError {
        NativeError::null(format!("the field {}.{name} is null", self.name.replace('/', ".")))
    }

    pub fn set_field(&self, this: &impl JavaType, index: usize, name: &str, descriptor: &str, value: Value) -> NativeResult<()> {
        let this = receiver(this, self.name, name)?;
        let env = current()?.0;
        let id = self.id(env, index, Kind::Field, name, descriptor)?;
        // SAFETY: the generated code passes a value of the type in the descriptor.
        unsafe { store(env, &How::Field(this, id.cast()), descriptor, value) }
    }

    pub fn set_static(&self, index: usize, name: &str, descriptor: &str, value: Value) -> NativeResult<()> {
        let env = current()?.0;
        let (id, class) = self.id_and_class(env, index, Kind::StaticField, name, descriptor)?;
        // SAFETY: as above.
        unsafe { store(env, &How::StaticField(class.as_raw(), id.cast()), descriptor, value) }
    }
}

/// # Safety
/// Reference, id and value must fit the descriptor.
unsafe fn store(env: *mut sys::JNIEnv, how: &How, descriptor: &str, value: Value) -> NativeResult<()> {
    macro_rules! store {
        ($($letter:pat, $member:ident, $field:ident, $static_field:ident;)+) => {
            match (descriptor.as_bytes()[0], how) {
                $(($letter, How::Field(object, id)) => jni_call!(env, $field, *object, *id, value.0.$member),
                ($letter, How::StaticField(class, id)) => jni_call!(env, $static_field, *class, *id, value.0.$member),)+
                (_, How::Method(..) | How::Static(..)) => {}
            }
        };
    }
    store! {
        b'Z', z, SetBooleanField, SetStaticBooleanField;
        b'B', b, SetByteField, SetStaticByteField;
        b'C', c, SetCharField, SetStaticCharField;
        b'S', s, SetShortField, SetStaticShortField;
        b'I', i, SetIntField, SetStaticIntField;
        b'J', j, SetLongField, SetStaticLongField;
        b'F', f, SetFloatField, SetStaticFloatField;
        b'D', d, SetDoubleField, SetStaticDoubleField;
        _, l, SetObjectField, SetStaticObjectField;
    }
    check(env)
}

/// The object a member is used on.
fn receiver(this: &impl JavaType, class: &str, member: &str) -> NativeResult<sys::jobject> {
    let raw = this.as_object().live()?;
    if raw.is_null() {
        return Err(NativeError::null(format!("cannot use {}.{member}: the object is null", class.replace('/', "."))));
    }
    Ok(raw)
}

fn invoke<R: Return>(env: *mut sys::JNIEnv, how: How, arguments: &[Value]) -> NativeResult<R> {
    // SAFETY: the callers look up the id with the same class and descriptor. Value is a transparent jvalue.
    let result = unsafe { R::invoke(env, &how, arguments.as_ptr().cast()) };
    check(env)?;
    Ok(result)
}

fn look_up(env: *mut sys::JNIEnv, class: sys::jclass, owner: &str, kind: Kind, name: &str, descriptor: &str) -> NativeResult<*mut c_void> {
    let c_name = to_modified_utf8(&runtime_member(owner, name, descriptor))?;
    let c_descriptor = to_modified_utf8(&runtime_descriptor(descriptor))?;
    // SAFETY: a loaded class and zero terminated names.
    let id = unsafe {
        match kind {
            Kind::Method => jni_call!(env, GetMethodID, class, c_name.as_ptr(), c_descriptor.as_ptr()).cast(),
            Kind::StaticMethod => jni_call!(env, GetStaticMethodID, class, c_name.as_ptr(), c_descriptor.as_ptr()).cast(),
            Kind::Field => jni_call!(env, GetFieldID, class, c_name.as_ptr(), c_descriptor.as_ptr()).cast::<c_void>(),
            Kind::StaticField => jni_call!(env, GetStaticFieldID, class, c_name.as_ptr(), c_descriptor.as_ptr()).cast(),
        }
    };
    if id.is_null() {
        let (what, error) = match kind {
            Kind::Method if name == "<init>" => {
                return Err(missing_member(env, ErrorKind::ConstructorNotFound, format!("no constructor {owner} {descriptor}")));
            }
            Kind::Method => ("method", ErrorKind::MethodNotFound),
            Kind::StaticMethod => ("static method", ErrorKind::MethodNotFound),
            Kind::Field => ("field", ErrorKind::FieldNotFound),
            Kind::StaticField => ("static field", ErrorKind::FieldNotFound),
        };
        return Err(missing_member(env, error, format!("no {what} {owner}.{name} {descriptor}")));
    }
    Ok(id)
}

/// Differs from UTF-8 only outside the basic plane, and names with a zero do not exist.
pub(crate) fn to_modified_utf8(text: &str) -> NativeResult<CString> {
    if text.chars().all(|c| (c as u32) < 0x10000) {
        return Ok(CString::new(text)?);
    }
    let mut out = Vec::with_capacity(text.len() + 8);
    let mut buffer = [0; 2];
    for unit in text.chars().flat_map(|c| c.encode_utf16(&mut buffer).to_vec()) {
        match unit {
            0x01..=0x7F => out.push(unit as u8),
            0x80..=0x7FF => out.extend([0xC0 | (unit >> 6) as u8, 0x80 | (unit & 0x3F) as u8]),
            _ => out.extend([0xE0 | (unit >> 12) as u8, 0x80 | (unit >> 6 & 0x3F) as u8, 0x80 | (unit & 0x3F) as u8]),
        }
    }
    Ok(CString::new(out)?)
}

// ---------------------------------------------------------------- without generated code

/// # Safety
/// The descriptor must fit R and the arguments. The same applies to the other two.
pub(crate) unsafe fn call_dynamic<R: Return>(this: &JavaObject, name: &str, descriptor: &str, arguments: &[Value]) -> NativeResult<R> {
    let raw = receiver(this, "java/lang/Object", name)?;
    let env = current()?.0;
    let class = this.get_class()?;
    let owner = class.get_name()?.replace('.', "/");
    let id = look_up(env, class.as_raw(), &owner, Kind::Method, name, descriptor)?;
    invoke(env, How::Method(raw, id.cast()), arguments)
}

pub(crate) unsafe fn field_dynamic<R: Return>(this: &JavaObject, name: &str, descriptor: &str) -> NativeResult<R> {
    let raw = receiver(this, "java/lang/Object", name)?;
    let env = current()?.0;
    let class = this.get_class()?;
    let owner = class.get_name()?.replace('.', "/");
    let id = look_up(env, class.as_raw(), &owner, Kind::Field, name, descriptor)?;
    invoke(env, How::Field(raw, id.cast()), &[])
}

/// # Safety
/// The descriptor must fit R or the value. The same applies to the other two.
pub(crate) unsafe fn set_field_dynamic(this: &JavaObject, name: &str, descriptor: &str, value: Value) -> NativeResult<()> {
    let raw = receiver(this, "java/lang/Object", name)?;
    let env = current()?.0;
    let class = this.get_class()?;
    let owner = class.get_name()?.replace('.', "/");
    let id = look_up(env, class.as_raw(), &owner, Kind::Field, name, descriptor)?.cast();
    refuse_final(env, &class, id, false, name)?;
    store(env, &How::Field(raw, id), descriptor, value)
}

pub(crate) unsafe fn static_field_dynamic<R: Return>(class: &JavaClass, name: &str, descriptor: &str) -> NativeResult<R> {
    let raw = receiver(class, "java/lang/Class", name)?;
    let env = current()?.0;
    let owner = class.get_name()?.replace('.', "/");
    let id = look_up(env, raw, &owner, Kind::StaticField, name, descriptor)?;
    invoke(env, How::StaticField(raw, id.cast()), &[])
}

pub(crate) unsafe fn set_static_field_dynamic(class: &JavaClass, name: &str, descriptor: &str, value: Value) -> NativeResult<()> {
    let raw = receiver(class, "java/lang/Class", name)?;
    let env = current()?.0;
    let owner = class.get_name()?.replace('.', "/");
    let id = look_up(env, raw, &owner, Kind::StaticField, name, descriptor)?.cast();
    refuse_final(env, class, id, true, name)?;
    store(env, &How::StaticField(raw, id), descriptor, value)
}

/// JNI would write a final field without complaint, although the JVM assumes that nobody does.
unsafe fn refuse_final(env: *mut sys::JNIEnv, class: &JavaClass, id: sys::jfieldID, is_static: bool, name: &str) -> NativeResult<()> {
    const FINAL: i32 = 0x10;
    static FIELD: Class<1> = Class::new("java/lang/reflect/Field");
    let frame = current()?.1;
    let field = JavaObject::adopt(jni_call!(env, ToReflectedField, class.as_raw(), id, sys::jboolean::from(is_static)), frame);
    check(env)?;
    if FIELD.call::<i32>(&field, 0, "getModifiers", "()I", &[])? & FINAL != 0 {
        let message = format!("{}.{name} is final", class.get_name()?);
        return Err(NativeError::of(ErrorKind::AccessDenied, "java.lang.IllegalAccessError", message));
    }
    Ok(())
}

pub(crate) unsafe fn call_static_dynamic<R: Return>(class: &JavaClass, name: &str, descriptor: &str, arguments: &[Value]) -> NativeResult<R> {
    let raw = receiver(class, "java/lang/Class", name)?;
    let env = current()?.0;
    let owner = class.get_name()?.replace('.', "/");
    let id = look_up(env, raw, &owner, Kind::StaticMethod, name, descriptor)?;
    invoke(env, How::Static(raw, id.cast()), arguments)
}

#[cfg(test)]
mod tests {
    use super::to_modified_utf8;
    use crate::registry::{add_mapping, runtime_descriptor, runtime_member};

    #[test]
    fn names_for_jni() {
        assert_eq!(to_modified_utf8("a\u{6771}").unwrap().to_bytes(), "a\u{6771}".as_bytes());
        assert_eq!(to_modified_utf8("\u{1F600}").unwrap().to_bytes(), [0xED, 0xA0, 0xBD, 0xED, 0xB8, 0x80]);
        assert!(to_modified_utf8("a\0").is_err());
    }

    #[test]
    fn mappings() {
        for line in ["C\ta/B\tx", "M\ta/B\trun\t(La/B;)V\tm_1_", ""] {
            add_mapping(line).unwrap();
        }
        assert!(add_mapping("C\tincomplete").is_err());
        assert_eq!(runtime_descriptor("(La/B;[[La/B;ILa/C;)La/B;"), "(Lx;[[Lx;ILa/C;)Lx;");
        assert_eq!(runtime_member("a/B", "run", "(La/B;)V"), "m_1_");
        assert_eq!(runtime_member("a/B", "run", "()V"), "run");
    }
}
