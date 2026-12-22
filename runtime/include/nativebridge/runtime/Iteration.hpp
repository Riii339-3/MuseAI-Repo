// NativeBridge runtime: range-based for over java.lang.Iterable.
#pragma once

#include <nativebridge/runtime/JavaObject.hpp>

namespace nativebridge {
namespace detail {

template <class T>
struct TypeTag {
    using type = T;
};

template <class First, class... Rest>
constexpr TypeTag<First> firstOf(TypeList<First, Rest...>) { return {}; }
constexpr TypeTag<JavaObject> firstOf(TypeList<>) { return {}; }

template <class T>
constexpr auto iterableElement();

constexpr TypeTag<void> elementOfAny(TypeList<>) { return {}; }
template <class First, class... Rest>
constexpr auto elementOfAny(TypeList<First, Rest...>) {
    if constexpr (isSubtypeOf<First>("java/lang/Iterable")) return iterableElement<First>();
    else return elementOfAny(TypeList<Rest...>{});
}

/// Finds E of the Iterable<E> that T implements.
template <class T>
constexpr auto iterableElement() {
    if constexpr (T::nb_java_name == "java/lang/Iterable") return firstOf(typename T::nb_type_args{});
    else if constexpr (!std::is_void_v<typename decltype(elementOfAny(typename T::nb_interfaces{}))::type>)
        return elementOfAny(typename T::nb_interfaces{});
    else return iterableElement<typename T::nb_super_>();
}

inline ClassRef& iterableClass() {
    static constinit ClassRef ref{"java/lang/Iterable"};
    return ref;
}
inline ClassRef& iteratorClass() {
    static constinit ClassRef ref{"java/util/Iterator"};
    return ref;
}

} // namespace detail

/// Input iterator over a java.util.Iterator.
template <class E>
class JavaIterator {
public:
    using value_type = E;
    using difference_type = std::ptrdiff_t;

    JavaIterator() = default;
    explicit JavaIterator(JavaObject iterator) : iterator_(std::move(iterator)) { advance(); }

    const E& operator*() const noexcept { return current_; }
    const E* operator->() const noexcept { return &current_; }
    JavaIterator& operator++() {
        advance();
        return *this;
    }
    void operator++(int) { advance(); }
    friend bool operator==(const JavaIterator& it, std::default_sentinel_t) noexcept { return it.done_; }

private:
    void advance() {
        static constinit MethodRef hasNext{&detail::iteratorClass, "hasNext", "()Z"};
        static constinit MethodRef next{&detail::iteratorClass, "next", "()Ljava/lang/Object;"};
        done_ = !hasNext.call<bool>(iterator_);
        current_ = done_ ? E() : next.call<E>(iterator_);
    }

    JavaObject iterator_;
    E current_;
    bool done_ = true;
};

/// Found by argument dependent lookup: `for (auto player : list)`.
template <detail::JavaRef T>
    requires(detail::isSubtypeOf<T>("java/lang/Iterable"))
auto begin(const T& iterable) {
    using E = typename decltype(detail::iterableElement<T>())::type;
    static constinit MethodRef iterator{&detail::iterableClass, "iterator", "()Ljava/util/Iterator;"};
    return JavaIterator<E>(iterator.template call<JavaObject>(iterable));
}
template <detail::JavaRef T>
    requires(detail::isSubtypeOf<T>("java/lang/Iterable"))
std::default_sentinel_t end(const T&) noexcept {
    return {};
}

} // namespace nativebridge
