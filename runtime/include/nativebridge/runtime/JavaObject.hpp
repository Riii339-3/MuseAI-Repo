// NativeBridge runtime: JavaObject, JavaString, JavaClass and typed member access.
#pragma once

#include <nativebridge/runtime/Registry.hpp>

#include <array>
#include <concepts>
#include <ostream>
#include <type_traits>

namespace nativebridge {

class JavaObject;
class JavaString;
class JavaClass;
template <class T>
class JavaArray;

template <class... T>
struct TypeList {};

/// Tag: take ownership of an existing JNI local reference.
struct Adopt {};
inline constexpr Adopt adopt{};
/// Tag: refer to a reference owned by somebody else (e.g. a native method argument).
struct Borrow {};
inline constexpr Borrow borrow{};

/// Lazily resolved class. Constant initialised, so it costs nothing until first use.
class ClassRef {
public:
    constexpr explicit ClassRef(const char* name) noexcept : name_(name) {}
    ClassRef(const ClassRef&) = delete;
    ClassRef& operator=(const ClassRef&) = delete;

    const char* name() const noexcept { return name_; }
    jclass get() {
        jclass cls = cls_.load(std::memory_order_acquire);
        if (!cls) {
            cls = Registry::instance().findClass(name_);
            cls_.store(cls, std::memory_order_release);
        }
        return cls;
    }

private:
    const char* name_;
    std::atomic<jclass> cls_{nullptr};
};

/// Base of every generated class.
///
/// A JavaObject owns one JNI *local* reference: it is cheap, frees itself, and is only valid on
/// the thread and inside the native call that created it. Use Global<T> / Weak<T> to keep an
/// object longer or to hand it to another thread.
class JavaObject {
public:
    static constexpr std::string_view nb_java_name = "java/lang/Object";
    using nb_interfaces = TypeList<>;
    using nb_type_args = TypeList<>;
    using nb_super_ = void;

    static ClassRef& nb_class() {
        static constinit ClassRef ref{"java/lang/Object"};
        return ref;
    }

    JavaObject() noexcept = default;
    JavaObject(std::nullptr_t) noexcept {}
    JavaObject(Adopt, jobject ref) noexcept : ref_(ref), owned_(ref != nullptr) {}
    JavaObject(Borrow, jobject ref) noexcept : ref_(ref) {}

    JavaObject(const JavaObject& other) : ref_(other.ref_ ? env()->NewLocalRef(other.ref_) : nullptr), owned_(ref_ != nullptr) {}
    JavaObject(JavaObject&& other) noexcept
        : ref_(std::exchange(other.ref_, nullptr)), owned_(std::exchange(other.owned_, false)) {}
    JavaObject& operator=(const JavaObject& other) {
        if (this != &other) *this = JavaObject(other);
        return *this;
    }
    JavaObject& operator=(JavaObject&& other) noexcept {
        std::swap(ref_, other.ref_);
        std::swap(owned_, other.owned_);
        return *this;
    }
    ~JavaObject() {
        if (!owned_) return;
        if (JNIEnv* e = detail::envIfAttached()) e->DeleteLocalRef(ref_);
    }

    /// Raw reference. Still owned by this object.
    jobject jniHandle() const noexcept { return ref_; }

    /// Gives the reference away, e.g. as the result of a native method.
    jobject releaseHandle() {
        jobject result = owned_ || !ref_ ? ref_ : env()->NewLocalRef(ref_);
        ref_ = nullptr;
        owned_ = false;
        return result;
    }

    bool isNull() const noexcept { return ref_ == nullptr; }
    explicit operator bool() const noexcept { return ref_ != nullptr; }

    /// Java `instanceof`.
    template <std::derived_from<JavaObject> T>
    bool instanceOf() const {
        return ref_ && env()->IsInstanceOf(ref_, T::nb_class().get());
    }

