//! Calls to Java.

use crate::error::{check, NativeError, NativeResult};
use crate::object::{class_name, JavaClass, JavaObject, JavaType};
use crate::registry::{find_class, missing_member, runtime_descriptor, runtime_member, NO_CLASS};
use crate::vm::{current, jni_call};
use jni::sys;
use std::ffi::{c_void, CString};
use std::ptr::null_mut;
use std::sync::atomic::{AtomicPtr, Ordering};

/// A Java class and the ids of its N members, both looked up on first use.
#[doc(hidden)]
pub struct Class<const N: usize> {
    name: &'static str,
    class: AtomicPtr<c_void>,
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

impl<const N: usize> Class<N> {
    pub const fn new(name: &'static str) -> Class<N> {
        Class { name, class: AtomicPtr::new(null_mut()), ids: [const { AtomicPtr::new(null_mut()) }; N] }
    }

    #[inline]
    pub fn get(&self) -> NativeResult<sys::jclass> {
        let known = self.class.load(Ordering::Acquire);
        if known.is_null() {
            self.load()
        } else {
            Ok(known.cast())
        }
    }

    #[cold]
    fn load(&self) -> NativeResult<sys::jclass> {
        let class = find_class(self.name)?;
        self.class.store(class.cast(), Ordering::Release);
        Ok(class)
    }

    fn id(&self, env: *mut sys::JNIEnv, index: usize, kind: Kind, name: &str, descriptor: &str) -> NativeResult<*mut c_void> {
        let known = self.ids[index].load(Ordering::Acquire);
        if !known.is_null() {
            return Ok(known);
        }
        let id = look_up(env, self.get()?, self.name, kind, name, descriptor)?;
        self.ids[index].store(id, Ordering::Release);
        Ok(id)
    }

    pub fn call<R: Return>(&self, this: &impl JavaType, index: usize, name: &str, descriptor: &str, arguments: &[Value]) -> NativeResult<R> {
        let this = receiver(this, self.name, name)?;
        let env = current()?.0;
        let id = self.id(env, index, Kind::Method, name, descriptor)?;
        invoke(env, How::Method(this, id.cast()), arguments)
    }

    pub fn call_static<R: Return>(&self, index: usize, name: &str, descriptor: &str, arguments: &[Value]) -> NativeResult<R> {
        let env = current()?.0;
        let id = self.id(env, index, Kind::StaticMethod, name, descriptor)?;
        invoke(env, How::Static(self.get()?, id.cast()), arguments)
    }

    pub fn construct<T: JavaType>(&self, index: usize, descriptor: &str, arguments: &[Value]) -> NativeResult<T> {
        let (env, frame) = current()?;
        let id = self.id(env, index, Kind::Method, "<init>", descriptor)?;
        // SAFETY: id and arguments belong to this constructor.
        unsafe {
            let raw = jni_call!(env, NewObjectA, self.get()?, id.cast(), arguments.as_ptr().cast());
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
        let id = self.id(env, index, Kind::StaticField, name, descriptor)?;
        invoke(env, How::StaticField(self.get()?, id.cast()), &[])
    }

    pub fn set_field(&self, this: &impl JavaType, index: usize, name: &str, descriptor: &str, value: Value) -> NativeResult<()> {
        let this = receiver(this, self.name, name)?;
        let env = current()?.0;
        let id = self.id(env, index, Kind::Field, name, descriptor)?.cast();
        // SAFETY: the generated code passes a value of the type in the descriptor.
        unsafe {
            match descriptor.as_bytes()[0] {
                b'Z' => jni_call!(env, SetBooleanField, this, id, value.0.z),
                b'B' => jni_call!(env, SetByteField, this, id, value.0.b),
                b'C' => jni_call!(env, SetCharField, this, id, value.0.c),
                b'S' => jni_call!(env, SetShortField, this, id, value.0.s),
                b'I' => jni_call!(env, SetIntField, this, id, value.0.i),
                b'J' => jni_call!(env, SetLongField, this, id, value.0.j),
                b'F' => jni_call!(env, SetFloatField, this, id, value.0.f),
                b'D' => jni_call!(env, SetDoubleField, this, id, value.0.d),
                _ => jni_call!(env, SetObjectField, this, id, value.0.l),
            }
        }
        check(env)
    }

    pub fn set_static(&self, index: usize, name: &str, descriptor: &str, value: Value) -> NativeResult<()> {
        let env = current()?.0;
        let id = self.id(env, index, Kind::StaticField, name, descriptor)?.cast();
        let class = self.get()?;
        // SAFETY: as above.
        unsafe {
            match descriptor.as_bytes()[0] {
                b'Z' => jni_call!(env, SetStaticBooleanField, class, id, value.0.z),
                b'B' => jni_call!(env, SetStaticByteField, class, id, value.0.b),
                b'C' => jni_call!(env, SetStaticCharField, class, id, value.0.c),
                b'S' => jni_call!(env, SetStaticShortField, class, id, value.0.s),
                b'I' => jni_call!(env, SetStaticIntField, class, id, value.0.i),
                b'J' => jni_call!(env, SetStaticLongField, class, id, value.0.j),
                b'F' => jni_call!(env, SetStaticFloatField, class, id, value.0.f),
                b'D' => jni_call!(env, SetStaticDoubleField, class, id, value.0.d),
                _ => jni_call!(env, SetStaticObjectField, class, id, value.0.l),
            }
        }
        check(env)
    }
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
    debug_assert!(class != NO_CLASS);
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
        let what = match kind {
            Kind::Method => "method",
            Kind::StaticMethod => "static method",
            Kind::Field => "field",
            Kind::StaticField => "static field",
        };
        return Err(missing_member(env, format!("no {what} {owner}.{name} {descriptor}")));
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
