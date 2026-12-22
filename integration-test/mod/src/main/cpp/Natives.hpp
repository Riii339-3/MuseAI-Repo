// What Java can call. The build generates example.natives.* from this file.
#pragma once

#include <nativebridge/minecraft/server/MinecraftServer.hpp>
#include <nativebridge/minecraft/server/level/ServerPlayer.hpp>
#include <nativebridge/runtime/Native.hpp>

#include <cstdint>
#include <string>
#include <vector>

namespace example {

namespace nb = nativebridge;
using nb::minecraft::server::level::ServerPlayer;

/// Calculates, and passes every supported type through C++.
NB_NATIVE_CLASS("example.natives.NativeMath")
class NativeMath {
public:
    /// Adds two numbers.
    /// @param a the first
    /// @param b the second
    /// @return the sum
    NB_NATIVE_STATIC static int add(int a, int b);

    NB_NATIVE_STATIC static bool flip(bool value) { return !value; }
    NB_NATIVE_STATIC static std::int8_t echo(std::int8_t value) { return value; }
    NB_NATIVE_STATIC static std::int16_t echo(std::int16_t value) { return value; }
    NB_NATIVE_STATIC static char16_t echo(char16_t value) { return value; }
    NB_NATIVE_STATIC static std::int64_t echo(std::int64_t value) { return value; }
    NB_NATIVE_STATIC static float echo(float value) { return value; }
    NB_NATIVE_STATIC static double echo(double value) { return value; }

    NB_NATIVE_STATIC static std::string greet(const std::string& name) { return "Hello " + name; }
    NB_NATIVE_STATIC static std::string_view view(std::string_view name) { return name == "yes" ? "found" : "missing"; }
    NB_NATIVE_STATIC static nb::JavaString nullable(const nb::JavaString& text) { return text; }

    NB_NATIVE_STATIC static std::vector<std::int64_t> squares(const std::vector<std::int32_t>& values);
    NB_NATIVE_STATIC static std::vector<bool> invert(std::vector<bool> values);
    NB_NATIVE_STATIC static std::vector<std::vector<std::string>> transpose(const std::vector<std::vector<std::string>>& table);
    NB_NATIVE_STATIC static nb::JavaArray<double> same(const nb::JavaArray<double>& values) { return values; }

    NB_NATIVE_STATIC static nb::java::util::List<ServerPlayer> players(const nb::minecraft::server::MinecraftServer& server);
    NB_NATIVE_STATIC static std::vector<ServerPlayer> reversed(std::vector<ServerPlayer> players);
    NB_NATIVE_STATIC static nb::JavaClass typeOf(const nb::JavaObject& object) { return object.getClass(); }

    NB_JAVA_NAME("throwing") NB_JAVA_ACCESS("package") NB_NATIVE_STATIC static void throwFromCpp(const std::string& what);

    static int invisible();
};

/// Lives in C++, is owned by Java.
NB_NATIVE_CLASS("example.natives.Counter")
class Counter {
public:
    NB_NATIVE_CONSTRUCTOR explicit Counter(int start);
    /// Starts with the sum of two others.
    NB_NATIVE_CONSTRUCTOR Counter(const Counter& a, const Counter& b);
    ~Counter();
    Counter(const Counter&) = delete;
    Counter& operator=(const Counter&) = delete;

    NB_NATIVE_METHOD int next();
    NB_NATIVE_METHOD int get() const { return value_; }
    NB_NATIVE_METHOD void addTo(Counter& other) const { other.value_ += value_; }

    /// How many exist at the moment.
    NB_NATIVE_STATIC static int alive();

private:
    int value_;
};

} // namespace example
