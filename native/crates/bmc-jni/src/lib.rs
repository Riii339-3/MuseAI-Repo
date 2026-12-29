//! Java（Minecraft 側）との境界。
//!
//! 設計方針（`docs/architecture/02-java-native-bridge.md`）:
//! * 境界は **C ABI**。JNI はその入口の一つという位置づけ。
//! * 所有権と生存期間を曖昧にしないため、渡すのは値（数値・コピー）だけにする。
//! * 例外・スタックトレースに秘密情報を載せない。
//!
//! **このクレートだけが `unsafe` を許可される**（他のクレートは `forbid(unsafe_code)`）。
//! ただし Phase 1 の範囲では unsafe ブロックを必要としない。
//! 生ポインタは「受け取って捨てる」だけなので、参照外しをしない。

#![allow(unsafe_code)]

pub mod anim;

use std::ffi::c_void;

/// ABI バージョン。Java 側の `NativeBridge.EXPECTED_ABI_VERSION` と一致させる。
///
/// 互換性を壊す変更をしたら必ず上げる（Java 側は不一致ならロードを拒否する）。
pub const ABI_VERSION: u32 = 1;

/// C ABI でのバージョン確認（ABI テストと将来の初期化チェック用）。
#[no_mangle]
pub extern "C" fn bmc_abi_version() -> u32 {
    ABI_VERSION
}

/// JNI: `io.github.riiimc.basismc.nativebridge.NativeBridge#bmcAbiVersion()`。
///
/// JNI は `(JNIEnv*, jclass)` で呼ばれる。ここでは値しか返さないため、
/// 引数は受け取って捨てる（参照外しをしない）。
#[no_mangle]
pub extern "system" fn Java_io_github_riiimc_basismc_nativebridge_NativeBridge_bmcAbiVersion(
    _env: *mut c_void,
    _class: *mut c_void,
) -> i32 {
    ABI_VERSION as i32
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn abi_version_is_positive() {
        assert!(ABI_VERSION >= 1);
    }

    #[test]
    fn c_abi_matches_constant() {
        assert_eq!(bmc_abi_version(), ABI_VERSION);
    }
}
