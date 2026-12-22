// NativeBridge runtime: connection to dev.nativebridge.NativeBridge on the Java side.
#pragma once

#include <nativebridge/runtime/JavaArray.hpp>
#include <nativebridge/runtime/JavaObject.hpp>

#include <initializer_list>
#include <vector>

namespace nativebridge {

/// One entry for registerNatives.
struct NativeMethod {
    const char* name;
    const char* descriptor;
    void* function;
};

/// Binds C++ functions to `native` methods of a Java class. Names and descriptors use the
/// compile-time namespace. Preferred over exported Java_* symbols, because it also works when
/// the class lives in a different ClassLoader than the library.
inline void registerNatives(const JavaClass& target, std::initializer_list<NativeMethod> methods) {
    const Registry& registry = Registry::instance();
    std::vector<std::string> descriptors;
    std::vector<JNINativeMethod> table;
    descriptors.reserve(methods.size());
    for (const NativeMethod& m : methods) {
        descriptors.push_back(registry.runtimeDescriptor(m.descriptor));
        table.push_back({const_cast<char*>(m.name), const_cast<char*>(descriptors.back().c_str()), m.function});
    }
    JNIEnv* e = env();
    if (e->RegisterNatives(static_cast<jclass>(target.jniHandle()), table.data(), static_cast<jint>(table.size())) != JNI_OK) {
        checkException(e);
        throw LinkError("RegisterNatives failed for " + target.getName().str());
    }
}

namespace detail {

inline std::vector<void (*)()>& loadHooks() {
    static std::vector<void (*)()> hooks;
    return hooks;
}

struct LoadHook {
    explicit LoadHook(void (*hook)()) { loadHooks().push_back(hook); }
};

/// Body of the generated JNI_OnLoad.
///
/// The Java side parks its context (ClassLoaders, mapping table, fingerprint) before calling
/// System.load, and the library collects it here. No native method on the shared bootstrap
/// class is needed, so several NativeBridge libraries can coexist in one game.
inline jint onLoad(JavaVM* vm, const char* fingerprint) noexcept {
    setJavaVM(vm);
    JNIEnv* e = envIfAttached();
    if (!e) return JNI_ERR;
    try {
        LocalRef bootstrap(e->FindClass("dev/nativebridge/NativeBridge"));
        checkException(e);
        jclass cls = bootstrap.getAs<jclass>();
        const jmethodID handshake = e->GetStaticMethodID(cls, "handshake", "(Ljava/lang/String;)[Ljava/lang/Object;");
        checkException(e);
        LocalRef expected(e->NewStringUTF(fingerprint));
        LocalRef context(e->CallStaticObjectMethod(cls, handshake, expected.get()));
        checkException(e);

        auto array = context.getAs<jobjectArray>();
        LocalRef loaders(e->GetObjectArrayElement(array, 0));
        LocalRef mappings(e->GetObjectArrayElement(array, 1));
        Registry& registry = Registry::instance();
        for (jsize i = 0, n = e->GetArrayLength(loaders.getAs<jarray>()); i < n; ++i) {
            LocalRef loader(e->GetObjectArrayElement(loaders.getAs<jobjectArray>(), i));
            registry.addClassLoader(loader.get());
        }
        for (jsize i = 0, n = e->GetArrayLength(mappings.getAs<jarray>()); i < n; ++i) {
            LocalRef line(e->GetObjectArrayElement(mappings.getAs<jobjectArray>(), i));
            registry.addMapping(toStdString(e, line.getAs<jstring>()));
        }
        for (void (*hook)() : loadHooks()) hook();
        return JNI_VERSION_1_8;
    } catch (...) {
        translateCurrentException(e);
        return JNI_ERR;
    }
}

} // namespace detail
} // namespace nativebridge

#define NATIVEBRIDGE_CONCAT_(a, b) a##b
#define NATIVEBRIDGE_CONCAT(a, b) NATIVEBRIDGE_CONCAT_(a, b)

/// Runs once while the library is being loaded, after ClassLoaders and mappings are in place:
///   NATIVEBRIDGE_ON_LOAD() { nativebridge::registerNatives(...); }
#define NATIVEBRIDGE_ON_LOAD() NATIVEBRIDGE_ON_LOAD_(NATIVEBRIDGE_CONCAT(nativebridgeOnLoad, __LINE__))
#define NATIVEBRIDGE_ON_LOAD_(fn)                                                  \
    static void fn();                                                              \
    static const ::nativebridge::detail::LoadHook NATIVEBRIDGE_CONCAT(fn, Hook){&fn}; \
    static void fn()