    /// Checked cast. Java null stays null; a wrong type throws NativeBridgeError.
    template <std::derived_from<JavaObject> T>
    T as() const {
        if (ref_ && !JavaObject::instanceOf<T>())
            throw NativeBridgeError("ClassCastException: object is not a " + std::string(T::nb_class().name()));
        return T(adopt, ref_ ? env()->NewLocalRef(ref_) : nullptr);
    }

    // java.lang.Object
    JavaClass getClass() const;
    JavaString toString() const;
    int32_t hashCode() const;
    bool equals(const JavaObject& other) const;

    /// Untyped access for members that are not part of the generated API.
    template <class R = JavaObject, class... A>
    R call(const char* name, const char* descriptor, const A&... args) const;
    template <class T = JavaObject>
    T getField(const char* name, const char* descriptor) const;
    template <class T>
    void setField(const char* name, const char* descriptor, const T& value) const;

    // The operators are friends, so that the implicit conversions to JavaString cannot make
    // comparisons between unrelated types ambiguous.

    /// Reference identity (Java `==`).
    friend bool operator==(const JavaObject& a, const JavaObject& b) { return env()->IsSameObject(a.ref_, b.ref_); }
    friend bool operator==(const JavaObject& a, std::nullptr_t) noexcept { return !a.ref_; }

private:
    jobject ref_ = nullptr;
    bool owned_ = false;
};

/// java.lang.String. Converts implicitly from C++ strings (UTF-8).
class JavaString : public JavaObject {
public:
    static constexpr std::string_view nb_java_name = "java/lang/String";
    using nb_super_ = JavaObject;
    static ClassRef& nb_class() {
        static constinit ClassRef ref{"java/lang/String"};
        return ref;
    }

    using JavaObject::JavaObject;
    JavaString() noexcept = default;
    JavaString(const char* utf8) : JavaString(utf8 ? make(utf8) : JavaString()) {}
    JavaString(const std::string& utf8) : JavaString(make(utf8)) {}
    JavaString(std::string_view utf8) : JavaString(make(utf8)) {}

    /// UTF-8 copy. Java null yields an empty string.
    std::string str() const { return detail::toStdString(env(), static_cast<jstring>(jniHandle())); }
    operator std::string() const { return str(); }

    /// Length in UTF-16 code units, as in Java.
    int32_t length() const {
        if (JavaObject::isNull()) throw NullObjectError("String.length() called on null");
        return env()->GetStringLength(static_cast<jstring>(jniHandle()));
    }

