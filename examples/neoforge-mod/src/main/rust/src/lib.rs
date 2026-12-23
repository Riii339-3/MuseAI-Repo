//! What the mod does in Rust.

use nativebridge::minecraft::network::chat::Component;
use nativebridge::minecraft::server::level::ServerPlayer;
use nativebridge::minecraft::server::MinecraftServer;
use nativebridge::prelude::*;

nativebridge::library!();

/// What the mod does in Rust. The build generates the Java class from this declaration.
#[native_class(java = "com.example.nbexample.RustNatives")]
pub struct RustNatives;

#[native_methods]
impl RustNatives {
    /// Greets the new player in everybody's chat.
    #[native_static]
    pub fn on_player_joined(server: &MinecraftServer, joined: &ServerPlayer) -> NativeResult {
        let name = joined.get_name()?.get_string()?;
        for player in &server.get_player_list()?.get_players()? {
            player?
                .send_system_message(Component::literal(format!("Rust says hello to {name}")))?;
        }
        Ok(())
    }

    /// @return how many players the server has, seen from Rust
    #[native_static]
    pub fn count_players(server: &MinecraftServer) -> NativeResult<i32> {
        server.get_player_list()?.get_players()?.size()
    }
}
