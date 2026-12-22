// NativeBridge runtime: JVM / JNIEnv access, reference helpers and error types.
#pragma once

#include <jni.h>

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <stdexcept>
#include <string>
#include <utility>

namespace nativebridge {

/// Raised when the runtime itself is misused (no JVM, call on a null object, bad cast ...).
class NativeBridgeError : public std::runtime_error {
public:
    using std::runtime_error::runtime_error;
};

/// Raised when a class, method or field cannot be resolved in the running JVM.
class LinkError : public NativeBridgeError {
public:
    using NativeBridgeError::NativeBridgeError;
};

/// Raised when an instance member is used on a Java `null`.
class NullObjectError : public NativeBridgeError {
public:
    using NativeBridgeError::NativeBridgeError;
};

/// Raised when a Java object is used after close() destroyed the C++ object behind it.
class ClosedError : public NativeBridgeError {
public:
    using NativeBridgeError::NativeBridgeError;
};

namespace detail {

inline std::atomic<JavaVM*>& vmSlot() noexcept {
    static std::atomic<JavaVM*> vm{nullptr};
    return vm;
}

/// Detaches a native thread at exit, but only if NativeBridge attached it.
struct ThreadAttachment {
    JavaVM* attachedTo = nullptr;
    ThreadAttachment() = default;
    ThreadAttachment(const ThreadAttachment&) = delete;
    ThreadAttachment& operator=(const ThreadAttachment&) = delete;
    ~ThreadAttachment() {
        if (attachedTo) attachedTo->DetachCurrentThread();
    }
};

/// JNIEnv of this thread, or nullptr if there is no JVM / the thread is not attached.
inline JNIEnv* envIfAttached() noexcept {
    JavaVM* vm = vmSlot().load(std::memory_order_acquire);
    if (!vm) return nullptr;
    void* env = nullptr;
    return vm->GetEnv(&env, JNI_VERSION_1_8) == JNI_OK ? static_cast<JNIEnv*>(env) : nullptr;
}

} // namespace detail

/// Connects the runtime to a JVM. Called by the generated JNI_OnLoad.
inline void setJavaVM(JavaVM* vm) noexcept { detail::vmSlot().store(vm, std::memory_order_release); }

inline JavaVM* javaVM() {
    JavaVM* vm = detail::vmSlot().load(std::memory_order_acquire);
    if (!vm) throw NativeBridgeError("NativeBridge is not connected to a JVM (was the library loaded with NativeBridge.load?)");
    return vm;
}

/// JNIEnv for the calling thread. A JNIEnv is only valid on its own thread, so it is looked up
/// every time and never cached. Purely native threads are attached as daemon threads.
inline JNIEnv* env() {
    if (JNIEnv* attached = detail::envIfAttached()) return attached;
    JavaVM* vm = javaVM();
    void* created = nullptr;
    if (vm->AttachCurrentThreadAsDaemon(&created, nullptr) != JNI_OK || !created)
        throw NativeBridgeError("could not attach the current thread to the JVM");
    static thread_local detail::ThreadAttachment attachment;
    attachment.attachedTo = vm;
    return static_cast<JNIEnv*>(created);
}

namespace detail {

/// Owning local reference used inside the runtime.
class LocalRef {
public:
    LocalRef() noexcept = default;
    explicit LocalRef(jobject ref) noexcept : ref_(ref) {}
    LocalRef(LocalRef&& other) noexcept : ref_(std::exchange(other.ref_, nullptr)) {}
    LocalRef& operator=(LocalRef&& other) noexcept {
        std::swap(ref_, other.ref_);
        return *this;
    }
    ~LocalRef() { reset(); }

