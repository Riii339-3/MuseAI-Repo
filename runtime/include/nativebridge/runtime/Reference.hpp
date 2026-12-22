// NativeBridge runtime: references that outlive a native call.
#pragma once

#include <nativebridge/runtime/JavaObject.hpp>

namespace nativebridge {

namespace detail {
template <class T>
struct Arrow {
    T value;
    const T* operator->() const noexcept { return &value; }
};
} // namespace detail

/// Strong global reference: keeps the object alive, may be stored and used from any thread.
template <std::derived_from<JavaObject> T>
class Global {
public:
    Global() noexcept = default;
    Global(const T& object) : ref_(object.jniHandle() ? env()->NewGlobalRef(object.jniHandle()) : nullptr) {}
    Global(const Global& other) : ref_(other.ref_ ? env()->NewGlobalRef(other.ref_) : nullptr) {}
    Global(Global&& other) noexcept : ref_(std::exchange(other.ref_, nullptr)) {}
    Global& operator=(Global other) noexcept {
        std::swap(ref_, other.ref_);
        return *this;
    }
    ~Global() { reset(); }

    /// The object as a normal local object of the calling thread.
    T get() const { return T(adopt, ref_ ? env()->NewLocalRef(ref_) : nullptr); }
    T operator*() const { return get(); }
    detail::Arrow<T> operator->() const { return {get()}; }
    explicit operator bool() const noexcept { return ref_ != nullptr; }
    void reset() noexcept {
        if (!ref_) return;
        if (JNIEnv* e = detail::envIfAttached()) e->DeleteGlobalRef(ref_);
        ref_ = nullptr;
    }

private:
    jobject ref_ = nullptr;
};

/// Weak global reference: does not keep the object alive.
template <std::derived_from<JavaObject> T>
class Weak {
public:
    Weak() noexcept = default;
    Weak(const T& object) : ref_(object.jniHandle() ? env()->NewWeakGlobalRef(object.jniHandle()) : nullptr) {}
    Weak(const Weak&) = delete;
    Weak(Weak&& other) noexcept : ref_(std::exchange(other.ref_, nullptr)) {}
    Weak& operator=(Weak&& other) noexcept {
        std::swap(ref_, other.ref_);
        return *this;
    }
    ~Weak() {
        if (!ref_) return;
        if (JNIEnv* e = detail::envIfAttached()) e->DeleteWeakGlobalRef(ref_);
    }

    /// The object, or a null object if it has been collected.
    T lock() const { return T(adopt, ref_ ? env()->NewLocalRef(ref_) : nullptr); }

private:
    jweak ref_ = nullptr;
};

} // namespace nativebridge
