//! 秘密情報の保持。
//!
//! 要件（`docs/phase0/03-security-licensing.md` §5）:
//! * ログ・例外・UI に秘密を出さない → `Debug`/`Display` を実装しない
//! * 使用後にメモリをゼロ埋めする → `Drop` で `zeroize`
//! * 文字列に変換しない（`String` はゼロ埋めできないため）

use std::fmt;
use zeroize::Zeroize;

/// BEE のパスワード／鍵グラントを保持する。
///
/// 中身はバイト列として持つ（PBKDF2 はバイト列を要求するため `String` を経由しない）。
pub struct Secret {
    bytes: Vec<u8>,
    /// 秘密の「種別」だけを表示用に持つ。値は持たない。
    label: &'static str,
}

impl Secret {
    pub fn new(label: &'static str, value: impl AsRef<[u8]>) -> Self {
        Self {
            bytes: value.as_ref().to_vec(),
            label,
        }
    }

    /// 値を読み出す。**戻り値をログに出さないこと。**
    pub fn as_bytes(&self) -> &[u8] {
        &self.bytes
    }

    pub fn is_empty(&self) -> bool {
        self.bytes.is_empty()
    }
}

impl Drop for Secret {
    fn drop(&mut self) {
        self.bytes.zeroize();
    }
}

impl fmt::Debug for Secret {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        // 長さも出さない（長さは秘密の手掛かりになる）
        write!(f, "Secret<{}>(<redacted>)", self.label)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn debug_does_not_leak_value() {
        let s = Secret::new("bee-password", b"super-secret-value");
        let shown = format!("{s:?}");
        assert!(!shown.contains("super"));
        assert!(!shown.contains("secret-value"));
        assert!(shown.contains("<redacted>"));
    }

    #[test]
    fn bytes_are_accessible() {
        let s = Secret::new("bee-password", b"abc");
        assert_eq!(s.as_bytes(), b"abc");
    }
}
