//! エラー型。
//!
//! セキュリティ要件（`docs/phase0/03-security-licensing.md` §2.1）により、
//! **外部へ返す文言は全ケースで同一**でなければならない（パディングオラクル対策）。
//! 内部の詳細はログにのみ残し、ネットワークや UI には出さない。

use std::fmt;

/// 外部に見せてよい唯一のメッセージ。
pub const PUBLIC_ERROR_MESSAGE: &str = "破損または非対応の BEE です。";

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum BeeError {
    /// ヘッダの Connector 長が不正（0 以下、または上限超過）
    ConnectorLengthInvalid(i64),
    /// データが途中で切れている（どこで切れたかの内部情報を持つ）
    Truncated(&'static str),
    /// Section が宣言された長さに対して範囲外
    SectionOutOfRange,
    /// 復号失敗（鍵違い・パディング不正など）
    DecryptFailed(&'static str),
    /// Section が 1 つも無い
    NoSections,
    /// Connector の JSON が不正
    JsonInvalid(&'static str),
    /// 鍵グラントに該当 salt の鍵が無い
    GrantKeyMissing,
    /// 未対応の形式
    Unsupported(&'static str),
    /// 整合性検証の失敗
    IntegrityFailed(&'static str),
}

impl BeeError {
    /// 検証（テストベクタ照合）用の分類名。
    ///
    /// `tests/vectors/expected/*.json` の `reason_class` と一致させる。
    /// **これは外部 API ではない**（テストと診断のためだけに使う）。
    pub fn class(&self) -> &'static str {
        match self {
            BeeError::ConnectorLengthInvalid(_) => "connector_length_invalid",
            BeeError::Truncated(_) => "truncated",
            BeeError::SectionOutOfRange => "section_out_of_range",
            BeeError::NoSections => "no_sections",
            // 復号・JSON 不正・鍵欠落は、外部から区別できないよう同じ分類にまとめる
            BeeError::DecryptFailed(_) | BeeError::JsonInvalid(_) | BeeError::GrantKeyMissing => {
                "decrypt_failed"
            }
            BeeError::Unsupported(_) => "unsupported",
            BeeError::IntegrityFailed(_) => "integrity_failed",
        }
    }

    /// 外部（UI・ログ・ネットワーク）へ出してよい文言。
    pub fn public_message(&self) -> &'static str {
        PUBLIC_ERROR_MESSAGE
    }
}

impl fmt::Display for BeeError {
    /// 内部診断用。秘密情報は含めない（`Secret` は Debug/Display を持たない）。
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            BeeError::ConnectorLengthInvalid(n) => write!(f, "connector length invalid: {n}"),
            BeeError::Truncated(where_) => write!(f, "truncated: {where_}"),
            BeeError::SectionOutOfRange => write!(f, "section out of range"),
            BeeError::DecryptFailed(why) => write!(f, "decrypt failed: {why}"),
            BeeError::NoSections => write!(f, "no sections"),
            BeeError::JsonInvalid(why) => write!(f, "connector json invalid: {why}"),
            BeeError::GrantKeyMissing => write!(f, "grant has no key for this salt"),
            BeeError::Unsupported(what) => write!(f, "unsupported: {what}"),
            BeeError::IntegrityFailed(why) => write!(f, "integrity failed: {why}"),
        }
    }
}

impl std::error::Error for BeeError {}
