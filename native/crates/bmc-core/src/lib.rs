#![forbid(unsafe_code)]
//! `bmc-core` — BasisMC Native の共通基盤。
//!
//! 設計方針（`docs/architecture/01-native.md`）:
//! * `unsafe` を禁止する。パーサやネットワークの攻撃面を型で狭めるため。
//! * 秘密情報は [`Secret`] でのみ扱い、`Debug`/`Display` に出さない。
//! * エラーは**内部詳細**と**外部に出す文言**を分離する。

pub mod error;
pub mod redact;
pub mod secret;

pub use error::{BeeError, PUBLIC_ERROR_MESSAGE};
pub use redact::redact_url;
pub use secret::Secret;
