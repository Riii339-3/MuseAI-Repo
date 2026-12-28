#![forbid(unsafe_code)]
//! `bmc-bee` — BEE ファイルの解析と復号。
//!
//! 仕様は `docs/reference/bee-format.md`。参照実装は `tools/bee-ref/bee_ref.py`。
//! 両者の出力が一致することを `tests/vectors.rs` で検証する。
//!
//! 形式の要点（BasisVR/Basis@developer で確認済み）:
//! * リモート: `i64 LE(connector_len) || connector_block || section_block...`
//! * 暗号化ブロック: `salt(16) || IV(16) || AES-256-CBC/PKCS7`
//! * 鍵: PBKDF2-HMAC-SHA1(UTF-8 password, salt, 10_000, 32)
//! * `EndByte` は**暗号化後**の長さ

use bmc_core::{BeeError, Secret};

use aes::Aes256;
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use cbc::cipher::{
    block_padding::{NoPadding, Pkcs7},
    generic_array::GenericArray,
    BlockDecryptMut, BlockEncryptMut, KeyIvInit,
};
use serde_json::{json, Value};
use sha1::Sha1;

// --- 定数（BasisBeeConstants.cs と一致させる） ---------------------------------
pub const REMOTE_HEADER_SIZE: usize = 8;
pub const DISK_HEADER_SIZE: usize = 4;
pub const MAX_CONNECTOR_BYTES: u64 = 64 * 1024 * 1024;
pub const MAX_SECTION_BYTES: u64 = 4 * 1024 * 1024 * 1024;

// --- 暗号パラメータ（BasisEncryptionWrapper.cs と一致させる） -------------------
pub const SALT_SIZE: usize = 16;
pub const IV_SIZE: usize = 16;
pub const KEY_SIZE: usize = 32;
pub const PBKDF2_ITERATIONS: u32 = 10_000;
pub const AES_BLOCK: usize = 16;
pub const GRANT_ENTRY: usize = SALT_SIZE + KEY_SIZE;
pub const MAX_GRANT_ENTRIES: usize = 64;

pub const KEY_REQUEST_PREFIX: &[u8] = b"\x01basis-keyreq-v1:";
pub const KEY_GRANT_PREFIX: &[u8] = b"\x01basis-keys-v1:";
/// トークンを組み立てるとき用（`KEY_GRANT_PREFIX` と同じ内容）。
pub const KEY_GRANT_PREFIX_STR: &str = "\u{1}basis-keys-v1:";

pub type GrantEntry = ([u8; SALT_SIZE], [u8; KEY_SIZE]);

// ============================================================================
// 鍵導出
// ============================================================================

/// PBKDF2-HMAC-SHA1 で 32 バイトの鍵を導出する。
///
/// パスワードが鍵グラント形式なら PBKDF2 を行わず、salt に対応する鍵を返す
/// （Basis の `DeriveKeyPbkdf2Sha1` と同じ分岐）。
pub fn derive_key(secret: &Secret, salt: &[u8]) -> Result<[u8; KEY_SIZE], BeeError> {
    let pw = secret.as_bytes();
    if pw.starts_with(KEY_GRANT_PREFIX) {
        return grant_key_for(secret, salt);
    }
    if pw.starts_with(KEY_REQUEST_PREFIX) {
        // 「鍵はまだ受信していない」プレースホルダ
        return Err(BeeError::DecryptFailed("content keys not received yet"));
    }
    let mut key = [0u8; KEY_SIZE];
    pbkdf2::pbkdf2_hmac::<Sha1>(pw, salt, PBKDF2_ITERATIONS, &mut key);
    Ok(key)
}

// ============================================================================
// 鍵グラント  u16 LE count || count * (salt16 || key32)
// ============================================================================

pub fn build_grant(entries: &[GrantEntry]) -> Result<String, BeeError> {
    if entries.is_empty() || entries.len() > MAX_GRANT_ENTRIES {
        return Err(BeeError::Unsupported("grant entry count out of range"));
    }
    let mut blob = Vec::with_capacity(2 + entries.len() * GRANT_ENTRY);
    blob.extend_from_slice(&(entries.len() as u16).to_le_bytes());
    for (salt, key) in entries {
        blob.extend_from_slice(salt);
        blob.extend_from_slice(key);
    }
    Ok(format!("{KEY_GRANT_PREFIX_STR}{}", B64.encode(&blob)))
}

