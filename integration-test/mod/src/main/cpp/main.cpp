#include <nativebridge/external/com/example/library/Box.hpp>
#include <nativebridge/external/mapped/Named.hpp>
#include <nativebridge/external/optional/Extra.hpp>
#include <nativebridge/java/lang/Integer.hpp>
#include <nativebridge/minecraft/network/chat/Component.hpp>
#include <nativebridge/minecraft/server/MinecraftServer.hpp>

#include <cmath>
#include <iostream>
#include <thread>

using namespace nativebridge;
using minecraft::core::BlockPos;
using minecraft::network::chat::Component;
using minecraft::server::MinecraftServer;
using minecraft::server::level::GameType;
using minecraft::server::level::ServerPlayer;
using external::com::example::library::Box;

int jennyPlayerCount(JNIEnv* e);

namespace {

int failures = 0;

#define CHECK(...) check(static_cast<bool>(__VA_ARGS__), #__VA_ARGS__, __LINE__)
void check(bool ok, const char* what, int line) {
    if (ok) return;
    ++failures;
    std::cerr << "FAILED line " << line << ": " << what << std::endl;
}

template <class E, class F>
std::string messageOf(F&& f) {
    try {
        f();
    } catch (const E& e) {
        return e.what();
    }
    return "(nothing thrown)";
}

bool contains(const std::string& text, std::string_view part) { return text.find(part) != std::string::npos; }

void chainAndIteration(const MinecraftServer& server) {
    for (const ServerPlayer& player : server.getPlayerList().getPlayers()) {
        player.sendSystemMessage(Component::literal("Hello from C++ ").append("東😀").append(Component::literal("!")));
    }
    CHECK(server.getPlayerList().getPlayers().size() == 3);
    CHECK(server.getPlayerList().getMaxPlayers() == 20);
    CHECK(server.getPlayerList().getPlayers().get(2).getUUID().toString() == "00000000-0000-0000-0000-000000000002");
    CHECK(Component::EMPTY().getString() == "");
    CHECK(Component::literal("x").copy().getString() == "x");
}

void membersAndFields(const ServerPlayer& player) {
    player.setHealth(player.getHealth() / 2);
    CHECK(player.getHealth() == 10.0f);
    CHECK(ServerPlayer::get_count() == 3);
    ServerPlayer::set_count(7);
    CHECK(ServerPlayer::get_count() == 7);

    const BlockPos pos = BlockPos::new_(1, 2, 3).offset(1, 1, 1).offset(BlockPos::ZERO());
    pos.set_y(64);
    CHECK(pos.get_x() == 2 && pos.get_y() == 64 && pos.get_z() == 4);
    player.teleportTo(pos);
    CHECK(player.blockPosition() == pos);
    CHECK(player.blockPosition().equals(BlockPos::new_(2, 64, 4)));

    static_assert(BlockPos::PACKED_X_LENGTH == 26);
    static_assert(BlockPos::MIN == INT64_MIN);
    static_assert(BlockPos::HALF == 0.5);
    static_assert(BlockPos::NAME == "pos \"?\?/\" ä東");

    CHECK(player.gameMode() == GameType::CREATIVE());
    CHECK(player.gameMode().name() == "CREATIVE");
    CHECK(player.gameMode().ordinal() == 1);
    CHECK(GameType::values().size() == 2);
    CHECK(GameType::valueOf("SURVIVAL") == GameType::SURVIVAL());

    // Not generated because it is protected, still reachable by name.
    CHECK(player.getField<int32_t>("secret", "I") == 42);
    CHECK(player.call<float>("getHealth", "()F") == 10.0f);
    CHECK(player.getClass().getName() == "net.minecraft.server.level.ServerPlayer");
    CHECK(player.instanceOf<ServerPlayer>() && !player.instanceOf<Component>());
}

void library() {
    const Box<JavaString> box = Box<JavaString>::new_("東");
    CHECK(box.get().str() == "東");
    CHECK(box.get_value().length() == 1);
    CHECK(box.describe(true) == "boolean true");
    CHECK(box.describe("text") == "String text");
    CHECK(box.describe(int64_t{5}) == "long 5");
    CHECK(box.describe(JavaArray<JavaObject>::of({JavaString("a"), JavaObject(nullptr)})) == "varargs 2");
    CHECK(!box.delete_("other"));
    CHECK(box.delete_("東"));
    CHECK(box.get().isNull());

    static_assert(Box<>::Entry<>::LETTER == u'x');
    CHECK(std::isnan(Box<>::Entry<>::NOT_A_NUMBER));
    using Bits = Box<>::Bits;
    const auto reversed = Bits::reverse(JavaArray<int32_t>::of({1, 2, 3}));
    std::vector<int32_t> copy(3);
    reversed.copyTo(copy);
    CHECK(copy == std::vector<int32_t>{3, 2, 1});
    CHECK(Bits::asByte(-128) == -128 && Bits::asShort(-32768) == -32768 && Bits::asChar(u'\uFFFF') == u'\uFFFF');
    CHECK(Bits::sum(0.5f, 0.25, int64_t{1} << 40) == 1099511627776.75);
    CHECK(Bits::table()[0][1] == "b" && Bits::table()[1].size() == 1);
    CHECK(java::lang::Integer::valueOf(5).intValue() == 5);

    // An excluded class is still usable as an opaque object.
    const JavaObject hidden = Box<>::hidden();
    CHECK(hidden.getClass().getName() == "com.example.library.Box$Hidden");
}

void mappings() {
    using external::mapped::Named;
    CHECK(Named::greeting() == "obfuscated");
    const Named named = Named::new_();
    named.set_counter(9);
    CHECK(named.self(named).get_counter() == 9);
    CHECK(named.getClass().getName() == "obf.a");
}

void errors(const ServerPlayer& player) {
    const std::string thrown = messageOf<JavaException>([&] { player.teleportTo(nullptr); });
    CHECK(contains(thrown, "java.lang.IllegalArgumentException") && contains(thrown, "no position 東"));
    CHECK(messageOf<NullObjectError>([] { ServerPlayer().getHealth(); }) != "(nothing thrown)");
    CHECK(contains(messageOf<LinkError>([&] { player.call<void>("missing", "()V"); }), "missing"));
    CHECK(contains(messageOf<NativeBridgeError>([&] { player.as<BlockPos>(); }), "ClassCastException"));
    CHECK(!env()->ExceptionCheck());
    CHECK(JavaString("a") == std::string("a") && JavaString("a") == JavaString("a") && JavaString() == nullptr);
}

void threads(const ServerPlayer& player) {
    const Global<ServerPlayer> global = player;
    const Weak<ServerPlayer> weak(player);
    std::string name;
    std::thread([&] {
        // A thread Java knows nothing about: attached on demand, classes found through the mod's loader.
        name = global->gameMode().name();
        // First use of this class, so it is not in any cache yet.
        name += external::com::example::library::Box_Entry<>::new_().getClass().getName().str();
        CHECK(weak.lock() == global.get());
    }).join();
    CHECK(name == "CREATIVEcom.example.library.Box$Entry");
}

void compileOnly() {
    using external::optional::Extra;
    CHECK(isAvailable<ServerPlayer>());
    CHECK(!isAvailable<Extra>());
    CHECK(contains(messageOf<LinkError>([] { Extra::value(); }), "optional/Extra"));
}

/// More objects than the JVM allows as local references at once.
void manyObjects() {
    int64_t sum = 0;
    for (int i = 0; i < 200000; ++i) sum += BlockPos::new_(i, 0, 0).get_x();
    CHECK(sum == 19999900000);
}

jint JNICALL runTests(JNIEnv* e, jclass, jobject rawServer) {
    return nativeBoundary(e, [&]() -> jint {
        const MinecraftServer server(borrow, rawServer);
        chainAndIteration(server);
        const ServerPlayer player = server.getPlayerList().getPlayers().get(0);
        membersAndFields(player);
        library();
        mappings();
        errors(player);
        threads(player);
        compileOnly();
        manyObjects();
#ifdef WITH_JENNY
        CHECK(jennyPlayerCount(e) == ServerPlayer::get_count());
#endif
        return failures;
    });
}

jstring JNICALL fail(JNIEnv* e, jclass, jstring rawMessage) {
    return nativeBoundary(e, [&]() -> jstring {
        const JavaString message(borrow, rawMessage);
        if (message == "c++") throw std::runtime_error("東😀");
        e->ThrowNew(e->FindClass("java/lang/IllegalStateException"), message.str().c_str());
        checkException(e); // now a C++ exception, and back to the same Java one at the boundary
        return nullptr;
    });
}

NATIVEBRIDGE_ON_LOAD() {
    registerNatives(JavaClass::forName("example.ExampleMod"),
                    {{"runTests", "(Lnet/minecraft/server/MinecraftServer;)I", reinterpret_cast<void*>(&runTests)},
                     {"fail", "(Ljava/lang/String;)Ljava/lang/String;", reinterpret_cast<void*>(&fail)}});
}

} // namespace
