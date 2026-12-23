//! Rust objects that belong to a Java object.
//!
//! Java stores a number, not an address: after `close()` a late call finds nothing instead of freed memory.

use crate::error::{NativeError, NativeResult};
use std::any::Any;
use std::cell::{RefCell, UnsafeCell};
use std::collections::HashMap;
use std::ops::{Deref, DerefMut};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, PoisonError, RwLock, RwLockReadGuard, RwLockWriteGuard};

struct Peer<T> {
    lock: RwLock<()>,
    value: UnsafeCell<T>,
}
// SAFETY: the value is only reachable through the lock, or a second time from the thread that holds it for reading.
unsafe impl<T: Send + Sync> Sync for Peer<T> {}

type Peers = HashMap<i64, Arc<dyn Any + Send + Sync>>;
static PEERS: RwLock<Option<Peers>> = RwLock::new(None);
static NEXT: AtomicI64 = AtomicI64::new(1);

thread_local! {
    /// What this thread is using right now: handle, and whether it may change it.
    static IN_USE: RefCell<Vec<(i64, bool)>> = const { RefCell::new(Vec::new()) };
}

pub(crate) fn create<T: Send + Sync + 'static>(value: T) -> i64 {
    let handle = NEXT.fetch_add(1, Ordering::Relaxed);
    let peer: Arc<dyn Any + Send + Sync> = Arc::new(Peer { lock: RwLock::new(()), value: UnsafeCell::new(value) });
    PEERS.write().unwrap_or_else(PoisonError::into_inner).get_or_insert_with(HashMap::new).insert(handle, peer);
    handle
}

/// The value is dropped now, or at the end of the last call that still uses it.
pub(crate) fn destroy(handle: i64) {
    let peer = PEERS.write().unwrap_or_else(PoisonError::into_inner).as_mut().and_then(|p| p.remove(&handle));
    drop(peer); // after the lock is released: dropping runs foreign code
}

fn find<T: Send + Sync + 'static>(handle: i64, class: &str) -> NativeResult<Arc<Peer<T>>> {
    let peer = PEERS.read().unwrap_or_else(PoisonError::into_inner).as_ref().and_then(|p| p.get(&handle)).cloned();
    peer.and_then(|p| p.downcast().ok()).ok_or_else(|| NativeError::expired(format!("{class} is closed")))
}

struct Use(i64);

impl Use {
    fn new(handle: i64, changes: bool) -> Use {
        IN_USE.with(|u| u.borrow_mut().push((handle, changes)));
        Use(handle)
    }
}

impl Drop for Use {
    fn drop(&mut self) {
        IN_USE.with(|u| {
            let mut all = u.borrow_mut();
            if let Some(i) = all.iter().rposition(|(h, _)| *h == self.0) {
                all.remove(i);
            }
        });
    }
}

/// Whether this thread is using the object already, and whether it may change it there.
fn in_use(handle: i64) -> Option<bool> {
    IN_USE.with(|u| u.borrow().iter().filter(|(h, _)| *h == handle).map(|(_, changes)| *changes).max())
}

/// Shared access. Fields are dropped in this order.
#[doc(hidden)]
pub struct Ref<T: 'static> {
    _guard: Option<RwLockReadGuard<'static, ()>>,
    _use: Use,
    peer: Arc<Peer<T>>,
}

/// Exclusive access.
#[doc(hidden)]
pub struct RefMut<T: 'static> {
    _guard: RwLockWriteGuard<'static, ()>,
    _use: Use,
    peer: Arc<Peer<T>>,
}

impl<T: Send + Sync + 'static> Ref<T> {
    pub(crate) fn new(handle: i64, class: &str) -> NativeResult<Ref<T>> {
        let peer = find::<T>(handle, class)?;
        let guard = match in_use(handle) {
            Some(true) => return Err(conflict(class)),
            // Locking for reading twice could wait for a writer that waits for us.
            Some(false) => None,
            None => {
                let guard = peer.lock.read().unwrap_or_else(PoisonError::into_inner);
                // SAFETY: the lock lives in the Arc, which is dropped after the guard.
                Some(unsafe { std::mem::transmute::<RwLockReadGuard<'_, ()>, RwLockReadGuard<'static, ()>>(guard) })
            }
        };
        Ok(Ref { _guard: guard, _use: Use::new(handle, false), peer })
    }
}

impl<T: Send + Sync + 'static> RefMut<T> {
    pub(crate) fn new(handle: i64, class: &str) -> NativeResult<RefMut<T>> {
        let peer = find::<T>(handle, class)?;
        if in_use(handle).is_some() {
            return Err(conflict(class));
        }
        let guard = peer.lock.write().unwrap_or_else(PoisonError::into_inner);
        // SAFETY: as above.
        let guard = unsafe { std::mem::transmute::<RwLockWriteGuard<'_, ()>, RwLockWriteGuard<'static, ()>>(guard) };
        Ok(RefMut { _guard: guard, _use: Use::new(handle, true), peer })
    }
}

fn conflict(class: &str) -> NativeError {
    NativeError::expired(format!("{class} is already in use by a function further up, and one of the two takes &mut"))
}

impl<T> Deref for Ref<T> {
    type Target = T;
    fn deref(&self) -> &T {
        // SAFETY: this thread holds the lock for reading.
        unsafe { &*self.peer.value.get() }
    }
}

impl<T> Deref for RefMut<T> {
    type Target = T;
    fn deref(&self) -> &T {
        // SAFETY: this thread holds the lock for writing.
        unsafe { &*self.peer.value.get() }
    }
}

impl<T> DerefMut for RefMut<T> {
    fn deref_mut(&mut self) -> &mut T {
        // SAFETY: as above.
        unsafe { &mut *self.peer.value.get() }
    }
}
