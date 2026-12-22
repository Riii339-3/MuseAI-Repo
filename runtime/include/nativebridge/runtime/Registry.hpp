// NativeBridge runtime: ClassLoader handling, compile -> runtime name mapping, class cache.
#pragma once

#include <nativebridge/runtime/Jni.hpp>

#include <mutex>
#include <shared_mutex>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace nativebridge {

/// Process wide state of one native library.
///
/// FindClass alone is not enough in a modded environment: on native threads it only sees the
/// system class loader, while Minecraft and mods live in NeoForge's transforming class loader.
/// Classes are therefore looked up through the loaders handed over by the Java bootstrap.
class Registry {
public:
    static Registry& instance() {
        static Registry* registry = new Registry(); // leaked on purpose: usable during JVM shutdown
        return *registry;
    }

    /// Adds a ClassLoader to the search order.
    void addClassLoader(jobject loader) {
        if (!loader) return;
        JNIEnv* e = env();
        std::unique_lock lock(mutex_);
        for (jobject known : loaders_)
            if (e->IsSameObject(known, loader)) return;
        loaders_.push_back(e->NewGlobalRef(loader));
    }

    /// Accepts one line of the generated mapping table:
    ///   C \t compile class \t runtime class
    ///   M \t compile owner \t name \t descriptor \t runtime name
    ///   F \t compile owner \t name \t descriptor \t runtime name
    void addMapping(std::string_view line) {
        std::vector<std::string_view> f;
        for (std::size_t start = 0;;) {
            const std::size_t tab = line.find('\t', start);
            f.push_back(line.substr(start, tab == std::string_view::npos ? tab : tab - start));
            if (tab == std::string_view::npos) break;
            start = tab + 1;
        }
        std::unique_lock lock(mutex_);
        if (f.size() == 3 && f[0] == "C") {
            classNames_.insert_or_assign(std::string(f[1]), std::string(f[2]));
        } else if (f.size() == 5 && (f[0] == "M" || f[0] == "F")) {
            memberNames_.insert_or_assign(memberKey(f[1], f[2], f[3]), std::string(f[4]));
        } else if (!line.empty()) {
            throw NativeBridgeError("malformed mapping line: " + std::string(line));
        }
    }

    std::string runtimeClassName(std::string_view compileName) const {
        std::shared_lock lock(mutex_);
        return mapClass(compileName);
    }

    std::string runtimeMemberName(std::string_view owner, std::string_view name, std::string_view descriptor) const {
        std::shared_lock lock(mutex_);
        if (memberNames_.empty()) return std::string(name);
        const auto it = memberNames_.find(memberKey(owner, name, descriptor));
        return it == memberNames_.end() ? std::string(name) : it->second;
    }

    /// Rewrites every class name inside a field or method descriptor.
    std::string runtimeDescriptor(std::string_view descriptor) const {
        std::shared_lock lock(mutex_);
        if (classNames_.empty()) return std::string(descriptor);
        std::string out;
        out.reserve(descriptor.size());
        for (std::size_t i = 0; i < descriptor.size(); ++i) {
            out.push_back(descriptor[i]);
            if (descriptor[i] != 'L') continue;
            const std::size_t end = descriptor.find(';', i);
            out += mapClass(descriptor.substr(i + 1, end - i - 1));
            out.push_back(';');
            i = end;
        }
        return out;
    }

    /// Global reference to a class given by compile-time internal name ("java/util/List").
    /// The reference is owned by the registry and stays valid.
    jclass findClass(std::string_view compileName) {
        const std::string runtimeName = runtimeClassName(compileName);
        std::vector<jobject> loaders;
        {
            std::shared_lock lock(mutex_);
            const auto it = classes_.find(runtimeName);
            if (it != classes_.end()) return it->second;
            loaders = loaders_;
        }
        // Not holding the lock: class loading runs arbitrary Java code that may call back into us.
        JNIEnv* e = env();
        detail::LocalRef found = load(e, runtimeName, loaders);
        if (!found.get()) {
            std::string message = "class not found: " + std::string(compileName);
            if (runtimeName != compileName) message += " (runtime name " + runtimeName + ")";
            message += loaders.empty() ? "; no ClassLoader registered" : "; searched " + std::to_string(loaders.size()) + " ClassLoader(s)";
            throw LinkError(message);
        }
        std::unique_lock lock(mutex_);
        const auto [it, inserted] = classes_.try_emplace(runtimeName, nullptr);
        if (inserted) it->second = static_cast<jclass>(e->NewGlobalRef(found.get()));
        return it->second;
    }

private:
    Registry() = default;

    static std::string memberKey(std::string_view owner, std::string_view name, std::string_view descriptor) {
        std::string key;
        key.reserve(owner.size() + name.size() + descriptor.size() + 2);
        key.append(owner).append(1, '\t').append(name).append(1, '\t').append(descriptor);
        return key;
    }

    std::string mapClass(std::string_view name) const {
        if (classNames_.empty()) return std::string(name);
        const auto it = classNames_.find(std::string(name));
        return it == classNames_.end() ? std::string(name) : it->second;
    }

    static detail::LocalRef load(JNIEnv* e, const std::string& name, const std::vector<jobject>& loaders) {
        if (!loaders.empty()) {
            std::string dotted = name;
            for (char& c : dotted)
                if (c == '/') c = '.';
            const std::u16string wide = detail::utf8ToUtf16(dotted.data(), dotted.size());
            detail::LocalRef jname(e->NewString(reinterpret_cast<const jchar*>(wide.data()), static_cast<jsize>(wide.size())));
            detail::LocalRef classClass(e->FindClass("java/lang/Class"));
            const jmethodID forName = e->GetStaticMethodID(classClass.getAs<jclass>(), "forName",
                                                           "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;");
            checkException(e);
            for (jobject loader : loaders) {
                detail::LocalRef cls(e->CallStaticObjectMethod(classClass.getAs<jclass>(), forName, jname.get(), JNI_FALSE, loader));
                if (!e->ExceptionCheck() && cls.get()) return cls;
                discardClassNotFound(e);
            }
        }
        detail::LocalRef cls(e->FindClass(name.c_str()));
        if (e->ExceptionCheck()) discardClassNotFound(e);
        return cls;
    }

    /// "Not here" means try the next loader. Anything else (a class that exists but fails to
    /// link, for instance because of a broken Mixin) must be reported, not hidden.
    static void discardClassNotFound(JNIEnv* e) {
        detail::LocalRef error(e->ExceptionOccurred());
        e->ExceptionClear();
        if (!error.get()) return;
        for (const char* type : {"java/lang/ClassNotFoundException", "java/lang/NoClassDefFoundError"}) {
            detail::LocalRef cls(e->FindClass(type));
            if (cls.get() && e->IsInstanceOf(error.get(), cls.getAs<jclass>())) return;
        }
        throw JavaException(e, error.getAs<jthrowable>());
    }

    mutable std::shared_mutex mutex_;
    std::vector<jobject> loaders_;
    std::unordered_map<std::string, std::string> classNames_;
    std::unordered_map<std::string, std::string> memberNames_;
    std::unordered_map<std::string, jclass> classes_;
};

} // namespace nativebridge
