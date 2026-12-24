//! Calls Java from Rust.

// Written for 0.4, whose names for fields still work. Only Component::empty() has become an Option since: nothing
// says that this constant is not null. The new names are in fields.rs.
#![allow(deprecated)]

use nativebridge::external::com::example::library::{Box as JavaBox, Box_Bits, Box_Entry};
use nativebridge::external::{mapped::Named, optional::Extra};
use nativebridge::java::lang::Integer;
use nativebridge::minecraft::core::BlockPos;
use nativebridge::minecraft::network::chat::Component;
use nativebridge::minecraft::server::level::{GameType, ServerPlayer};
use nativebridge::minecraft::server::MinecraftServer;
use nativebridge::prelude::*;
use std::cell::RefCell;
use std::sync::atomic::{AtomicBool, AtomicI32, Ordering};

pub static FAILURES: AtomicI32 = AtomicI32::new(0);
static LOADED: AtomicBool = AtomicBool::new(false);

macro_rules! check {
    ($condition:expr) => {
        if !$condition {
            $crate::checks::FAILURES.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
            eprintln!("FAILED {}:{}: {}", file!(), line!(), stringify!($condition));
        }
    };
}
pub(crate) use check;

pub fn loaded() -> NativeResult {
    LOADED.store(
        JavaClass::for_name("example.ExampleMod")?.get_name()? == "example.ExampleMod",
        Ordering::SeqCst,
    );
    Ok(())
}

pub fn run(server: &MinecraftServer) -> NativeResult<i32> {
    check!(LOADED.load(Ordering::SeqCst));
    chain_and_iteration(server)?;
    let player = server.get_player_list()?.get_players()?.get(0)?;
    members_and_fields(&player)?;
    library()?;
    mappings()?;
    errors(&player)?;
    threads(&player)?;
    lifetimes(&player)?;
    compile_only()?;
    many_objects()?;
    Ok(FAILURES.load(Ordering::SeqCst))
}

pub fn fields() -> NativeResult<i32> {
    crate::fields::run()?;
    Ok(FAILURES.load(Ordering::SeqCst))
}

pub fn message<T>(result: NativeResult<T>) -> String {
    result
        .err()
        .map_or("(no error)".into(), |e| format!("{e:?}"))
}

fn chain_and_iteration(server: &MinecraftServer) -> NativeResult {
    let players = server.get_player_list()?.get_players()?;
    for player in &players {
        let text = Component::literal("Hello from Rust ")?.append_string("東😀")?;
        player?.send_system_message(text.append_component(Component::literal("!")))?;
    }
    check!(players.size()? == 3);
    check!(server.get_player_list()?.get_max_players()? == 20);
    check!(players.get(2)?.get_uuid()?.to_string() == "00000000-0000-0000-0000-000000000002");
    check!(Component::empty()?.expect("set in Java").get_string()? == "");
    check!(Component::literal("x")?.copy()?.get_string()? == "x");
    let names = players
        .iter()
        .map(|p| Ok(p?.get_uuid()?.to_string()))
        .collect::<NativeResult<Vec<_>>>()?;
    check!(names.len() == 3 && names[0].ends_with("00"));
    Ok(())
}

fn members_and_fields(player: &ServerPlayer) -> NativeResult {
    player.set_health(16.0)?;
    check!(player.get_health()? == 16.0);
    let count = ServerPlayer::get_count()?;
    ServerPlayer::set_count(count + 1)?;
    check!(ServerPlayer::get_count()? == count + 1);

    let pos = BlockPos::new(1, 2, 3)?
        .offset_i32_i32_i32(1, 1, 1)?
        .offset(BlockPos::zero())?;
    pos.set_y(64)?;
    check!((pos.get_x()?, pos.get_y()?, pos.get_z()?) == (2, 64, 4));
    player.teleport_to(&pos)?;
    check!(player.block_position()?.is_same(&pos)?);
    check!(player.block_position()?.equals(BlockPos::new(2, 64, 4))?);

    const { assert!(BlockPos::PACKED_X_LENGTH == 26 && BlockPos::MIN == i64::MIN) };
    check!(BlockPos::HALF == 0.5 && BlockPos::NAME == "pos \"??/\" ä東");

    check!(player.game_mode()?.is_same(&GameType::creative()?)?);
    check!(player.game_mode()?.name()? == "CREATIVE" && player.game_mode()?.ordinal()? == 1);
    check!(GameType::values()?.len()? == 2);
    check!(GameType::value_of("SURVIVAL")?.is_same(&GameType::survival()?)?);

    // Not generated because it is protected, still reachable by name.
    // SAFETY: the types match the descriptors.
    unsafe {
        check!(player.get_field::<i32>("secret", "I")? == 42);
        check!(player.call::<f32>("getHealth", "()F", &[])? == 16.0);
    }
    check!(player.get_class()?.get_name()? == "net.minecraft.server.level.ServerPlayer");
    check!(player.instance_of::<ServerPlayer>()? && !player.instance_of::<Component>()?);
    Ok(())
}

