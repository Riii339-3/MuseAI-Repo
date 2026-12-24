//! Java arrays.

use crate::character::JavaChar;
use crate::error::{check, non_null, ErrorKind, NativeError, NativeResult};
use crate::object::{Is, JavaObject, JavaType};
use crate::pass::{Arg, Passed, Present};
use crate::registry::find_class;
use crate::string::JavaString;
use crate::vm::{current, env, jni_call};
use jni::sys;
use std::borrow::Cow;
use std::marker::PhantomData;

/// A Java array: `JavaArray<i32>` is `int[]`, `JavaArray<JavaString>` is `String[]`.
///
/// Changes are visible to Java at once. [`JavaArray::to_vec`] and slices as arguments copy.
#[repr(transparent)]
pub struct JavaArray<E>(JavaObject, PhantomData<E>);

/// What an array can contain: the Java primitives (`u16` is `char`), and Java types.
pub trait ArrayElement: Sized {
    #[doc(hidden)]
    fn array_descriptor() -> String;
    #[doc(hidden)]
    fn read(array: &JavaObject, start: usize, length: usize) -> NativeResult<Vec<Self>>;
    #[doc(hidden)]
    fn write(array: &JavaObject, start: usize, values: &[Self]) -> NativeResult<()>;
    #[doc(hidden)]
    fn create(length: sys::jsize) -> NativeResult<JavaObject>;
}

// SAFETY: transparent, and the class is derived from the element type.
unsafe impl<E: ArrayElement> JavaType for JavaArray<E> {
    fn descriptor() -> Cow<'static, str> {
        E::array_descriptor().into()
    }
    fn jclass() -> NativeResult<JavaObject> {
        find_class(&E::array_descriptor())
    }
}

impl<E> std::ops::Deref for JavaArray<E> {
    type Target = JavaObject;
    fn deref(&self) -> &JavaObject {
        &self.0
    }
}

impl<E> Clone for JavaArray<E> {
    fn clone(&self) -> Self {
        JavaArray(self.0.clone(), PhantomData)
    }
}

impl<E: ArrayElement> std::fmt::Debug for JavaArray<E> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}[{}]", E::array_descriptor().trim_start_matches('['), self.len().unwrap_or(0))
    }
}

macro_rules! primitive_is {
    ($($t:ty),+) => { $(
        // SAFETY: the same type.
        unsafe impl Is<JavaArray<$t>> for JavaArray<$t> {}
    )+ };
}
primitive_is!(bool, i8, u16, JavaChar, i16, i32, i64, f32, f64);
// SAFETY: Java's arrays are covariant. Writing the wrong element throws an ArrayStoreException, as in Java.
unsafe impl<A: Is<B>, B: JavaType> Is<JavaArray<B>> for JavaArray<A> {}

impl<T, E: ArrayElement> Arg<T> for &JavaArray<E>
where
    JavaArray<E>: Is<T>,
{
    fn pass(self) -> NativeResult<Passed> {
        Passed::borrowed(&self.0)
    }
}

impl<T, E: ArrayElement> Arg<T> for JavaArray<E>
where
    JavaArray<E>: Is<T>,
{
    fn pass(self) -> NativeResult<Passed> {
        Passed::owned(self.0)
    }
}

/// Copies. What Java writes into the array is lost.
impl<T, E: ArrayElement> Arg<T> for &[E]
where
    JavaArray<E>: Is<T>,
{
    fn pass(self) -> NativeResult<Passed> {
        Passed::owned(JavaArray::from_slice(self)?.0)
    }
}

/// Copies. What Java writes into the array is lost.
impl<T, E: ArrayElement> Arg<T> for &Vec<E>
where
    JavaArray<E>: Is<T>,
{
    fn pass(self) -> NativeResult<Passed> {
        self.as_slice().pass()
    }
}

/// Copies. What Java writes into the array is lost.
impl<T, E: ArrayElement> Arg<T> for Vec<E>
where
    JavaArray<E>: Is<T>,
{
    fn pass(self) -> NativeResult<Passed> {
        self.as_slice().pass()
    }
}

/// Copies. What Java writes into the array is lost.
impl<T, E: ArrayElement, const N: usize> Arg<T> for &[E; N]
where
    JavaArray<E>: Is<T>,
{
    fn pass(self) -> NativeResult<Passed> {
        self.as_slice().pass()
    }
}

impl<E> Present for &JavaArray<E> {}
impl<E> Present for JavaArray<E> {}
impl<E> Present for &[E] {}
impl<E> Present for &Vec<E> {}
impl<E> Present for Vec<E> {}
impl<E, const N: usize> Present for &[E; N] {}

impl JavaArray<JavaString> {
    /// A new `String[]` with these texts.
    pub fn from_strings<S: AsRef<str>>(texts: &[S]) -> NativeResult<JavaArray<JavaString>> {
        let array = JavaArray::new(texts.len())?;
        for (i, text) in texts.iter().enumerate() {
            array.set(i, JavaString::new(text.as_ref())?)?;
        }
        Ok(array)
    }

    /// Copies the texts. `None` for null.
    pub fn to_strings(&self) -> NativeResult<Vec<Option<String>>> {
        (0..self.len()?).map(|i| self.get(i)?.optional().map(|s| s.to_rust()).transpose()).collect()
    }
}

impl<E: ArrayElement> JavaArray<E> {
    /// Filled with zeros or null.
    pub fn new(length: usize) -> NativeResult<JavaArray<E>> {
        Ok(JavaArray(E::create(i32::try_from(length)?)?, PhantomData))
    }