pub fn parse_grant(token: &str) -> Result<Vec<GrantEntry>, BeeError> {
    let bytes = token.as_bytes();
    if !bytes.starts_with(KEY_GRANT_PREFIX) {
        return Err(BeeError::DecryptFailed("not a grant token"));
    }
    let blob = B64
        .decode(&bytes[KEY_GRANT_PREFIX.len()..])
        .map_err(|_| BeeError::DecryptFailed("grant base64 invalid"))?;
    if blob.len() < 2 {
        return Err(BeeError::DecryptFailed("grant too short"));
    }
    let count = u16::from_le_bytes([blob[0], blob[1]]) as usize;
    if count == 0
        || count > MAX_GRANT_ENTRIES
        || blob.len() != 2 + count * GRANT_ENTRY
    {
        return Err(BeeError::DecryptFailed("grant malformed"));
    }
    let mut out = Vec::with_capacity(count);
    for i in 0..count {
        let off = 2 + i * GRANT_ENTRY;
        let mut salt = [0u8; SALT_SIZE];
        salt.copy_from_slice(&blob[off..off + SALT_SIZE]);
        let mut key = [0u8; KEY_SIZE];
        key.copy_from_slice(&blob[off + SALT_SIZE..off + GRANT_ENTRY]);
        out.push((salt, key));
    }
    Ok(out)
}

fn grant_key_for(secret: &Secret, salt: &[u8]) -> Result<[u8; KEY_SIZE], BeeError> {
    let pw = secret.as_bytes();
    let tail = std::str::from_utf8(&pw[KEY_GRANT_PREFIX.len()..])
        .map_err(|_| BeeError::DecryptFailed("grant not utf8"))?;
    let token = format!("{KEY_GRANT_PREFIX_STR}{tail}");
    for (s, k) in parse_grant(&token)? {
        if s.as_slice() == salt {
            return Ok(k);
        }
    }
    Err(BeeError::GrantKeyMissing)
}

// ============================================================================
// 暗号化ブロック
// ============================================================================

