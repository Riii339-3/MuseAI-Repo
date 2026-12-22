#include <nativebridge/minecraft/network/chat/Component.hpp>
#include <nativebridge/minecraft/server/MinecraftServer.hpp>
#include <nativebridge/minecraft/server/level/ServerPlayer.hpp>

#include <string>

using namespace nativebridge;
using minecraft::network::chat::Component;
using minecraft::server::MinecraftServer;
using minecraft::server::level::ServerPlayer;

namespace {

void JNICALL onPlayerJoined(JNIEnv* e, jclass, jobject rawServer, jobject rawPlayer) {
    nativeBoundary(e, [&] {
        const MinecraftServer server(borrow, rawServer);
        const ServerPlayer joined(borrow, rawPlayer);

        const std::string name = joined.getName().getString();
        for (const ServerPlayer& player : server.getPlayerList().getPlayers()) {
            player.sendSystemMessage(Component::literal("C++ says hello to " + name));
        }
    });
}

/// Called by the game test: how many players the server has, seen from C++.
jint JNICALL countPlayers(JNIEnv* e, jclass, jobject rawServer) {
    return nativeBoundary(e, [&]() -> jint { return MinecraftServer(borrow, rawServer).getPlayerList().getPlayers().size(); });
}

NATIVEBRIDGE_ON_LOAD() {
    registerNatives(JavaClass::forName("com.example.nbexample.NbExample"),
                    {{"onPlayerJoined", "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/server/level/ServerPlayer;)V",
                      reinterpret_cast<void*>(&onPlayerJoined)},
                     {"countPlayers", "(Lnet/minecraft/server/MinecraftServer;)I", reinterpret_cast<void*>(&countPlayers)}});
}

} // namespace