    pub fn from_slice(values: &[E]) -> NativeResult<JavaArray<E>> {
        let array = JavaArray::new(values.len())?;
        E::write(&array.0, 0, values)?;
        Ok(array)
    }

    pub fn len(&self) -> NativeResult<usize> {
        let raw = self.live()?;
        if raw.is_null() {
            return Err(NativeError::null("the array is null"));
        }
        // SAFETY: a live array.
        Ok(unsafe { jni_call!(env()?, GetArrayLength, raw) } as usize)
    }

    pub fn is_empty(&self) -> NativeResult<bool> {
        Ok(self.len()? == 0)
    }

    pub fn get(&self, index: usize) -> NativeResult<E> {
        self.range(index, 1)?;
        Ok(E::read(&self.0, index, 1)?.remove(0))
    }

    pub fn set(&self, index: usize, value: E) -> NativeResult<()> {
        self.write(index, &[value])
    }

    /// Copies a part into Rust.
    pub fn read(&self, start: usize, length: usize) -> NativeResult<Vec<E>> {
        self.range(start, length)?;
        E::read(&self.0, start, length)
    }

    /// Overwrites a part.
    pub fn write(&self, start: usize, values: &[E]) -> NativeResult<()> {
        self.range(start, values.len())?;
        E::write(&self.0, start, values)
    }

    pub fn to_vec(&self) -> NativeResult<Vec<E>> {
        E::read(&self.0, 0, self.len()?)
    }

    fn range(&self, start: usize, length: usize) -> NativeResult<()> {
        let actual = self.len()?;
        if start.checked_add(length).is_some_and(|end| end <= actual) {
            return Ok(());
        }
        Err(NativeError::of(
            ErrorKind::ArrayIndexOutOfBounds,
            "java.lang.ArrayIndexOutOfBoundsException",
            format!("{length} at {start} of an array with {actual}"),
        ))
    }
}

macro_rules! primitive {
    ($($rust:ty, $raw:ty, $letter:literal, $new:ident, $get:ident, $set:ident;)+) => {
        $(impl ArrayElement for $rust {
            fn array_descriptor() -> String {
                concat!("[", $letter).into()
            }
            fn create(length: sys::jsize) -> NativeResult<JavaObject> {
                let (env, frame) = current()?;
                // SAFETY: a new reference.
                unsafe { Ok(JavaObject::adopt(non_null(env, jni_call!(env, $new, length))?, frame)) }
            }
            fn read(array: &JavaObject, start: usize, length: usize) -> NativeResult<Vec<$rust>> {
                let env = env()?;
                let mut out = vec![<$rust>::default(); length];
                // SAFETY: the callers check the range; Java's booleans are 0 or 1, everything else is the same type.
                unsafe { jni_call!(env, $get, array.live()?, start as i32, length as i32, out.as_mut_ptr().cast::<$raw>()) };
                check(env)?;
                Ok(out)
            }
            fn write(array: &JavaObject, start: usize, values: &[$rust]) -> NativeResult<()> {
                let env = env()?;
                // SAFETY: as above.
                unsafe { jni_call!(env, $set, array.live()?, start as i32, values.len() as i32, values.as_ptr().cast::<$raw>()) };
                check(env)
            }
        })+
    };
}
primitive! {
    bool, sys::jboolean, "Z", NewBooleanArray, GetBooleanArrayRegion, SetBooleanArrayRegion;
    i8, sys::jbyte, "B", NewByteArray, GetByteArrayRegion, SetByteArrayRegion;
    u16, sys::jchar, "C", NewCharArray, GetCharArrayRegion, SetCharArrayRegion;
    JavaChar, sys::jchar, "C", NewCharArray, GetCharArrayRegion, SetCharArrayRegion;
    i16, sys::jshort, "S", NewShortArray, GetShortArrayRegion, SetShortArrayRegion;
    i32, sys::jint, "I", NewIntArray, GetIntArrayRegion, SetIntArrayRegion;
    i64, sys::jlong, "J", NewLongArray, GetLongArrayRegion, SetLongArrayRegion;
    f32, sys::jfloat, "F", NewFloatArray, GetFloatArrayRegion, SetFloatArrayRegion;
    f64, sys::jdouble, "D", NewDoubleArray, GetDoubleArrayRegion, SetDoubleArrayRegion;
}

impl<T: JavaType> ArrayElement for T {
    fn array_descriptor() -> String {
        format!("[{}", T::descriptor())
    }
    fn create(length: sys::jsize) -> NativeResult<JavaObject> {
        let class = T::jclass()?;
        let (env, frame) = current()?;
        // SAFETY: a loaded class and a new reference.
        unsafe { Ok(JavaObject::adopt(non_null(env, jni_call!(env, NewObjectArray, length, class.as_raw(), std::ptr::null_mut()))?, frame)) }
    }
    fn read(array: &JavaObject, start: usize, length: usize) -> NativeResult<Vec<T>> {
        let (env, frame) = current()?;
        let raw = array.live()?;
        let mut out = Vec::with_capacity(length);
        for i in start..start + length {
            // SAFETY: the callers check the range, and Java checks what is stored in an array.
            out.push(unsafe { T::from_object(JavaObject::adopt(jni_call!(env, GetObjectArrayElement, raw, i as i32), frame)) });
            check(env)?;
        }
        Ok(out)
    }
    fn write(array: &JavaObject, start: usize, values: &[T]) -> NativeResult<()> {
        let env = env()?;
        for (i, value) in values.iter().enumerate() {
            // SAFETY: as above.
            unsafe { jni_call!(env, SetObjectArrayElement, array.live()?, (start + i) as i32, value.as_object().live()?) };
            check(env)?;
        }
        Ok(())
    }
}
