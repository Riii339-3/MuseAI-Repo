// NativeBridge runtime: C++ functions that Java calls.
//
//   /// Shown in Java too.
//   NB_NATIVE_CLASS("com.example.NativeMath")
//   class NativeMath {
//   public:
//       NB_NATIVE_STATIC static int add(int a, int b);
//   };
//
// The build reads such classes with Clang and generates com/example/NativeMath.java with matching
// `native` methods, the JNI functions behind them and their registration. For the compiler the
// macros mean nothing, so the class stays ordinary C++.
#pragma once

#include <nativebridge/runtime/Bootstrap.hpp>

#include <vector>

/// Before a class or struct at namespace scope: Java gets a class with this name.
#define NB_NATIVE_CLASS(javaName) NATIVEBRIDGE_MARK_("class", javaName)
/// Before a public static member function: becomes a `static native` method.
#define NB_NATIVE_STATIC NATIVEBRIDGE_MARK_MEMBER_("static", "")
/// Before a public non-static member function: becomes a `native` method. Needs NB_NATIVE_CONSTRUCTOR.
#define NB_NATIVE_METHOD NATIVEBRIDGE_MARK_MEMBER_("method", "")
/// Before a public constructor: `new` in Java creates the C++ object, close() or the garbage
/// collector destroys it.
#define NB_NATIVE_CONSTRUCTOR NATIVEBRIDGE_MARK_MEMBER_("constructor", "")
/// Before one of the macros above: the Java name, if it is not the C++ name.
#define NB_JAVA_NAME(name) NATIVEBRIDGE_MARK_("name", name)
/// Before one of the macros above: "public" (the default), "protected", "package" or "private".
#define NB_JAVA_ACCESS(access) NATIVEBRIDGE_MARK_("access", access)

#define NATIVEBRIDGE_STRING_(x) #x
#define NATIVEBRIDGE_STRING(x) NATIVEBRIDGE_STRING_(x)
#ifdef NATIVEBRIDGE_ANALYSIS
// Only while the build looks for native classes. The nested class gives it a place inside the scope
// of the class, where the types of the next function mean the same as in its declaration.
#define NATIVEBRIDGE_MARK_(kind, value) \
    static_assert(true, "nativebridge\n" kind "\n" value "\n" NATIVEBRIDGE_STRING(__LINE__) "\n" __FILE__);
#define NATIVEBRIDGE_MARK_MEMBER_(kind, value) \
    struct NATIVEBRIDGE_CONCAT(nativebridge_scope_, __COUNTER__); \
    NATIVEBRIDGE_MARK_(kind, value)
#else
#define NATIVEBRIDGE_MARK_(kind, value) static_assert(true, kind value);
#define NATIVEBRIDGE_MARK_MEMBER_(kind, value) NATIVEBRIDGE_MARK_(kind, value)
#endif

namespace nativebridge {

/// Conversions used by the generated JNI functions.
namespace native {

template <class T>
struct Convert; // the build reports unsupported types before this is reached

template <class T, class Jni>
struct ConvertNumber {
    static T fromJava(JNIEnv*, Jni value) { return static_cast<T>(value); }
    static Jni toJava(JNIEnv*, T value) { return static_cast<Jni>(value); }
};
template <> struct Convert<int8_t> : ConvertNumber<int8_t, jbyte> {};
template <> struct Convert<int16_t> : ConvertNumber<int16_t, jshort> {};
template <> struct Convert<char16_t> : ConvertNumber<char16_t, jchar> {};
template <> struct Convert<int32_t> : ConvertNumber<int32_t, jint> {};
template <> struct Convert<int64_t> : ConvertNumber<int64_t, jlong> {};
template <> struct Convert<float> : ConvertNumber<float, jfloat> {};
template <> struct Convert<double> : ConvertNumber<double, jdouble> {};
template <>
struct Convert<bool> {
    static bool fromJava(JNIEnv*, jboolean value) { return value != JNI_FALSE; }
    static jboolean toJava(JNIEnv*, bool value) { return value ? JNI_TRUE : JNI_FALSE; }
};

template <std::derived_from<JavaObject> T>
struct Convert<T> {
    static T fromJava(JNIEnv*, jobject value) { return T(borrow, value); }
    static jobject toJava(JNIEnv*, T value) { return value.releaseHandle(); }
};

/// std::string cannot be null. Functions that accept null take a JavaString.
template <>
struct Convert<std::string> {
    static std::string fromJava(JNIEnv* e, jobject value) {
        if (!value) throw NullObjectError("null passed for a std::string parameter; use JavaString to accept null");
        return detail::toStdString(e, static_cast<jstring>(value));
    }
    static jobject toJava(JNIEnv*, std::string_view value) { return JavaString(value).releaseHandle(); }
};
template <>
struct Convert<std::string_view> : Convert<std::string> {};

template <class T>
struct Convert<std::vector<T>> {
    static constexpr bool isPrimitive = std::is_arithmetic_v<T> || std::is_same_v<T, char16_t>;