pub fn encrypt_block(
    plaintext: &[u8],
    secret: &Secret,
    salt: &[u8; SALT_SIZE],
    iv: &[u8; IV_SIZE],
) -> Result<Vec<u8>, BeeError> {
    let key = derive_key(secret, salt)?;
    let key_block = GenericArray::from(key);
    let iv_block = GenericArray::from(*iv);
    let ciphertext = cbc::Encryptor::<Aes256>::new(&key_block, &iv_block)
        .encrypt_padded_vec_mut::<Pkcs7>(plaintext);

    let mut out = Vec::with_capacity(SALT_SIZE + IV_SIZE + ciphertext.len());
    out.extend_from_slice(salt);
    out.extend_from_slice(iv);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

/// `salt(16) || IV(16) || ciphertext` を復号する。
pub fn decrypt_block(block: &[u8], secret: &Secret) -> Result<Vec<u8>, BeeError> {
    if block.len() < SALT_SIZE + IV_SIZE + AES_BLOCK {
        return Err(BeeError::Truncated("encrypted block"));
    }
    let salt = &block[..SALT_SIZE];
    let iv = &block[SALT_SIZE..SALT_SIZE + IV_SIZE];
    let ciphertext = &block[SALT_SIZE + IV_SIZE..];
    if ciphertext.len() % AES_BLOCK != 0 {
        return Err(BeeError::DecryptFailed("ciphertext not block aligned"));
    }

    let key = derive_key(secret, salt)?;
    let key_block = GenericArray::from(key);
    let iv_block = GenericArray::from_slice(iv).to_owned();

    cbc::Decryptor::<Aes256>::new(&key_block, &iv_block)
        .decrypt_padded_vec_mut::<Pkcs7>(ciphertext)
        .map_err(|_| BeeError::DecryptFailed("bad padding"))
}

/// Basis の並列復号と同じ方式（16 バイト境界で分割し、直前の暗号文ブロックを IV にする）で復号する。
///
/// 結果は [`decrypt_block`] と同一でなければならない（テストで検証する）。
pub fn decrypt_block_chunked(
    block: &[u8],
    secret: &Secret,
    chunks: usize,
) -> Result<Vec<u8>, BeeError> {
    if chunks == 0 {
        return Err(BeeError::Unsupported("zero chunks"));
    }
    if block.len() < SALT_SIZE + IV_SIZE + AES_BLOCK {
        return Err(BeeError::Truncated("encrypted block"));
    }
    let salt = &block[..SALT_SIZE];
    let iv = &block[SALT_SIZE..SALT_SIZE + IV_SIZE];
    let ciphertext = &block[SALT_SIZE + IV_SIZE..];
    if ciphertext.len() % AES_BLOCK != 0 {
        return Err(BeeError::DecryptFailed("ciphertext not block aligned"));
    }

    let key = derive_key(secret, salt)?;
    let key_block = GenericArray::from(key);
    let block_count = ciphertext.len() / AES_BLOCK;

    let mut out = Vec::with_capacity(ciphertext.len());
    for i in 0..chunks {
        let b_start = block_count * i / chunks;
        let b_end = block_count * (i + 1) / chunks;
        let (start, end) = (b_start * AES_BLOCK, b_end * AES_BLOCK);
        if start >= end {
            continue;
        }
        // 先頭以外は直前の暗号文ブロックが IV（CBC 連鎖）
        let chunk_iv = if start == 0 {
            GenericArray::from_slice(iv).to_owned()
        } else {
            GenericArray::from_slice(&ciphertext[start - AES_BLOCK..start]).to_owned()
        };
        let mut plain = cbc::Decryptor::<Aes256>::new(&key_block, &chunk_iv)
            .decrypt_padded_vec_mut::<NoPadding>(&ciphertext[start..end])
            .map_err(|_| BeeError::DecryptFailed("chunk decrypt"))?;
        if i + 1 == chunks {
            strip_pkcs7(&mut plain)?;
        }
        out.extend_from_slice(&plain);
    }
    Ok(out)
}

fn strip_pkcs7(data: &mut Vec<u8>) -> Result<(), BeeError> {
    let pad = *data.last().ok_or(BeeError::DecryptFailed("empty plaintext"))? as usize;
    if pad == 0 || pad > AES_BLOCK || pad > data.len() {
        return Err(BeeError::DecryptFailed("bad padding"));
    }
    if !data[data.len() - pad..].iter().all(|&b| b as usize == pad) {
        return Err(BeeError::DecryptFailed("bad padding"));
    }
    data.truncate(data.len() - pad);
    Ok(())
}

// ============================================================================
// Connector
// ============================================================================

/// Basis は `{"Value": {...}}` で書く（`BasisSerialization.SerializeValue`）。
pub fn encode_connector(connector: &Value) -> Vec<u8> {
    serde_json::to_vec(&json!({ "Value": connector })).unwrap_or_default()
}

pub fn decode_connector(raw: &[u8]) -> Result<Value, BeeError> {
    let parsed: Value = serde_json::from_slice(raw)
        .map_err(|_| BeeError::JsonInvalid("connector is not valid json"))?;
    let value = parsed
        .get("Value")
        .ok_or(BeeError::JsonInvalid("missing Value wrapper"))?;
    if !value.is_object() {
        return Err(BeeError::JsonInvalid("Value is not an object"));
    }
    Ok(value.clone())
}

fn entries(connector: &Value) -> Result<&Vec<Value>, BeeError> {
    connector
        .get("BasisBundleGenerated")
        .and_then(|v| v.as_array())
        .ok_or(BeeError::NoSections)
}

fn end_byte(entry: &Value) -> Result<i64, BeeError> {
    entry
        .get("EndByte")
        .and_then(|v| v.as_i64())
        .ok_or(BeeError::Unsupported("EndByte missing"))
}

// ============================================================================
// BEE 本体
// ============================================================================

pub struct ParsedBee {
    pub connector: Value,
    /// (Section エントリ, **暗号化されたまま**の Section バイト列)
    pub sections: Vec<(Value, Vec<u8>)>,
    /// 要求された Platform に対して選ばれる Section の添字（`entry_index` と同じ規則）。
    pub selected: Option<usize>,
}

/// 各 Section の (start, end) を返す（両端含む）。仕様 §1 の式そのもの。
pub fn section_ranges(
    connector: &Value,
    connector_len: usize,
) -> Result<Vec<(usize, usize)>, BeeError> {
    let mut previous_end: i64 = (REMOTE_HEADER_SIZE + connector_len) as i64 - 1;
    let mut out = Vec::new();
    for entry in entries(connector)? {
        let len = end_byte(entry)?;
        if len <= 0 || len as u64 > MAX_SECTION_BYTES {
            return Err(BeeError::SectionOutOfRange);
        }
        let start = previous_end + 1;
        let end = start + len - 1;
        if end < start {
            return Err(BeeError::SectionOutOfRange);
        }
        out.push((start as usize, end as usize));
        previous_end = end;
    }
    Ok(out)
}

fn platform_of(entry: &Value) -> Option<&str> {
    entry.get("Platform").and_then(|p| p.as_str())
}

/// Platform 選択規則（Basis のダウンロード経路 `DownloadBEEEx` に合わせる）。
///
/// * 完全一致を優先し、無ければ `Generic`。
/// * 完全一致が複数ある場合は **最後の一致** を採る。
///   `DownloadBEEEx` は一致しても `break` せず上書きし続けるため。
/// * `Generic` は `DownloadBEEEx` が最初に見つけた候補を保持するため **先の一致** を採る。
///   `Platform` の比較は Basis の `IsGenericBundle` と同じく大小を区別しない。
///   なお上流の `GetPlatform` は完全一致も先勝ちであり、Basis 内部で規則が食い違う
///   （`docs/reference/bee-format.md` §4）。
pub fn select_section<'a>(connector: &'a Value, platform: &str) -> Option<&'a Value> {
    let all = connector.get("BasisBundleGenerated")?.as_array()?;
    let idx = entry_index(connector, platform)?;
    all.get(idx)
}

