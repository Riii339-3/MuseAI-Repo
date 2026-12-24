//! What can be passed to a Java method.

use crate::error::{NativeError, NativeResult};
use crate::member::Value;
use crate::object::{class_name, Is, JavaObject, JavaType};
use crate::reference::Global;
use crate::string::JavaString;
use jni::sys;
use std::ptr::null_mut;

/// Something Java accepts where it wants a `T`: a value or reference of T or a class derived from it, an
/// `Option` of those, [`Null`], a [`Global`], text for a String, a slice for an array.
///
/// A `NativeResult` works too and passes its error on, so `player.send_system_message(Component::literal("hi"))`
/// needs no `?` in the middle.
#[diagnostic::on_unimplemented(message = "Java does not accept `{Self}` as `{T}`", label = "not a `{T}`")]
pub trait Arg<T> {
    #[doc(hidden)]
    fn pass(self) -> NativeResult<Passed>;
}

/// Keeps an argument alive during the call.
#[doc(hidden)]
pub struct Passed {
    raw: sys::jobject,
    _owned: Option<JavaObject>,
}

impl Passed {
    pub fn borrowed(object: &JavaObject) -> NativeResult<Passed> {
        Ok(Passed { raw: object.live()?, _owned: None })
    }

    pub fn owned(object: JavaObject) -> NativeResult<Passed> {
        Ok(Passed { raw: object.live()?, _owned: Some(object) })
    }

    /// Java's generics are gone at run time, and JNI checks nothing: makes sure that the object fits the type
    /// Java really has there.
    pub fn check<T: JavaType>(self) -> NativeResult<Passed> {
        // SAFETY: a live reference or null, only borrowed.
        let object = std::mem::ManuallyDrop::new(unsafe { JavaObject::adopt(self.raw, crate::vm::GLOBAL) });
        if object.is_null() || object.instance_of::<T>()? {
            return Ok(self);
        }
        Err(NativeError::cast(format!("{} is not a {}", object.get_class()?.get_name()?, class_name::<T>())))
    }

    #[inline]
    pub fn value(&self) -> Value {
        Value(sys::jvalue { l: self.raw })
    }
}

/// Java's `null`.
#[derive(Clone, Copy, Debug)]
pub struct Null;

impl<T: JavaType> Arg<T> for Null {
    fn pass(self) -> NativeResult<Passed> {
        Ok(Passed { raw: null_mut(), _owned: None })
    }
}

/// An argument that is there, unlike an `Option` or [`Null`].
#[diagnostic::on_unimplemented(message = "`{Self}` may be missing, but this field is never null")]
pub trait Present {}

/// What can be stored in a field that may be null: everything Java accepts as a `T`, or an `Option`.
///
/// For the `Option` there is exactly one form, `Option<&T>`. Otherwise Rust could not tell the type of a `None`.
#[diagnostic::on_unimplemented(
    message = "`{Self}` cannot be stored in a field of type `{T}`",
    note = "pass the object, `Some(&object)` or `None`; an `Option` that owns its object needs `.as_ref()`"
)]
pub trait NullableArg<T> {
    #[doc(hidden)]
    fn pass_nullable(self) -> NativeResult<Passed>;
}

impl<T, A: Arg<T> + Present> NullableArg<T> for A {
    fn pass_nullable(self) -> NativeResult<Passed> {
        self.pass()
    }
}

impl<T: JavaType> NullableArg<T> for Null {
    fn pass_nullable(self) -> NativeResult<Passed> {
        Arg::<T>::pass(self)
    }
}

impl<T: JavaType> NullableArg<T> for Option<&T> {
    fn pass_nullable(self) -> NativeResult<Passed> {
        self.map_or_else(|| Arg::<T>::pass(Null), |object| Passed::borrowed(object.as_object()))
    }
}

/// What can be stored in a `String` field that may be null: text, a [`JavaString`] or an `Option<String>`.
#[diagnostic::on_unimplemented(
    message = "`{Self}` cannot be stored in a String field",
    note = "pass the text, `Some(text)` with a `String`, or `None`"
)]
pub trait NullableText {
    #[doc(hidden)]
    fn pass_nullable(self) -> NativeResult<Passed>;
}

impl<A: Arg<JavaString> + Present> NullableText for A {
    fn pass_nullable(self) -> NativeResult<Passed> {
        self.pass()
    }
}

impl NullableText for Null {
    fn pass_nullable(self) -> NativeResult<Passed> {
        Arg::<JavaString>::pass(self)
    }
}

impl NullableText for Option<String> {
    fn pass_nullable(self) -> NativeResult<Passed> {
        Arg::<JavaString>::pass(self)
    }
}

impl<A> Present for NativeResult<A> {}
impl<T: JavaType> Present for &Global<T> {}

impl<T: JavaType, A: Arg<T>> Arg<T> for Option<A> {
    fn pass(self) -> NativeResult<Passed> {
        self.map_or_else(|| Arg::<T>::pass(Null), A::pass)
    }
}

impl<T, A: Arg<T>> Arg<T> for NativeResult<A> {
    fn pass(self) -> NativeResult<Passed> {
        self?.pass()
    }
}

impl<T, U: Is<T>> Arg<T> for &Global<U> {
    fn pass(self) -> NativeResult<Passed> {
        Passed::borrowed(self.as_object())
    }
}

macro_rules! text {
    ($($text:ty),+) => {
        $(impl<T> Arg<T> for $text where JavaString: Is<T> {
            fn pass(self) -> NativeResult<Passed> {
                Passed::owned(JavaString::new(&self)?.into_object())
            }
        }
        impl Present for $text {})+
    };
}
text!(&str, String, &String);

// Not one implementation for all `U: Is<T>`: other crates could then make `String` a Java type.
#[doc(hidden)]
#[macro_export]
macro_rules! java_argument {
    ($name:ident $(<$($p:ident),+>)?) => {
        impl<ArgT $($(, $p: $crate::JavaType)+)?> $crate::Arg<ArgT> for &$name $(<$($p),+>)? where $name $(<$($p),+>)?: $crate::Is<ArgT> {
            #[inline]
            fn pass(self) -> $crate::NativeResult<$crate::rt::Passed> { $crate::rt::Passed::borrowed($crate::JavaType::as_object(self)) }
        }
        impl<ArgT $($(, $p: $crate::JavaType)+)?> $crate::Arg<ArgT> for $name $(<$($p),+>)? where $name $(<$($p),+>)?: $crate::Is<ArgT> {
            #[inline]
            fn pass(self) -> $crate::NativeResult<$crate::rt::Passed> { $crate::rt::Passed::owned($crate::JavaType::into_object(self)) }
        }
        impl $(<$($p),+>)? $crate::rt::Present for &$name $(<$($p),+>)? {}
        impl $(<$($p),+>)? $crate::rt::Present for $name $(<$($p),+>)? {}
    };
}
java_argument!(JavaObject);