    static std::vector<T> fromJava(JNIEnv* e, jobject value) {
        if (!value) throw NullObjectError("null passed for a std::vector parameter; use JavaArray to accept null");
        const jsize size = e->GetArrayLength(static_cast<jarray>(value));
        std::vector<T> out;
        if constexpr (std::is_same_v<T, bool>) { // std::vector<bool> has no data()
            out.reserve(static_cast<std::size_t>(size));
            for (const bool element : JavaArray<bool>(borrow, value)) out.push_back(element);
        } else if constexpr (isPrimitive) {
            out.resize(static_cast<std::size_t>(size));
            JavaArray<T>(borrow, value).copyTo(out);
        } else {
            out.reserve(static_cast<std::size_t>(size));
            for (jsize i = 0; i < size; ++i) {
                jobject element = e->GetObjectArrayElement(static_cast<jobjectArray>(value), i);
                checkException(e);
                if constexpr (std::derived_from<T, JavaObject>) {
                    out.push_back(T(adopt, element));
                } else {
                    const detail::LocalRef owner(element);
                    out.push_back(Convert<T>::fromJava(e, element));
                }
            }
        }
        return out;
    }

    static jobject toJava(JNIEnv* e, const std::vector<T>& value) {
        const auto size = static_cast<int32_t>(value.size());
        using Array = decltype(arrayType());
        Array array = Array::create(size);
        if constexpr (isPrimitive && !std::is_same_v<T, bool>) {
            if (size) detail::ArrayTraits<T>::write(e, static_cast<jarray>(array.jniHandle()), 0, size, value.data());
            checkException(e);
        } else if constexpr (isPrimitive) {
            for (int32_t i = 0; i < size; ++i) array.set(i, value[static_cast<std::size_t>(i)]);
        } else {
            using Element = typename Array::value_type;
            for (int32_t i = 0; i < size; ++i)
                array.set(i, Element(adopt, Convert<T>::toJava(e, value[static_cast<std::size_t>(i)])));
        }
        return array.releaseHandle();
    }

    /// Never called: only names the matching JavaArray.
    static auto arrayType() {
        if constexpr (isPrimitive || std::derived_from<T, JavaObject>) return JavaArray<T>();
        else if constexpr (std::is_same_v<T, std::string>) return JavaArray<JavaString>();
        else return JavaArray<decltype(Convert<T>::arrayType())>();
    }
};

template <class T>
decltype(auto) fromJava(JNIEnv* e, auto value) {
    return Convert<T>::fromJava(e, value);
}
/// Jni is the JNI type of the result: JNI has one C++ type per kind of array.
template <class T, class Jni>
Jni toJava(JNIEnv* e, auto&& value) {
    return static_cast<Jni>(Convert<T>::toJava(e, std::forward<decltype(value)>(value)));
}

// C++ objects that belong to a Java object. Java keeps the address and clears it in close().

template <class T>
jlong create(T* object) noexcept {
    return static_cast<jlong>(reinterpret_cast<std::intptr_t>(object));
}
template <class T>
void destroy(jlong handle) {
    delete reinterpret_cast<T*>(static_cast<std::intptr_t>(handle));
}
/// The C++ object behind a Java object of a generated class.
template <class T>
T& peer(JNIEnv* e, jobject object, const char* javaClass) {
    if (!object) throw NullObjectError("null passed for a " + std::string(javaClass));
    static const jfieldID field = [&] {
        const detail::LocalRef type(e->GetObjectClass(object)); // generated classes are final
        const jfieldID id = e->GetFieldID(type.template getAs<jclass>(), "nativeHandle", "J");
        checkException(e);
        return id;
    }();
    const jlong handle = e->GetLongField(object, field);
    if (!handle) throw ClosedError(std::string(javaClass) + " is closed");
    return *reinterpret_cast<T*>(static_cast<std::intptr_t>(handle));
}

} // namespace native
} // namespace nativebridge