/// `select_section` で選ばれるエントリの添字。
pub fn entry_index(connector: &Value, platform: &str) -> Option<usize> {
    let all = connector.get("BasisBundleGenerated")?.as_array()?;
    all.iter()
        .rposition(|e| platform_of(e) == Some(platform))
        .or_else(|| {
            all.iter()
                .position(|e| platform_of(e).map_or(false, |p| p.eq_ignore_ascii_case("Generic")))
        })
}

/// リモート形式の BEE を読む。`docs/reference/bee-format.md` §4 の検証を行う。
pub fn parse_bee(data: &[u8], secret: &Secret, platform: &str) -> Result<ParsedBee, BeeError> {
    if data.len() < REMOTE_HEADER_SIZE {
        return Err(BeeError::Truncated("header"));
    }
    let mut len_buf = [0u8; REMOTE_HEADER_SIZE];
    len_buf.copy_from_slice(&data[..REMOTE_HEADER_SIZE]);
    let connector_len_signed = i64::from_le_bytes(len_buf);
    if connector_len_signed <= 0 || connector_len_signed as u64 > MAX_CONNECTOR_BYTES {
        return Err(BeeError::ConnectorLengthInvalid(connector_len_signed));
    }
    let connector_len = connector_len_signed as usize;
    let connector_end = REMOTE_HEADER_SIZE + connector_len;
    if data.len() < connector_end {
        return Err(BeeError::Truncated("connector"));
    }

    let connector = decode_connector(&decrypt_block(&data[REMOTE_HEADER_SIZE..connector_end], secret)?)?;
    if entries(&connector)?.is_empty() {
        return Err(BeeError::NoSections);
    }

    let ranges = section_ranges(&connector, connector_len)?;
    let all = entries(&connector)?;
    let mut sections = Vec::with_capacity(ranges.len());
    for (entry, (start, end)) in all.iter().zip(ranges) {
        if end >= data.len() || start > end {
            return Err(BeeError::SectionOutOfRange);
        }
        sections.push((entry.clone(), data[start..=end].to_vec()));
    }
    let selected = entry_index(&connector, platform);
    Ok(ParsedBee {
        connector,
        sections,
        selected,
    })
}