    /// Compares contents, unlike == on other objects.
    friend bool operator==(const JavaString& a, std::string_view b) { return !a.isNull() && a.str() == b; }
    friend bool operator==(const JavaString& a, const char* b) { return a == std::string_view(b); }
    friend bool operator==(const JavaString& a, const std::string& b) { return a == std::string_view(b); }
    friend bool operator==(const JavaString& a, const JavaString& b) {
        return a.isNull() || b.isNull() ? a.isNull() == b.isNull() : a.str() == b.str();
    }
    friend bool operator==(const JavaString& a, std::nullptr_t) noexcept { return a.isNull(); }
    friend std::ostream& operator<<(std::ostream& out, const JavaString& s) { return s.isNull() ? out << "null" : out << s.str(); }

private:
    static JavaString make(std::string_view utf8) {
        const std::u16string wide = detail::utf8ToUtf16(utf8.data(), utf8.size());
        JNIEnv* e = env();
        jstring created = e->NewString(reinterpret_cast<const jchar*>(wide.data()), static_cast<jsize>(wide.size()));
        checkException(e);
        return JavaString(adopt, created);
    }
};

namespace detail {

template <class T>
concept JavaRef = std::derived_from<T, JavaObject>;

inline jvalue toJvalue(bool v) noexcept { jvalue r; r.z = v ? JNI_TRUE : JNI_FALSE; return r; }
inline jvalue toJvalue(int8_t v) noexcept { jvalue r; r.b = v; return r; }
inline jvalue toJvalue(char16_t v) noexcept { jvalue r; r.c = static_cast<jchar>(v); return r; }
inline jvalue toJvalue(int16_t v) noexcept { jvalue r; r.s = v; return r; }
inline jvalue toJvalue(int32_t v) noexcept { jvalue r; r.i = v; return r; }
inline jvalue toJvalue(int64_t v) noexcept { jvalue r; r.j = v; return r; }
inline jvalue toJvalue(float v) noexcept { jvalue r; r.f = v; return r; }
inline jvalue toJvalue(double v) noexcept { jvalue r; r.d = v; return r; }
inline jvalue toJvalue(const JavaObject& v) noexcept { jvalue r; r.l = v.jniHandle(); return r; }

template <class R>
inline constexpr bool alwaysFalse = false;

/// Runs a JNI call, turns a pending exception into JavaException and wraps the result.
template <class R, class F>
R invoke(JNIEnv* e, F&& jniCall) {
    if constexpr (std::is_void_v<R>) {
        jniCall();
        checkException(e);
    } else {
        auto result = jniCall();
        checkException(e);
        if constexpr (JavaRef<R>) return R(adopt, result);
        else if constexpr (std::is_same_v<R, bool>) return result != JNI_FALSE;
        else return static_cast<R>(result);
    }
}

template <class R>
auto callInstance(JNIEnv* e, jobject o, jmethodID m, const jvalue* a) {
    if constexpr (std::is_void_v<R>) e->CallVoidMethodA(o, m, a);
    else if constexpr (JavaRef<R>) return e->CallObjectMethodA(o, m, a);
    else if constexpr (std::is_same_v<R, bool>) return e->CallBooleanMethodA(o, m, a);
    else if constexpr (std::is_same_v<R, int8_t>) return e->CallByteMethodA(o, m, a);
    else if constexpr (std::is_same_v<R, char16_t>) return e->CallCharMethodA(o, m, a);
    else if constexpr (std::is_same_v<R, int16_t>) return e->CallShortMethodA(o, m, a);
    else if constexpr (std::is_same_v<R, int32_t>) return e->CallIntMethodA(o, m, a);
    else if constexpr (std::is_same_v<R, int64_t>) return e->CallLongMethodA(o, m, a);
    else if constexpr (std::is_same_v<R, float>) return e->CallFloatMethodA(o, m, a);
    else if constexpr (std::is_same_v<R, double>) return e->CallDoubleMethodA(o, m, a);
    else static_assert(alwaysFalse<R>, "not a JNI type");
}

template <class R>
auto callStatic(JNIEnv* e, jclass c, jmethodID m, const jvalue* a) {
    if constexpr (std::is_void_v<R>) e->CallStaticVoidMethodA(c, m, a);
    else if constexpr (JavaRef<R>) return e->CallStaticObjectMethodA(c, m, a);
    else if constexpr (std::is_same_v<R, bool>) return e->CallStaticBooleanMethodA(c, m, a);
    else if constexpr (std::is_same_v<R, int8_t>) return e->CallStaticByteMethodA(c, m, a);
    else if constexpr (std::is_same_v<R, char16_t>) return e->CallStaticCharMethodA(c, m, a);
    else if constexpr (std::is_same_v<R, int16_t>) return e->CallStaticShortMethodA(c, m, a);
    else if constexpr (std::is_same_v<R, int32_t>) return e->CallStaticIntMethodA(c, m, a);
    else if constexpr (std::is_same_v<R, int64_t>) return e->CallStaticLongMethodA(c, m, a);
    else if constexpr (std::is_same_v<R, float>) return e->CallStaticFloatMethodA(c, m, a);
    else if constexpr (std::is_same_v<R, double>) return e->CallStaticDoubleMethodA(c, m, a);
    else static_assert(alwaysFalse<R>, "not a JNI type");
}

template <class R>
auto readField(JNIEnv* e, jobject o, jfieldID f) {
    if constexpr (JavaRef<R>) return e->GetObjectField(o, f);
    else if constexpr (std::is_same_v<R, bool>) return e->GetBooleanField(o, f);
    else if constexpr (std::is_same_v<R, int8_t>) return e->GetByteField(o, f);
    else if constexpr (std::is_same_v<R, char16_t>) return e->GetCharField(o, f);
    else if constexpr (std::is_same_v<R, int16_t>) return e->GetShortField(o, f);
    else if constexpr (std::is_same_v<R, int32_t>) return e->GetIntField(o, f);
    else if constexpr (std::is_same_v<R, int64_t>) return e->GetLongField(o, f);
    else if constexpr (std::is_same_v<R, float>) return e->GetFloatField(o, f);
    else if constexpr (std::is_same_v<R, double>) return e->GetDoubleField(o, f);
    else static_assert(alwaysFalse<R>, "not a JNI type");
}

template <class R>
auto readStaticField(JNIEnv* e, jclass c, jfieldID f) {
    if constexpr (JavaRef<R>) return e->GetStaticObjectField(c, f);
    else if constexpr (std::is_same_v<R, bool>) return e->GetStaticBooleanField(c, f);
    else if constexpr (std::is_same_v<R, int8_t>) return e->GetStaticByteField(c, f);
    else if constexpr (std::is_same_v<R, char16_t>) return e->GetStaticCharField(c, f);
    else if constexpr (std::is_same_v<R, int16_t>) return e->GetStaticShortField(c, f);
    else if constexpr (std::is_same_v<R, int32_t>) return e->GetStaticIntField(c, f);
    else if constexpr (std::is_same_v<R, int64_t>) return e->GetStaticLongField(c, f);
    else if constexpr (std::is_same_v<R, float>) return e->GetStaticFloatField(c, f);
    else if constexpr (std::is_same_v<R, double>) return e->GetStaticDoubleField(c, f);
    else static_assert(alwaysFalse<R>, "not a JNI type");
}

template <class R>
void writeField(JNIEnv* e, jobject o, jfieldID f, jvalue v) {
    if constexpr (JavaRef<R>) e->SetObjectField(o, f, v.l);
    else if constexpr (std::is_same_v<R, bool>) e->SetBooleanField(o, f, v.z);
    else if constexpr (std::is_same_v<R, int8_t>) e->SetByteField(o, f, v.b);
    else if constexpr (std::is_same_v<R, char16_t>) e->SetCharField(o, f, v.c);
    else if constexpr (std::is_same_v<R, int16_t>) e->SetShortField(o, f, v.s);
    else if constexpr (std::is_same_v<R, int32_t>) e->SetIntField(o, f, v.i);
    else if constexpr (std::is_same_v<R, int64_t>) e->SetLongField(o, f, v.j);
    else if constexpr (std::is_same_v<R, float>) e->SetFloatField(o, f, v.f);
    else if constexpr (std::is_same_v<R, double>) e->SetDoubleField(o, f, v.d);
    else static_assert(alwaysFalse<R>, "not a JNI type");
    checkException(e);
}

template <class R>
void writeStaticField(JNIEnv* e, jclass c, jfieldID f, jvalue v) {
    if constexpr (JavaRef<R>) e->SetStaticObjectField(c, f, v.l);
    else if constexpr (std::is_same_v<R, bool>) e->SetStaticBooleanField(c, f, v.z);
    else if constexpr (std::is_same_v<R, int8_t>) e->SetStaticByteField(c, f, v.b);
    else if constexpr (std::is_same_v<R, char16_t>) e->SetStaticCharField(c, f, v.c);
    else if constexpr (std::is_same_v<R, int16_t>) e->SetStaticShortField(c, f, v.s);
    else if constexpr (std::is_same_v<R, int32_t>) e->SetStaticIntField(c, f, v.i);
    else if constexpr (std::is_same_v<R, int64_t>) e->SetStaticLongField(c, f, v.j);
    else if constexpr (std::is_same_v<R, float>) e->SetStaticFloatField(c, f, v.f);
    else if constexpr (std::is_same_v<R, double>) e->SetStaticDoubleField(c, f, v.d);
    else static_assert(alwaysFalse<R>, "not a JNI type");
    checkException(e);
}

[[noreturn]] inline void throwNull(const char* owner, const char* member) {
    throw NullObjectError(std::string(owner) + "." + member + " used on null");
}

/// A failed lookup leaves a NoSuchMethodError or similar pending; it becomes part of the message.
[[noreturn]] inline void throwUnresolved(JNIEnv* e, std::string member, jobject owner = nullptr) {
    std::string reason;
    LocalRef error(e->ExceptionOccurred());
    e->ExceptionClear();
    if (error.get()) reason = ": " + describeThrowable(e, error.getAs<jthrowable>());
    if (owner) member += " in " + JavaObject(borrow, owner).toString().str();
    throw LinkError("cannot resolve " + member + reason);
}

/// Shared part of MethodRef and FieldRef: owner + name + descriptor, resolved on first use.
template <class Id>
class MemberRef {
public:
    constexpr MemberRef(ClassRef& (*owner)(), const char* name, const char* descriptor) noexcept
        : owner_(owner), name_(name), descriptor_(descriptor) {}
    MemberRef(const MemberRef&) = delete;
    MemberRef& operator=(const MemberRef&) = delete;

protected:
    template <class Lookup>
    Id resolve(JNIEnv* e, Lookup&& lookup) const {
        Id id = id_.load(std::memory_order_acquire);
        if (id) return id;
        const char* owner = owner_().name();
        jclass cls = owner_().get();
        const Registry& registry = Registry::instance();
        const std::string name = registry.runtimeMemberName(owner, name_, descriptor_);
        const std::string descriptor = registry.runtimeDescriptor(descriptor_);
        id = lookup(cls, name.c_str(), descriptor.c_str());
        if (!id) {
            throwUnresolved(e, std::string(owner) + "." + name_ + " " + descriptor_ + " (runtime name " + name + " " + descriptor + ")");
        }
        id_.store(id, std::memory_order_release);
        return id;
    }

