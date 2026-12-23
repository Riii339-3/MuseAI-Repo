//! What can be passed to a Java method.

use crate::error::NativeResult;
use crate::member::Value;
use crate::object::{Is, JavaObject, JavaType};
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
        })+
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
    };
}
java_argument!(JavaObject);