/// Section を復号し、AssetBundle 平文だけを返す。
///
/// `AssetBundleEndByte` は**暗号化された** AssetBundle ブロックの長さであり、
/// 復号後の平文長ではない。Basis の `BasisEncryptionToData.AssetBundlePart` と同じく、
/// 先に暗号化側の先頭部分を切り出してから復号する。後続のグラフィックス状態ペイロードは
/// 独立に暗号化されているため、平文を切り取る方式では復号自体が壊れる。
pub fn decrypt_section(
    entry: &Value,
    encrypted: &[u8],
    secret: &Secret,
) -> Result<Vec<u8>, BeeError> {
    let end = entry.get("AssetBundleEndByte").and_then(|v| v.as_i64()).unwrap_or(0);
    let part: &[u8] = if end > 0 {
        if end as usize > encrypted.len() {
            return Err(BeeError::SectionOutOfRange);
        }
        &encrypted[..end as usize]
    } else {
        encrypted
    };
    decrypt_block(part, secret)
}

/// グラフィックス状態ペイロードを選択する。
///
/// Basis の `BasisEncryptionToData.TryGetEmbeddedGraphicsStatePart` と同じ規則:
/// `GraphicsAPI` と `RuntimePlatform` は大小を区別せず、`QualityLevelName` は区別する。
/// `RuntimePlatform` / `QualityLevelName` が空欄または欠落した宣言はどの要求にも一致する。
/// 一致する最初のペイロードを返す。
pub fn select_graphics_state_payload<'a>(
    entry: &'a Value,
    graphics_api: &str,
    runtime_platform: &str,
    quality_level_name: &str,
) -> Option<&'a Value> {
    let payloads = entry.get("GraphicsStatePayloads")?.as_array()?;
    payloads.iter().find(|payload| {
        let length = payload.get("Length").and_then(|v| v.as_i64()).unwrap_or(0);
        if length <= 0 {
            return false;
        }
        let api_ok = payload
            .get("GraphicsAPI")
            .and_then(|v| v.as_str())
            .map_or(false, |api| api.eq_ignore_ascii_case(graphics_api));
        if !api_ok {
            return false;
        }
        let platform = payload.get("RuntimePlatform").and_then(|v| v.as_str());
        let platform_ok = platform.map_or(true, |p| {
            p.is_empty() || p.eq_ignore_ascii_case(runtime_platform)
        });
        if !platform_ok {
            return false;
        }
        let quality = payload.get("QualityLevelName").and_then(|v| v.as_str());
        quality.map_or(true, |q| q.is_empty() || q == quality_level_name)
    })
}

/// グラフィックス状態ペイロードを復号する。
///
/// `Offset` / `Length` は暗号化された Section 先頭からの位置であり、
/// ペイロード本体も独立に暗号化されている。範囲が Section を超える場合は失敗する。
pub fn decrypt_graphics_state(
    payload: &Value,
    encrypted_section: &[u8],
    secret: &Secret,
) -> Result<Vec<u8>, BeeError> {
    let offset = payload.get("Offset").and_then(|v| v.as_i64()).unwrap_or(-1);
    let length = payload.get("Length").and_then(|v| v.as_i64()).unwrap_or(0);
    if offset < 0 || length <= 0 || offset as usize > encrypted_section.len()
        || length as usize > encrypted_section.len() - offset as usize
    {
        return Err(BeeError::SectionOutOfRange);
    }
    let start = offset as usize;
    decrypt_block(&encrypted_section[start..start + length as usize], secret)
}

/// AssetBundle の CRC32 を検証する。
///
/// Basis は `AssetBundle.LoadFromMemoryAsync(bytes, crc)` で Unity に検証させるが、
/// BasisMC は Unity を持たないため自前で検証する（`docs/phase0/02-bee-compat.md` §5）。
/// `AssetBundleCRC` が 0 の場合は「宣言なし」として検証しない。
pub fn verify_asset_bundle_crc(entry: &Value, plaintext: &[u8]) -> Result<(), BeeError> {
    let declared = entry
        .get("AssetBundleCRC")
        .and_then(|v| v.as_u64())
        .unwrap_or(0);
    if declared == 0 {
        return Ok(());
    }
    let actual = crc32fast::hash(plaintext) as u64;
    if actual != declared {
        return Err(BeeError::IntegrityFailed("crc mismatch"));
    }
    Ok(())
}