fn library() -> NativeResult {
    let text = JavaBox::<JavaString>::new("東")?;
    check!(text.get()? == "東" && text.get_value()?.to_rust()?.len() == 3);
    check!(
        text.describe_bool(true)? == "boolean true"
            && text.describe_string("text")? == "String text"
    );
    check!(text.describe_i64(5)? == "long 5");
    let values = JavaArray::<JavaObject>::new(2)?;
    values.set(0, JavaString::new("a")?.as_object().clone())?;
    check!(text.describe_object_array(&values)? == "varargs 2");
    check!(!text.delete("other")? && text.delete("東")?);
    check!(text.get()?.is_null() && text.get()?.optional().is_none());

    check!(Box_Entry::LETTER == u16::from(b'x') && Box_Entry::NOT_A_NUMBER.is_nan());
    check!(Box_Bits::reverse(&[1, 2, 3])?.to_vec()? == [3, 2, 1]);
    check!(
        Box_Bits::as_byte(-128)? == -128
            && Box_Bits::as_short(-32768)? == -32768
            && Box_Bits::as_char(u16::MAX)? == u16::MAX
    );
    check!(Box_Bits::sum(0.5, 0.25, 1 << 40)? == 1099511627776.75);
    let table = Box_Bits::table()?;
    check!(table.get(0)?.get(1)? == "b" && table.get(1)?.len()? == 1);
    check!(Integer::value_of_i32(5)?.int_value()? == 5);
    // An excluded class is still usable as an opaque object.
    check!(JavaBox::hidden()?.get_class()?.get_name()? == "com.example.library.Box$Hidden");
    Ok(())
}

fn mappings() -> NativeResult {
    check!(Named::greeting()? == "obfuscated");
    let named = Named::new()?;
    named.set_counter(9)?;
    check!(named.self_(&named)?.get_counter()? == 9);
    check!(named.get_class()?.get_name()? == "obf.a");
    Ok(())
}

fn errors(player: &ServerPlayer) -> NativeResult {
    let error = player.teleport_to(Null).unwrap_err();
    let exception = error.exception().map(|e| e.to_string()).unwrap_or_default();
    check!(
        exception.contains("java.lang.IllegalArgumentException")
            && exception.contains("no position 東")
    );
    // The pending exception is gone, Java can be used again.
    check!(player.get_health().is_ok());
    check!(message(player.cast::<BlockPos>())
        .contains("ServerPlayer is not a net.minecraft.core.BlockPos"));
    check!(message(JavaObject::null().get_class()) != "(no error)");
    // SAFETY: there is no such method.
    check!(message(unsafe { player.call::<()>("missing", "()V", &[]) }).contains("missing"));
    check!(message(JavaClass::for_name("does.not.Exist")).contains("does"));
    check!(message(JavaArray::<i32>::new(2)?.get(2)) != "(no error)");
    let length = nativebridge::with_jni(|env| env.get_array_length(&env.new_int_array(7)?))?;
    check!(length == 7);
    Ok(())
}

fn threads(player: &ServerPlayer) -> NativeResult {
    let global = player.to_global()?;
    let weak = Weak::new(player)?;
    let name = std::thread::spawn(move || -> Result<String, String> {
        // A thread Java knows nothing about: attached on demand, classes found through the mod's loader.
        let work = || -> NativeResult<String> {
            let mode = global.game_mode()?.name()?.to_rust()?;
            // First use of this class, so it is not in any cache yet.
            let entry = Box_Entry::<JavaString>::new()?.get_class()?.get_name()?;
            let same = weak
                .upgrade()?
                .is_some_and(|p| p.is_same(&*global).unwrap_or(false));
            Ok(format!("{mode} {entry} {same}"))
        };
        work().map_err(|e| format!("{e:?}"))
    })
    .join()
    .expect("no panic");
    check!(name == Ok("CREATIVE com.example.library.Box$Entry true".into()));
    Ok(())
}

thread_local! {
    static KEPT: RefCell<Option<ServerPlayer>> = const { RefCell::new(None) };
}

fn lifetimes(player: &ServerPlayer) -> NativeResult {
    let kept = nativebridge::scope(|| {
        KEPT.with(|k| *k.borrow_mut() = Some(player.clone()));
        player.to_global()
    })?;
    check!(kept.get_health()? == 16.0);
    let late = KEPT.with(|k| k.borrow_mut().take()).expect("stored above");
    check!(message(late.get_health()).contains("has ended"));
    check!(message(late.clone().get_health()).contains("has ended"));
    Ok(())
}

fn compile_only() -> NativeResult {
    check!(nativebridge::is_available::<ServerPlayer>());
    check!(!nativebridge::is_available::<Extra>());
    check!(message(Extra::value()).contains("optional"));
    Ok(())
}

/// More objects than the JVM allows as local references at once.
fn many_objects() -> NativeResult {
    let mut sum = 0i64;
    for i in 0..200_000 {
        sum += i64::from(BlockPos::new(i, 0, 0)?.get_x()?);
    }
    check!(sum == 19_999_900_000);
    Ok(())
}
