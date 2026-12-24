//! What Java can call. The build generates example.rust.* from this file.

use nativebridge::java::util::List;
use nativebridge::minecraft::server::level::ServerPlayer;
use nativebridge::minecraft::server::MinecraftServer;
use nativebridge::prelude::*;
use std::sync::atomic::{AtomicI32, Ordering};

/// Calculates, and passes every supported type through Rust.
#[native_class(java = "example.rust.RustMath")]
pub struct RustMath;

#[native_methods]
impl RustMath {
    /// Adds two numbers.
    /// @param a the first
    /// @return the sum
    #[native_static]
    fn add_numbers(a: i32, b: i32) -> i32 {
        a.wrapping_add(b)
    }

    /// Fields. Returns the number of failures so far.
    #[native_static]
    fn check_fields() -> NativeResult<i32> {
        crate::checks::fields()
    }

    #[native_static]
    fn next_char(value: JavaChar) -> JavaChar {
        JavaChar(value.0 + 1)
    }

    #[native_static]
    fn chars(value: Vec<JavaChar>) -> Vec<JavaChar> {
        value.into_iter().rev().collect()
    }

    #[native_static]
    fn flip(value: bool) -> bool {
        !value
    }

    #[native_static(name = "echo")]
    fn echo_i8(value: i8) -> i8 {
        value
    }

    #[native_static(name = "echo")]
    fn echo_i16(value: i16) -> i16 {
        value
    }

    #[native_static(name = "echo")]
    fn echo_char(value: u16) -> u16 {
        value
    }

    #[native_static(name = "echo")]
    fn echo_i64(value: i64) -> i64 {
        value
    }

    #[native_static(name = "echo")]
    fn echo_f32(value: f32) -> f32 {
        value
    }

    #[native_static(name = "echo")]
    fn echo_f64(value: f64) -> f64 {
        value
    }

    #[native_static]
    fn greet(name: &str) -> String {
        format!("Hello {name}")
    }

    #[native_static]
    fn nullable(text: Option<&str>) -> Option<String> {
        text.map(str::to_uppercase)
    }

    #[native_static]
    fn squares(values: &[i32]) -> Vec<i64> {
        values
            .iter()
            .map(|v| i64::from(*v) * i64::from(*v))
            .collect()
    }

    #[native_static]
    fn invert(values: Vec<bool>) -> Vec<bool> {
        values.into_iter().map(|v| !v).collect()
    }

    #[native_static]
    fn transpose(table: Vec<Vec<String>>) -> Vec<Vec<String>> {
        (0..table.first().map_or(0, Vec::len))
            .map(|column| table.iter().map(|row| row[column].clone()).collect())
            .collect()
    }

    #[native_static]
    fn lengths(texts: Vec<Option<String>>) -> Vec<i32> {
        texts
            .into_iter()
            .map(|t| t.map_or(-1, |t| t.chars().count() as i32))
            .collect()
    }

    #[native_static]
    fn same(values: JavaArray<f64>) -> JavaArray<f64> {
        values
    }

    #[native_static]
    fn players(server: &MinecraftServer) -> NativeResult<List<ServerPlayer>> {
        server.get_player_list()?.get_players()
    }

    #[native_static]
    fn reversed(mut players: Vec<ServerPlayer>) -> Vec<ServerPlayer> {
        players.reverse();
        players
    }

    #[native_static]
    fn type_of(object: &JavaObject) -> NativeResult<JavaClass> {
        object.get_class()
    }

    #[native_static(name = "throwing", access = "package")]
    fn fails(how: &str) -> NativeResult {
        match how {
            "error" => Err(NativeError::new("東😀")),
            "class" => Err(NativeError::throw(
                "java.lang.UnsupportedOperationException",
                "chosen",
            )),
            "std" => {
                how.parse::<i32>()?;
                Ok(())
            }
            "panic" => panic!("東 {how}"),
            "index" => {
                let empty: &[i32] = &[];
                Err(NativeError::new(empty[how.len()].to_string()))
            }
            _ => Ok(()),
        }
    }

    /// The exception of the task comes back as the same object.
    #[native_static]
    fn run_task(task: &nativebridge::java::lang::Runnable) -> NativeResult {
        task.run()
    }

    #[native_static]
    fn run_checks(server: &MinecraftServer) -> NativeResult<i32> {
        crate::checks::run(server)
    }

    /// Not there with the default features.
    #[cfg(feature = "more")]
    #[native_static]
    fn more(unknown: DoesNotExist) {}

    #[allow(dead_code)]
    fn invisible() {}
}

static ALIVE: AtomicI32 = AtomicI32::new(0);

/// Lives in Rust, is owned by Java.
#[native_class(java = "example.rust.RustCounter")]
pub struct Counter {
    value: i32,
}

#[native_methods]
impl Counter {
    #[native_constructor]
    fn new(start: i32) -> Result<Self, NativeError> {
        if start < 0 {
            return Err(NativeError::throw(
                "java.lang.IllegalArgumentException",
                "negative",
            ));
        }
        ALIVE.fetch_add(1, Ordering::SeqCst);
        Ok(Counter { value: start })
    }

    /// Starts with the sum of two others.
    #[native_constructor]
    fn sum(a: &Counter, b: &Counter) -> Counter {
        ALIVE.fetch_add(1, Ordering::SeqCst);
        Counter {
            value: a.value + b.value,
        }
    }

    #[native_method]
    fn next(&mut self) -> i32 {
        self.value += 1;
        self.value
    }

    #[native_method]
    fn get(&self) -> i32 {
        self.value
    }

    #[native_method]
    fn add_to(&self, other: &mut Self) {
        other.value += self.value;
    }

    /// Calls Java while the counter is in use.
    #[native_method]
    fn during(&mut self, task: &nativebridge::java::lang::Runnable) -> NativeResult {
        self.value += 100;
        task.run()
    }

    #[native_static]
    fn alive() -> i32 {
        ALIVE.load(Ordering::SeqCst)
    }
}

impl Drop for Counter {
    fn drop(&mut self) {
        ALIVE.fetch_sub(1, Ordering::SeqCst);
    }
}