    ClassRef& (*owner_)();
    const char* name_;
    const char* descriptor_;
    mutable std::atomic<Id> id_{nullptr};
};

} // namespace detail

/// A Java method. Generated code keeps one `static constinit MethodRef` per method.
class MethodRef : public detail::MemberRef<jmethodID> {
public:
    using MemberRef::MemberRef;

    template <class R, class... A>
    R call(const JavaObject& self, const A&... args) const {
        if (!self) detail::throwNull(owner_().name(), name_);
        JNIEnv* e = env();
        const jmethodID id = resolve(e, [&](jclass c, const char* n, const char* d) { return e->GetMethodID(c, n, d); });
        const std::array<jvalue, sizeof...(A) + 1> values{detail::toJvalue(args)..., jvalue{}};
        return detail::invoke<R>(e, [&] { return detail::callInstance<R>(e, self.jniHandle(), id, values.data()); });
    }

    template <class R, class... A>
    R callStatic(const A&... args) const {
        JNIEnv* e = env();
        const jmethodID id = resolve(e, [&](jclass c, const char* n, const char* d) { return e->GetStaticMethodID(c, n, d); });
        jclass cls = owner_().get();
        const std::array<jvalue, sizeof...(A) + 1> values{detail::toJvalue(args)..., jvalue{}};
        return detail::invoke<R>(e, [&] { return detail::callStatic<R>(e, cls, id, values.data()); });
    }