    jobject get() const noexcept { return ref_; }
    template <class T>
    T getAs() const noexcept { return static_cast<T>(ref_); }
    jobject release() noexcept { return std::exchange(ref_, nullptr); }
    void reset() noexcept {
        if (!ref_) return;
        if (JNIEnv* e = envIfAttached()) e->DeleteLocalRef(ref_);
        ref_ = nullptr;
    }

private:
    jobject ref_ = nullptr;
};

/// Decodes UTF-8 to UTF-16. Invalid sequences become U+FFFD.
inline std::u16string utf8ToUtf16(const char* data, std::size_t size) {
    std::u16string out;
    out.reserve(size);
    std::size_t i = 0;
    while (i < size) {
        const auto lead = static_cast<unsigned char>(data[i]);
        int extra = lead < 0x80 ? 0 : (lead >> 5) == 0x6 ? 1 : (lead >> 4) == 0xE ? 2 : (lead >> 3) == 0x1E ? 3 : -1;
        char32_t cp = extra == 0 ? lead : extra == 1 ? lead & 0x1Fu : extra == 2 ? lead & 0x0Fu : lead & 0x07u;
        std::size_t used = 1;
        bool ok = extra >= 0;
        for (int k = 0; ok && k < extra; ++k) {
            if (i + used >= size || (static_cast<unsigned char>(data[i + used]) & 0xC0) != 0x80) {
                ok = false;
                break;
            }
            cp = (cp << 6) | (static_cast<unsigned char>(data[i + used]) & 0x3Fu);
            ++used;
        }
        static constexpr char32_t minimum[] = {0, 0x80, 0x800, 0x10000};
        if (ok && (cp < minimum[extra] || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF))) ok = false;
        i += used;
        if (!ok) cp = 0xFFFD;
        if (cp < 0x10000) {
            out.push_back(static_cast<char16_t>(cp));
        } else {
            cp -= 0x10000;
            out.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return out;
}

/// Encodes UTF-16 as standard UTF-8 (not JNI's "modified UTF-8").
inline std::string utf16ToUtf8(const char16_t* data, std::size_t size) {
    std::string out;
    out.reserve(size);
    for (std::size_t i = 0; i < size; ++i) {
        char32_t cp = data[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < size && data[i + 1] >= 0xDC00 && data[i + 1] <= 0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) << 10) + (data[++i] - 0xDC00);
        } else if (cp >= 0xD800 && cp <= 0xDFFF) {
            cp = 0xFFFD;
        }
        if (cp < 0x80) {
            out.push_back(static_cast<char>(cp));
        } else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    return out;
}

inline std::string toStdString(JNIEnv* e, jstring value) {
    if (!value) return {};
    const jsize length = e->GetStringLength(value);
    std::u16string buffer(static_cast<std::size_t>(length), u'\0');
    if (length > 0) e->GetStringRegion(value, 0, length, reinterpret_cast<jchar*>(buffer.data()));
    return utf16ToUtf8(buffer.data(), buffer.size());
}

/// Throwable.toString() without touching the class registry. Never leaves an exception pending.
inline std::string describeThrowable(JNIEnv* e, jthrowable error) {
    std::string text = "unknown Java exception";
    LocalRef type(e->GetObjectClass(error));
    if (jmethodID method = e->GetMethodID(type.getAs<jclass>(), "toString", "()Ljava/lang/String;")) {
        LocalRef message(e->CallObjectMethod(error, method));
        if (!e->ExceptionCheck() && message.get()) text = toStdString(e, message.getAs<jstring>());
    }
    if (e->ExceptionCheck()) e->ExceptionClear();
    return text;
}

} // namespace detail

/// A Java exception that crossed into C++. Holds a global reference, so it may be moved
/// between threads or stored.
class JavaException : public NativeBridgeError {
public:
    JavaException(JNIEnv* e, jthrowable error)
        : NativeBridgeError(detail::describeThrowable(e, error)),
          ref_(static_cast<jthrowable>(e->NewGlobalRef(error)), [](jthrowable global) {
              if (JNIEnv* current = detail::envIfAttached()) current->DeleteGlobalRef(global);
          }) {}

    jthrowable throwable() const noexcept { return ref_.get(); }

    /// Makes the original Java exception pending again.
    void rethrowInJava(JNIEnv* e) const { e->Throw(ref_.get()); }

private:
    std::shared_ptr<_jthrowable> ref_;
};

/// Turns a pending Java exception into a C++ JavaException.
inline void checkException(JNIEnv* e) {
    if (!e->ExceptionCheck()) return;
    detail::LocalRef error(e->ExceptionOccurred());
    e->ExceptionClear();
    throw JavaException(e, error.getAs<jthrowable>());
}

namespace detail {

inline void throwInJava(JNIEnv* e, const char* type, const char* message) noexcept {
    if (e->ExceptionCheck()) return;
    // Not ThrowNew: it expects "modified UTF-8" and garbles emoji.
    const std::u16string wide = utf8ToUtf16(message, std::strlen(message));
    LocalRef cls(e->FindClass(type));
    if (!cls.get()) return;
    LocalRef text(e->NewString(reinterpret_cast<const jchar*>(wide.data()), static_cast<jsize>(wide.size())));
    if (!text.get()) return;
    jvalue argument;
    argument.l = text.get();
    const jmethodID constructor = e->GetMethodID(cls.getAs<jclass>(), "<init>", "(Ljava/lang/String;)V");
    if (!constructor) return;
    LocalRef error(e->NewObjectA(cls.getAs<jclass>(), constructor, &argument));
    if (error.get()) e->Throw(error.getAs<jthrowable>());
}

inline void translateCurrentException(JNIEnv* e) noexcept {
    try {
        throw;
    } catch (const JavaException& error) {
        error.rethrowInJava(e);
    } catch (const NullObjectError& error) {
        throwInJava(e, "java/lang/NullPointerException", error.what());
    } catch (const ClosedError& error) {
        throwInJava(e, "java/lang/IllegalStateException", error.what());
    } catch (const LinkError& error) {
        throwInJava(e, "java/lang/LinkageError", error.what());
    } catch (const std::exception& error) {
        throwInJava(e, "java/lang/RuntimeException", error.what());
    } catch (...) {
        throwInJava(e, "java/lang/RuntimeException", "unknown C++ exception");
    }
}

} // namespace detail

/// Wrap the body of every native method in this. C++ exceptions must not unwind through JVM
/// frames; they are converted to Java exceptions and a zero value is returned instead.
template <class F>
auto nativeBoundary(JNIEnv* e, F&& body) noexcept -> decltype(body()) {
    using R = decltype(body());
    try {
        return body();
    } catch (...) {
        detail::translateCurrentException(e);
    }
    if constexpr (!std::is_void_v<R>) return R{};
}

/// Frees every local reference created inside the scope at once.
class LocalFrame {
public:
    explicit LocalFrame(jint capacity = 64) : env_(env()) {
        if (env_->PushLocalFrame(capacity) != JNI_OK) checkException(env_);
    }
    LocalFrame(const LocalFrame&) = delete;
    LocalFrame& operator=(const LocalFrame&) = delete;
    ~LocalFrame() { env_->PopLocalFrame(nullptr); }

private:
    JNIEnv* env_;
};

} // namespace nativebridge
