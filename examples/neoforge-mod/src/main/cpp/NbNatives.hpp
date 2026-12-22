#pragma once

#include <nativebridge/minecraft/server/MinecraftServer.hpp>
#include <nativebridge/minecraft/server/level/ServerPlayer.hpp>
#include <nativebridge/runtime/Native.hpp>

namespace nbexample {

/// What the mod does in C++. The build generates the Java class from this declaration.
NB_NATIVE_CLASS("com.example.nbexample.NbNatives")
class NbNatives {
public:
    /// Greets the new player in everybody's chat.
    NB_NATIVE_STATIC
    static void onPlayerJoined(const nativebridge::minecraft::server::MinecraftServer& server,
                               const nativebridge::minecraft::server::level::ServerPlayer& joined);

    /// @return how many players the server has, seen from C++
    NB_NATIVE_STATIC
    static int countPlayers(const nativebridge::minecraft::server::MinecraftServer& server);
};

} // namespace nbexample