    template <class R, class... A>
    R construct(const A&... args) const {
        JNIEnv* e = env();
        const jmethodID id = resolve(e, [&](jclass c, const char* n, const char* d) { return e->GetMethodID(c, n, d); });
        const std::array<jvalue, sizeof...(A) + 1> values{detail::toJvalue(args)..., jvalue{}};
        jobject created = e->NewObjectA(owner_().get(), id, values.data());
        checkException(e);
        return R(adopt, created);
    }
};

/// A Java field.
class FieldRef : public detail::MemberRef<jfieldID> {
public:
    using MemberRef::MemberRef;

    template <class T>
    T get(const JavaObject& self) const {
        if (!self) detail::throwNull(owner_().name(), name_);
        JNIEnv* e = env();
        const jfieldID id = instanceId(e);
        return detail::invoke<T>(e, [&] { return detail::readField<T>(e, self.jniHandle(), id); });
    }

    template <class T>
    void set(const JavaObject& self, const T& value) const {
        if (!self) detail::throwNull(owner_().name(), name_);
        JNIEnv* e = env();
        detail::writeField<T>(e, self.jniHandle(), instanceId(e), detail::toJvalue(value));
    }

    template <class T>
    T getStatic() const {
        JNIEnv* e = env();
        const jfieldID id = staticId(e);
        return detail::invoke<T>(e, [&] { return detail::readStaticField<T>(e, owner_().get(), id); });
    }

