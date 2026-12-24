//! What the mod does in Rust.

use nativebridge::minecraft::core::BlockPos;
use nativebridge::minecraft::network::chat::Component;
use nativebridge::minecraft::server::level::ServerPlayer;
use nativebridge::minecraft::server::MinecraftServer;
use nativebridge::minecraft::world::level::block::Blocks;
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

    /// Makes the player 100 ticks older and lets them fall.
    /// @return whether what Rust reads makes sense
    #[native_static]
    pub fn update_fields(player: &ServerPlayer) -> NativeResult<bool> {
        // Inherited from Entity.
        player.set_tick_count(player.tick_count()? + 100)?;
        player.set_fall_distance(1.5)?;
        // Vec3 has both a field x and a method x().
        let position = player.position()?;
        Ok(position.field_x()? == position.x()?
            // Marked with @Nullable, so it is an Option. Minecraft says that the others are never null.
            && player.fishing()?.is_none()
            && player.connection()?.get_player()?.is_same(player)?
            && BlockPos::zero()?.get_x()? == 0
            && Blocks::stone()?.get_name()?.get_string()? != "")
    }
}
