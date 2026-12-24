//! End-to-end test of the Rust side: what main.cpp and Natives.hpp check for C++.

mod checks;
mod fields;
mod natives;

nativebridge::library!(on_load = checks::loaded);