    template <class T>
    void setStatic(const T& value) const {
        JNIEnv* e = env();
        const jfieldID id = staticId(e);
        detail::writeStaticField<T>(e, owner_().get(), id, detail::toJvalue(value));
    }

private:
    jfieldID instanceId(JNIEnv* e) const {
        return resolve(e, [&](jclass c, const char* n, const char* d) { return e->GetFieldID(c, n, d); });
    }
    jfieldID staticId(JNIEnv* e) const {
        return resolve(e, [&](jclass c, const char* n, const char* d) { return e->GetStaticFieldID(c, n, d); });
    }
};

/// java.lang.Class
class JavaClass : public JavaObject {
public:
    static constexpr std::string_view nb_java_name = "java/lang/Class";
    using nb_super_ = JavaObject;
    static ClassRef& nb_class() {
        static constinit ClassRef ref{"java/lang/Class"};
        return ref;
    }
    using JavaObject::JavaObject;
    JavaClass() noexcept = default;

    /// Class object of a generated type: JavaClass::of<MinecraftServer>()
    template <std::derived_from<JavaObject> T>
    static JavaClass of() { return JavaClass(adopt, env()->NewLocalRef(T::nb_class().get())); }

    /// Looks a class up by compile-time internal name, e.g. "net/minecraft/server/MinecraftServer".
    static JavaClass forName(std::string_view internalName) {
        return JavaClass(adopt, env()->NewLocalRef(Registry::instance().findClass(internalName)));
    }

