#include "NbNatives.hpp"

#include <nativebridge/minecraft/network/chat/Component.hpp>

#include <string>

using namespace nativebridge;
using minecraft::network::chat::Component;
using minecraft::server::MinecraftServer;
using minecraft::server::level::ServerPlayer;

namespace nbexample {

void NbNatives::onPlayerJoined(const MinecraftServer& server, const ServerPlayer& joined) {
    const std::string name = joined.getName().getString();
    for (const ServerPlayer& player : server.getPlayerList().getPlayers()) {
        player.sendSystemMessage(Component::literal("C++ says hello to " + name));
    }
}

int NbNatives::countPlayers(const MinecraftServer& server) { return server.getPlayerList().getPlayers().size(); }

} // namespace nbexample
