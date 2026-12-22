// NativeBridge runtime: Java arrays.
#pragma once

#include <nativebridge/runtime/JavaObject.hpp>

#include <iterator>
#include <span>

namespace nativebridge {

namespace detail {

template <class T>
struct ArrayTraits; // primitives only

#define NATIVEBRIDGE_ARRAY(Type, JType, JArray, Name, Desc)                                                          \
    template <>                                                                                                     \
    struct ArrayTraits<Type> {                                                                                      \
        static constexpr const char* className = "[" Desc;                                                          \
        static jarray create(JNIEnv* e, jsize n) { return e->New##Name##Array(n); }                                 \
        static void read(JNIEnv* e, jarray a, jsize at, jsize n, Type* out) {                                       \
            e->Get##Name##ArrayRegion(static_cast<JArray>(a), at, n, reinterpret_cast<JType*>(out));                \
        }                                                                                                           \
        static void write(JNIEnv* e, jarray a, jsize at, jsize n, const Type* in) {                                 \
            e->Set##Name##ArrayRegion(static_cast<JArray>(a), at, n, reinterpret_cast<const JType*>(in));           \
        }                                                                                                           \
    };
NATIVEBRIDGE_ARRAY(bool, jboolean, jbooleanArray, Boolean, "Z")
NATIVEBRIDGE_ARRAY(int8_t, jbyte, jbyteArray, Byte, "B")
NATIVEBRIDGE_ARRAY(char16_t, jchar, jcharArray, Char, "C")
NATIVEBRIDGE_ARRAY(int16_t, jshort, jshortArray, Short, "S")
NATIVEBRIDGE_ARRAY(int32_t, jint, jintArray, Int, "I")
NATIVEBRIDGE_ARRAY(int64_t, jlong, jlongArray, Long, "J")
NATIVEBRIDGE_ARRAY(float, jfloat, jfloatArray, Float, "F")
NATIVEBRIDGE_ARRAY(double, jdouble, jdoubleArray, Double, "D")
#undef NATIVEBRIDGE_ARRAY
static_assert(sizeof(bool) == sizeof(jboolean));

template <class T>
inline constexpr bool isJavaArray = false;
template <class T>
inline constexpr bool isJavaArray<JavaArray<T>> = true;

} // namespace detail

/// A Java array. T is a primitive C++ type or a JavaObject type.
template <class T>
class JavaArray : public JavaObject {
    static constexpr bool isObject = !std::is_arithmetic_v<T> && !std::is_same_v<T, char16_t>;

public:
    // Deliberately no descriptor-based name for object arrays: the element class may be remapped.
    static constexpr std::string_view nb_java_name = "[]";
    using nb_super_ = JavaObject;
    using value_type = T;

    static ClassRef& nb_class() {
        static const std::string name = className();
        static ClassRef ref{name.c_str()};
        return ref;
    }

    using JavaObject::JavaObject;
    JavaArray() noexcept = default;
    /// Java arrays are covariant: ServerPlayer[] is a Player[].
    template <std::derived_from<T> U>
        requires(isObject && !std::is_same_v<U, T>)
    JavaArray(const JavaArray<U>& other)
        : JavaObject(adopt, other.jniHandle() ? env()->NewLocalRef(other.jniHandle()) : nullptr) {}

    /// `new T[size]`
    static JavaArray create(int32_t size) {
        JNIEnv* e = env();
        jarray array;
        if constexpr (isObject) array = e->NewObjectArray(size, T::nb_class().get(), nullptr);
        else array = detail::ArrayTraits<T>::create(e, size);
        checkException(e);
        return JavaArray(adopt, array);
    }

    /// Copies C++ values into a new Java array.
    static JavaArray of(std::span<const T> values) {
        JavaArray array = create(static_cast<int32_t>(values.size()));
        if constexpr (isObject) {
            for (std::size_t i = 0; i < values.size(); ++i) array.set(static_cast<int32_t>(i), values[i]);
        } else if (!values.empty()) {
            JNIEnv* e = env();
            detail::ArrayTraits<T>::write(e, array.handle(), 0, static_cast<jsize>(values.size()), values.data());
            checkException(e);
        }
        return array;
    }
    static JavaArray of(std::initializer_list<T> values) { return of(std::span<const T>(values.begin(), values.size())); }

    int32_t size() const {
        if (JavaObject::isNull()) throw NullObjectError("array length read on null");
        return env()->GetArrayLength(handle());
    }

    T get(int32_t index) const {
        size(); // null check
        JNIEnv* e = env();
        if constexpr (isObject) {
            jobject element = e->GetObjectArrayElement(static_cast<jobjectArray>(jniHandle()), index);
            checkException(e);
            return T(adopt, element);
        } else {
            T value{};
            detail::ArrayTraits<T>::read(e, handle(), index, 1, &value);
            checkException(e);
            return value;
        }
    }
    T operator[](int32_t index) const { return get(index); }

    void set(int32_t index, const T& value) const {
        size(); // null check
        JNIEnv* e = env();
        if constexpr (isObject) e->SetObjectArrayElement(static_cast<jobjectArray>(jniHandle()), index, value.jniHandle());
        else detail::ArrayTraits<T>::write(e, handle(), index, 1, &value);
        checkException(e);
    }

    /// Bulk copy for primitive arrays.
    void copyTo(std::span<T> out, int32_t offset = 0) const
        requires(!isObject)
    {
        size();
        JNIEnv* e = env();
        detail::ArrayTraits<T>::read(e, handle(), offset, static_cast<jsize>(out.size()), out.data());
        checkException(e);
    }

    class Iterator {
    public:
        using value_type = T;
        using difference_type = std::ptrdiff_t;
        Iterator() = default;
        Iterator(const JavaArray* array, int32_t index) : array_(array), index_(index) {}
        T operator*() const { return array_->get(index_); }
        Iterator& operator++() { ++index_; return *this; }
        void operator++(int) { ++index_; }
        bool operator==(const Iterator& other) const { return index_ == other.index_; }

    private:
        const JavaArray* array_ = nullptr;
        int32_t index_ = 0;
    };
    Iterator begin() const { return {this, 0}; }
    Iterator end() const { return {this, size()}; }

private:
    jarray handle() const { return static_cast<jarray>(jniHandle()); }

    static std::string className() {
        if constexpr (!isObject) return detail::ArrayTraits<T>::className;
        else if constexpr (detail::isJavaArray<T>) return "[" + std::string(T::nb_class().name());
        else return "[L" + Registry::instance().runtimeClassName(T::nb_class().name()) + ";";
    }
};

} // namespace nativebridge