    JavaString getName() const {
        static constinit MethodRef m{&nb_class, "getName", "()Ljava/lang/String;"};
        return m.call<JavaString>(*this);
    }
    JavaString getSimpleName() const {
        static constinit MethodRef m{&nb_class, "getSimpleName", "()Ljava/lang/String;"};
        return m.call<JavaString>(*this);
    }
    bool isInstance(const JavaObject& object) const {
        return object && !JavaObject::isNull() && env()->IsInstanceOf(object.jniHandle(), static_cast<jclass>(jniHandle()));
    }
};

inline JavaClass JavaObject::getClass() const {
    if (!ref_) detail::throwNull("java/lang/Object", "getClass");
    return JavaClass(adopt, env()->GetObjectClass(ref_));
}
inline JavaString JavaObject::toString() const {
    static constinit MethodRef m{&nb_class, "toString", "()Ljava/lang/String;"};
    return m.call<JavaString>(*this);
}
inline int32_t JavaObject::hashCode() const {
    static constinit MethodRef m{&nb_class, "hashCode", "()I"};
    return m.call<int32_t>(*this);
}
inline bool JavaObject::equals(const JavaObject& other) const {
    static constinit MethodRef m{&nb_class, "equals", "(Ljava/lang/Object;)Z"};
    return m.call<bool>(*this, other);
}

namespace detail {

/// Untyped members are looked up on the object's own class, so only the descriptor is remapped.
template <class R, class... A>
R callUntyped(const JavaObject& self, const char* name, const char* descriptor, const A&... args) {
    if (!self) throwNull("java/lang/Object", name);
    JNIEnv* e = env();
    LocalRef cls(e->GetObjectClass(self.jniHandle()));
    const jmethodID id = e->GetMethodID(cls.getAs<jclass>(), name, Registry::instance().runtimeDescriptor(descriptor).c_str());
    if (!id) throwUnresolved(e, std::string(name) + " " + descriptor, cls.get());
    const std::array<jvalue, sizeof...(A) + 1> values{toJvalue(args)..., jvalue{}};
    return invoke<R>(e, [&] { return callInstance<R>(e, self.jniHandle(), id, values.data()); });
}

} // namespace detail

template <class R, class... A>
R JavaObject::call(const char* name, const char* descriptor, const A&... args) const {
    return detail::callUntyped<R>(*this, name, descriptor, args...);
}

namespace detail {
inline jfieldID untypedField(JNIEnv* e, const JavaObject& self, const char* name, const char* descriptor) {
    if (!self) throwNull("java/lang/Object", name);
    LocalRef cls(e->GetObjectClass(self.jniHandle()));
    const jfieldID id = e->GetFieldID(cls.getAs<jclass>(), name, Registry::instance().runtimeDescriptor(descriptor).c_str());
    if (!id) throwUnresolved(e, std::string(name) + " " + descriptor, cls.get());
    return id;
}
} // namespace detail

template <class T>
T JavaObject::getField(const char* name, const char* descriptor) const {
    JNIEnv* e = env();
    const jfieldID id = detail::untypedField(e, *this, name, descriptor);
    return detail::invoke<T>(e, [&] { return detail::readField<T>(e, ref_, id); });
}

template <class T>
void JavaObject::setField(const char* name, const char* descriptor, const T& value) const {
    JNIEnv* e = env();
    const jfieldID id = detail::untypedField(e, *this, name, descriptor);
    detail::writeField<T>(e, ref_, id, detail::toJvalue(value));
}

namespace detail {

template <class T>
constexpr bool isSubtypeOf(std::string_view name);

template <class... I>
constexpr bool anySubtypeOf(TypeList<I...>, [[maybe_unused]] std::string_view name) {
    return (isSubtypeOf<I>(name) || ...);
}

/// Java subtype test on erased names. C++ only inherits from the superclass; interfaces are
/// recorded in nb_interfaces.
template <class T>
constexpr bool isSubtypeOf(std::string_view name) {
    if (T::nb_java_name == name) return true;
    if (anySubtypeOf(typename T::nb_interfaces{}, name)) return true;
    if constexpr (!std::is_void_v<typename T::nb_super_>) return isSubtypeOf<typename T::nb_super_>(name);
    else return false;
}

template <class From, class To>
concept ConvertsToInterface = JavaRef<From> && !std::derived_from<From, To> && isSubtypeOf<From>(To::nb_java_name);

} // namespace detail
/// Whether a class exists in the running program. Useful for `compileOnly` dependencies, which are
/// compiled against but may be missing at run time.
template <std::derived_from<JavaObject> T>
bool isAvailable() {
    try {
        return T::nb_class().get() != nullptr;
    } catch (const LinkError&) {
        return false;
    }
}

} // namespace nativebridge

/// Boilerplate shared by all generated classes. nb_super_, nb_interfaces and nb_type_args are
/// declared next to it by the generator.
#define NATIVEBRIDGE_CLASS(Self, JavaName)                                                             \
    static constexpr ::std::string_view nb_java_name = JavaName;                                       \
    static ::nativebridge::ClassRef& nb_class() {                                                      \
        static constinit ::nativebridge::ClassRef ref{JavaName};                                       \
        return ref;                                                                                    \
    }                                                                                                  \
    Self() noexcept = default;                                                                         \
    Self(::std::nullptr_t) noexcept {}                                                                 \
    Self(::nativebridge::Adopt tag, jobject ref) noexcept : nb_super_(tag, ref) {}                     \
    Self(::nativebridge::Borrow tag, jobject ref) noexcept : nb_super_(tag, ref) {}                    \
    template <class NbFrom>                                                                            \
        requires ::nativebridge::detail::ConvertsToInterface<NbFrom, Self>                             \
    Self(const NbFrom& other)                                                                          \
        : nb_super_(::nativebridge::adopt,                                                             \
                    other.jniHandle() ? ::nativebridge::env()->NewLocalRef(other.jniHandle()) : nullptr) {}