// ============================================================================
// ディスクキャッシュ形式（Int32 ヘッダ）
// ============================================================================

/// リモート形式から、選択した 1 Section だけを持つキャッシュ形式を作る。
pub fn to_disk_format(
    remote: &[u8],
    connector_len: usize,
    section_start: usize,
    section_end: usize,
) -> Result<Vec<u8>, BeeError> {
    let connector_end = REMOTE_HEADER_SIZE + connector_len;
    if remote.len() < connector_end || section_end >= remote.len() || section_start > section_end {
        return Err(BeeError::SectionOutOfRange);
    }
    let mut out = Vec::with_capacity(DISK_HEADER_SIZE + connector_len + (section_end - section_start + 1));
    out.extend_from_slice(&(connector_len as i32).to_le_bytes());
    out.extend_from_slice(&remote[REMOTE_HEADER_SIZE..connector_end]);
    out.extend_from_slice(&remote[section_start..=section_end]);
    Ok(out)
}

/// キャッシュ形式を読む。
///
/// **キャッシュは自己記述ではない**: Section を 1 つしか持たないが、Connector には
/// 全プラットフォーム分が列挙されている。したがって `platform` が必須。
/// Basis は `.BME` メタの `DownloadedPlatform` とファイル名で補っている。
pub fn parse_disk_format(
    data: &[u8],
    secret: &Secret,
    platform: &str,
) -> Result<ParsedBee, BeeError> {
    if data.len() < DISK_HEADER_SIZE {
        return Err(BeeError::Truncated("disk header"));
    }
    let mut len_buf = [0u8; DISK_HEADER_SIZE];
    len_buf.copy_from_slice(&data[..DISK_HEADER_SIZE]);
    let connector_len_signed = i32::from_le_bytes(len_buf);
    if connector_len_signed <= 0 || connector_len_signed as u64 > MAX_CONNECTOR_BYTES {
        return Err(BeeError::ConnectorLengthInvalid(connector_len_signed as i64));
    }
    let connector_len = connector_len_signed as usize;
    let connector_end = DISK_HEADER_SIZE + connector_len;
    if data.len() < connector_end {
        return Err(BeeError::Truncated("cached connector"));
    }

    let connector = decode_connector(&decrypt_block(&data[DISK_HEADER_SIZE..connector_end], secret)?)?;
    if entries(&connector)?.is_empty() {
        return Err(BeeError::NoSections);
    }

    let idx = entry_index(&connector, platform).ok_or(BeeError::NoSections)?;
    let entry = entries(&connector)?[idx].clone();
    let expected_len = end_byte(&entry)?;
    if expected_len <= 0 {
        return Err(BeeError::SectionOutOfRange);
    }
    let rest = &data[connector_end..];
    if rest.len() as i64 != expected_len {
        return Err(BeeError::SectionOutOfRange);
    }
    Ok(ParsedBee {
        connector,
        sections: vec![(entry, rest.to_vec())],
        selected: Some(0),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const PW: &[u8] = b"correct horse battery staple";

    fn secret() -> Secret {
        Secret::new("bee-password", PW)
    }

    #[test]
    fn grant_roundtrip() {
        let salt = [7u8; SALT_SIZE];
        let key = [9u8; KEY_SIZE];
        let token = build_grant(&[(salt, key)]).expect("build");
        let parsed = parse_grant(&token).expect("parse");
        assert_eq!(parsed.len(), 1);
        assert_eq!(parsed[0].0, salt);
        assert_eq!(parsed[0].1, key);
    }

    #[test]
    fn grant_rejects_malformed() {
        assert!(parse_grant("nope").is_err());
        // count が 0
        let blob = B64.encode([0u8, 0u8]);
        assert!(parse_grant(&format!("{KEY_GRANT_PREFIX_STR}{blob}")).is_err());
    }

    #[test]
    fn encrypt_decrypt_roundtrip() {
        let salt = [1u8; SALT_SIZE];
        let iv = [2u8; IV_SIZE];
        let secret = secret();
        let block = encrypt_block(b"hello bee", &secret, &salt, &iv).expect("encrypt");
        // salt + IV を除いた暗号文が 16 バイト境界に乗っていること
        assert_eq!((block.len() - SALT_SIZE - IV_SIZE) % AES_BLOCK, 0);
        let plain = decrypt_block(&block, &secret).expect("decrypt");
        assert_eq!(plain, b"hello bee");
    }

    #[test]
    fn chunked_matches_whole() {
        let salt = [3u8; SALT_SIZE];
        let iv = [4u8; IV_SIZE];
        let secret = secret();
        let payload: Vec<u8> = (0..1000u32).map(|i| (i % 251) as u8).collect();
        let block = encrypt_block(&payload, &secret, &salt, &iv).expect("encrypt");
        let whole = decrypt_block(&block, &secret).expect("decrypt");
        for chunks in [1usize, 2, 3, 5, 7] {
            let got = decrypt_block_chunked(&block, &secret, chunks).expect("chunked");
            assert_eq!(got, whole, "chunks={chunks}");
        }
    }

    #[test]
    fn bad_padding_is_rejected() {
        let salt = [5u8; SALT_SIZE];
        let iv = [6u8; IV_SIZE];
        let secret = secret();
        let mut block = encrypt_block(b"padding", &secret, &salt, &iv).expect("encrypt");
        let last = block.len() - 1;
        block[last] ^= 0xFF;
        assert!(decrypt_block(&block, &secret).is_err());
    }

    #[test]
    fn crc_is_checked_when_declared() {
        let plain = b"bundle-bytes";
        let entry = json!({ "AssetBundleCRC": crc32fast::hash(plain) });
        assert!(verify_asset_bundle_crc(&entry, plain).is_ok());

        let bad = json!({ "AssetBundleCRC": crc32fast::hash(plain).wrapping_add(1) });
        assert_eq!(
            verify_asset_bundle_crc(&bad, plain).unwrap_err().class(),
            "integrity_failed"
        );

        // 宣言なし（0）は検証しない
        let none = json!({ "AssetBundleCRC": 0 });
        assert!(verify_asset_bundle_crc(&none, plain).is_ok());
    }

    #[test]
    fn graphics_state_payload_is_sliced_and_decrypted_independently() {
        let secret = secret();
        let bundle_block =
            encrypt_block(b"BUNDLE", &secret, &[11u8; SALT_SIZE], &[12u8; IV_SIZE])
                .expect("encrypt bundle");
        let sidecar_block =
            encrypt_block(b"SIDECAR", &secret, &[13u8; SALT_SIZE], &[14u8; IV_SIZE])
                .expect("encrypt sidecar");
        let mut section = bundle_block.clone();
        section.extend_from_slice(&sidecar_block);

        let entry = json!({
            "GraphicsStatePayloads": [{
                "GraphicsAPI": "Vulkan",
                "RuntimePlatform": "StandaloneWindows64",
                "QualityLevelName": "High",
                "Offset": bundle_block.len(),
                "Length": sidecar_block.len(),
                "VariantCount": 2,
            }],
        });

        // 選択規則: API とプラットフォームは大小無視、品質名は区別する。
        let payload = select_graphics_state_payload(
            &entry, "vulkan", "standalonewindows64", "High",
        )
        .expect("payload selected");
        assert_eq!(
            decrypt_graphics_state(payload, &section, &secret).expect("decrypt sidecar"),
            b"SIDECAR"
        );
        assert!(select_graphics_state_payload(&entry, "Direct3D11", "StandaloneWindows64", "High")
            .is_none());
        assert!(select_graphics_state_payload(&entry, "Vulkan", "StandaloneWindows64", "high")
            .is_none());

        // 範囲が Section を超える宣言は失敗する。
        let out_of_range = json!({ "Offset": section.len(), "Length": 16 });
        assert!(decrypt_graphics_state(&out_of_range, &section, &secret).is_err());
    }
}
