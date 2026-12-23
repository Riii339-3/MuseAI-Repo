//! java.lang.String

use crate::error::{check, non_null, NativeError, NativeResult};
use crate::member::Class;
use crate::object::{Is, JavaObject};
use crate::vm::{current, jni_call};

/// A `java.lang.String`. Get the text with `to_string()` or, to notice errors, [`JavaString::to_rust`].
#[repr(transparent)]
pub struct JavaString(JavaObject);

static STRING: Class<0> = Class::new("java/lang/String");
crate::java_type!(JavaString, JavaObject, "Ljava/lang/String;", STRING);
// SAFETY: itself. The interfaces of String follow with the generated code.
unsafe impl Is<JavaString> for JavaString {}

impl JavaString {
    pub fn new(text: &str) -> NativeResult<JavaString> {
        let (env, frame) = current()?;
        let units: Vec<u16> = text.encode_utf16().collect();
        // SAFETY: the length is that of the buffer.
        unsafe {
            let raw = non_null(env, jni_call!(env, NewString, units.as_ptr(), i32::try_from(units.len())?))?;
            Ok(JavaString(JavaObject::adopt(raw, frame)))
        }
    }

    /// The text. Halves of surrogate pairs, which Java allows and Rust does not, are replaced.
    pub fn to_rust(&self) -> NativeResult<String> {
        let raw = self.live()?;
        if raw.is_null() {
            return Err(NativeError::null("the String is null"));
        }
        let env = current()?.0;
        // SAFETY: the buffer has the length of the string.
        let units = unsafe {
            let length = jni_call!(env, GetStringLength, raw);
            let mut units = vec![0u16; length as usize];
            jni_call!(env, GetStringRegion, raw, 0, length, units.as_mut_ptr());
            units
        };
        check(env)?;
        Ok(String::from_utf16_lossy(&units))
    }
}

/// Compares the text. Null, or a string that can no longer be read, equals nothing.
impl PartialEq<str> for JavaString {
    fn eq(&self, other: &str) -> bool {
        self.to_rust().is_ok_and(|text| text == other)
    }
}

impl PartialEq<&str> for JavaString {
    fn eq(&self, other: &&str) -> bool {
        *self == **other
    }
}

impl PartialEq<String> for JavaString {
    fn eq(&self, other: &String) -> bool {
        *self == **other
    }
}

impl PartialEq for JavaString {
    fn eq(&self, other: &JavaString) -> bool {
        other.to_rust().is_ok_and(|text| *self == *text)
    }
}
