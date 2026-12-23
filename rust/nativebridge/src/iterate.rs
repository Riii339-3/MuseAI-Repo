//! `for` over everything that implements `java.lang.Iterable`.

use crate::error::{NativeError, NativeResult};
use crate::member::{Checked, Class};
use crate::object::{JavaObject, JavaType};
use std::marker::PhantomData;

static ITERABLE: Class<1> = Class::new("java/lang/Iterable");
static ITERATOR: Class<2> = Class::new("java/util/Iterator");

/// Iterates over a Java collection. Every step calls Java and can fail, for example with a
/// `ConcurrentModificationException`; after an error it ends.
pub struct JavaIter<E> {
    state: State,
    _element: PhantomData<E>,
}

enum State {
    Active(JavaObject),
    Failed(NativeError),
    Done,
}

impl<E: JavaType> JavaIter<E> {
    #[doc(hidden)]
    pub fn new(iterable: &impl JavaType) -> JavaIter<E> {
        let state = match ITERABLE.call::<JavaObject>(iterable, 0, "iterator", "()Ljava/util/Iterator;", &[]) {
            Ok(iterator) => State::Active(iterator),
            Err(e) => State::Failed(e),
        };
        JavaIter { state, _element: PhantomData }
    }
}

impl<E: JavaType> Iterator for JavaIter<E> {
    type Item = NativeResult<E>;

    fn next(&mut self) -> Option<NativeResult<E>> {
        let iterator = match std::mem::replace(&mut self.state, State::Done) {
            State::Active(iterator) => iterator,
            State::Failed(e) => return Some(Err(e)),
            State::Done => return None,
        };
        match ITERATOR.call(&iterator, 0, "hasNext", "()Z", &[]) {
            Ok(false) => return None,
            Ok(true) => {}
            Err(e) => return Some(Err(e)),
        }
        let next = ITERATOR.call::<E>(&iterator, 1, "next", "()Ljava/lang/Object;", &[]).and_then(Checked::check);
        if next.is_ok() {
            self.state = State::Active(iterator);
        }
        Some(next)
    }
}
