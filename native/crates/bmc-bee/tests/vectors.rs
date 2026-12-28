//! テストベクタに対する適合試験。
//!
//! `tests/vectors/expected/*.json` を読み、`bmc-bee` の挙動が期待値と一致することを検証する。
//! 参照実装 `tools/bee-ref/bee_ref.py` と同じ結果になることが目的。
//!
//! **限界**: これらのベクタは自作であり、Basis 実装との一致は保証しない
//! （証跡レベル E2。`tests/vectors/README.md` を参照）。

use std::collections::BTreeSet;
use std::fs;
use std::path::{Path, PathBuf};

use bmc_bee as bee;
use bmc_core::{BeeError, Secret, PUBLIC_ERROR_MESSAGE};
use serde_json::Value;

const PASSWORD: &str = "correct horse battery staple";

fn vectors_dir() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../tests/vectors")
}

fn load(name: &str) -> (Vec<u8>, Value) {
    let dir = vectors_dir();
    let data = fs::read(dir.join(format!("{name}.bee")))
        .unwrap_or_else(|e| panic!("ベクタ {name}.bee を読めません: {e}"));
    let raw = fs::read_to_string(dir.join("expected").join(format!("{name}.json")))
        .unwrap_or_else(|e| panic!("期待値 {name}.json を読めません: {e}"));
    let expected: Value = serde_json::from_str(&raw)
        .unwrap_or_else(|e| panic!("期待値 {name}.json が JSON として不正: {e}"));
    (data, expected)
}

fn secret_for(expected: &Value) -> Secret {
    let pw = expected
        .get("password")
        .and_then(|v| v.as_str())
        .unwrap_or(PASSWORD);
    Secret::new("bee-password", pw)
}

fn s<'a>(expected: &'a Value, key: &str) -> &'a str {
    expected
        .get(key)
        .and_then(|v| v.as_str())
        .unwrap_or_else(|| panic!("期待値に {key} がありません"))
}

/// 全ベクタ名（expected/*.json から列挙）。
fn all_vectors() -> Vec<String> {
    let dir = vectors_dir().join("expected");
    let mut names: Vec<String> = fs::read_dir(&dir)
        .unwrap_or_else(|e| panic!("{} を読めません: {e}", dir.display()))
        .filter_map(|e| e.ok())
        .map(|e| e.path())
        .filter(|p| p.extension().map(|x| x == "json").unwrap_or(false))
        .map(|p| p.file_stem().unwrap().to_string_lossy().to_string())
        .collect();
    names.sort();
    assert!(!names.is_empty(), "ベクタが 1 つもありません");
    names
}

fn assert_parse_error(name: &str, expected: &Value, err: &BeeError) {
    let want_class = s(expected, "reason_class");
    assert_eq!(
        err.class(),
        want_class,
        "[{name}] reason_class が一致しません (internal: {err})"
    );

    if let Some(want_msg) = expected.get("public_message").and_then(|v| v.as_str()) {
        assert_eq!(
            err.public_message(),
            want_msg,
            "[{name}] 公開メッセージが一致しません"
        );
    }
    // パディングオラクル対策: 例外なく同一の文言でなければならない
    assert_eq!(
        err.public_message(),
        PUBLIC_ERROR_MESSAGE,
        "[{name}] 公開メッセージは全ケースで同一でなければならない"
    );
    // 秘密が混ざっていないこと（多重防御）
    assert!(
        !format!("{err:?}").contains("horse battery staple"),
        "[{name}] エラーの Debug 出力にパスワードが含まれています"
    );
}

#[test]
fn vectors_match_expected() {
    for name in all_vectors() {
        let (data, expected) = load(&name);
        let secret = secret_for(&expected);
        let outcome = s(&expected, "outcome");
        let platform = expected
            .get("platform")
            .and_then(|v| v.as_str())
            .unwrap_or("Minecraft");
        let stage = expected
            .get("stage")
            .and_then(|v| v.as_str())
            .unwrap_or("parse");

        match (outcome, stage) {
            ("ok", _) => verify_ok(&name, &data, &secret, &expected, platform),
            ("error", "parse") => {
                let err = bee::parse_bee(&data, &secret, platform)
                    .err()
                    .unwrap_or_else(|| panic!("[{name}] 失敗するはずが成功しました"));
                assert_parse_error(&name, &expected, &err);
            }
            ("error", "section_decrypt") => {
                // Connector は読めるが、Section の復号で失敗するケース
                let parsed = bee::parse_bee(&data, &secret, platform)
                    .unwrap_or_else(|e| panic!("[{name}] parse は成功するはず: {e}"));
                let idx = bee::entry_index(&parsed.connector, platform)
                    .unwrap_or_else(|| panic!("[{name}] platform が見つかりません"));
                let (entry, encrypted) = &parsed.sections[idx];
                let err = bee::decrypt_section(entry, encrypted, &secret)
                    .err()
                    .unwrap_or_else(|| panic!("[{name}] Section 復号は失敗するはず"));
                assert_parse_error(&name, &expected, &err);
            }
            other => panic!("[{name}] 未対応の期待値: {other:?}"),
        }
    }
}

fn verify_ok(name: &str, data: &[u8], secret: &Secret, expected: &Value, platform: &str) {
    let parsed = bee::parse_bee(data, secret, platform)
        .unwrap_or_else(|e| panic!("[{name}] parse に失敗: {e}"));

    // Connector の基本フィールド
    assert_eq!(
        parsed.connector.get("UniqueVersion").and_then(|v| v.as_str()),
        Some(s(expected, "unique_version")),
        "[{name}] UniqueVersion"
    );
    let entries = parsed
        .connector
        .get("BasisBundleGenerated")
        .and_then(|v| v.as_array())
        .expect("BasisBundleGenerated");
    assert_eq!(
        entries.len() as u64,
        expected.get("section_count").and_then(|v| v.as_u64()).unwrap(),
        "[{name}] Section 数"
    );

    // Platform 選択
    let idx = bee::entry_index(&parsed.connector, platform)
        .unwrap_or_else(|| panic!("[{name}] platform {platform} が選択されません"));
    let entry = &parsed.sections[idx].0;
    assert_eq!(
        entry.get("Platform").and_then(|v| v.as_str()),
        Some(s(expected, "selected_platform")),
        "[{name}] 選択された Platform"
    );

    // 平文
    let plain = bee::decrypt_section(entry, &parsed.sections[idx].1, secret)
        .unwrap_or_else(|e| panic!("[{name}] Section 復号に失敗: {e}"));
    assert_eq!(
        String::from_utf8_lossy(&plain),
        s(expected, "payload_utf8"),
        "[{name}] 平文が一致しません"
    );

    // 整合性（宣言がある場合のみ）
    bee::verify_asset_bundle_crc(entry, &plain)
        .unwrap_or_else(|e| panic!("[{name}] CRC 検証に失敗: {e}"));

    // 並列復号の等価性（Basis と同じ方式）。
    // AssetBundle 部分は暗号化側で切り出してから復号するため、chunked も同じ部分に適用する。
    let encrypted_section = &parsed.sections[idx].1;
    let encrypted_part: &[u8] = if let Some(end) = expected
        .get("asset_bundle_end_byte")
        .and_then(|v| v.as_u64())
    {
        &encrypted_section[..end as usize]
    } else {
        encrypted_section.as_slice()
    };
    for chunks in [1usize, 2, 3, 4, 7] {
        let got = bee::decrypt_block_chunked(encrypted_part, secret, chunks)
            .unwrap_or_else(|e| panic!("[{name}] chunked({chunks}) 失敗: {e}"));
        assert_eq!(
            got, plain,
            "[{name}] chunked({chunks}) が全体復号と一致しません"
        );
    }

    // グラフィックス状態ペイロード（独立暗号化サイドカー）
    if let Some(gp) = expected.get("graphics_state_payload") {
        let payload = bee::select_graphics_state_payload(
            entry,
            s(gp, "graphics_api"),
            s(gp, "runtime_platform"),
            s(gp, "quality_level_name"),
        )
        .unwrap_or_else(|| panic!("[{name}] グラフィックス状態ペイロードが選択されません"));
        // Offset は暗号化 AssetBundle ブロックの直後でなければならない。
        assert_eq!(
            payload.get("Offset").and_then(|v| v.as_u64()),
            entry.get("AssetBundleEndByte").and_then(|v| v.as_u64()),
            "[{name}] グラフィックス状態ペイロードの Offset"
        );
        let gp_plain = bee::decrypt_graphics_state(payload, encrypted_section, secret)
            .unwrap_or_else(|e| panic!("[{name}] ペイロード復号に失敗: {e}"));
        assert_eq!(
            String::from_utf8_lossy(&gp_plain),
            s(gp, "payload_utf8"),
            "[{name}] グラフィックス状態ペイロードの平文"
        );
        assert!(
            bee::select_graphics_state_payload(
                entry,
                "Direct3D11",
                s(gp, "runtime_platform"),
                s(gp, "quality_level_name"),
            )
            .is_none(),
            "[{name}] 一致しない API では選択されないこと"
        );
    }

    // Generic へのフォールバック
    if let Some(probe) = expected.get("fallback_probe") {
        let probe_platform = s(probe, "platform");
        let fb_idx = bee::entry_index(&parsed.connector, probe_platform)
            .unwrap_or_else(|| panic!("[{name}] フォールバック先が見つかりません"));
        assert_eq!(
            parsed.sections[fb_idx].0.get("Platform").and_then(|v| v.as_str()),
            Some(s(probe, "selected_platform")),
            "[{name}] Generic フォールバック"
        );
        let fb_plain = bee::decrypt_section(
            &parsed.sections[fb_idx].0,
            &parsed.sections[fb_idx].1,
            secret,
        )
        .expect("fallback decrypt");
        assert_eq!(
            String::from_utf8_lossy(&fb_plain),
            s(probe, "payload_utf8"),
            "[{name}] フォールバックの平文"
        );
    }

    // ディスクキャッシュ形式の往復
    let connector_len = {
        let mut buf = [0u8; bee::REMOTE_HEADER_SIZE];
        buf.copy_from_slice(&data[..bee::REMOTE_HEADER_SIZE]);
        i64::from_le_bytes(buf) as usize
    };
    let ranges = bee::section_ranges(&parsed.connector, connector_len).expect("ranges");
    let (start, end) = ranges[idx];
    let disk = bee::to_disk_format(data, connector_len, start, end).expect("to_disk_format");
    let reparsed = bee::parse_disk_format(&disk, secret, platform).expect("parse_disk_format");
    assert_eq!(
        reparsed.sections[0].1, parsed.sections[idx].1,
        "[{name}] ディスク形式の往復で Section が変わりました"
    );

    // 鍵グラントでパスワード無しに復号できること
    if let Some(token) = expected.get("grant_token").and_then(|v| v.as_str()) {
        let grant_secret = Secret::new("bee-grant", token);
        let via_grant = bee::parse_bee(data, &grant_secret, platform)
            .unwrap_or_else(|e| panic!("[{name}] グラントで parse できない: {e}"));
        let g_idx = bee::entry_index(&via_grant.connector, platform).expect("grant entry");
        let g_plain =
            bee::decrypt_section(&via_grant.sections[g_idx].0, &via_grant.sections[g_idx].1, &grant_secret)
                .unwrap_or_else(|e| panic!("[{name}] グラントで復号できない: {e}"));
        assert_eq!(
            String::from_utf8_lossy(&g_plain),
            s(expected, "payload_utf8"),
            "[{name}] グラント経由の平文"
        );
    }
}

/// 失敗の公開メッセージが全ネガティブベクタで同一であること（パディングオラクル対策）。
#[test]
fn public_error_message_is_uniform() {
    let mut seen: BTreeSet<&'static str> = BTreeSet::new();
    for name in all_vectors() {
        let (data, expected) = load(&name);
        if s(&expected, "outcome") != "error" {
            continue;
        }
        let secret = secret_for(&expected);
        let platform = expected
            .get("platform")
            .and_then(|v| v.as_str())
            .unwrap_or("Minecraft");
        let stage = expected
            .get("stage")
            .and_then(|v| v.as_str())
            .unwrap_or("parse");

        let err = match bee::parse_bee(&data, &secret, platform) {
            Err(e) => e,
            Ok(parsed) => {
                if stage == "section_decrypt" {
                    let idx = bee::entry_index(&parsed.connector, platform).expect("entry");
                    match bee::decrypt_section(
                        &parsed.sections[idx].0,
                        &parsed.sections[idx].1,
                        &secret,
                    ) {
                        Err(e) => e,
                        Ok(_) => continue,
                    }
                } else {
                    continue;
                }
            }
        };
        seen.insert(err.public_message());
    }
    assert_eq!(
        seen.len(),
        1,
        "公開メッセージが複数種類あります: {seen:?}"
    );
    assert!(seen.contains(PUBLIC_ERROR_MESSAGE));
}

/// ディスクキャッシュは自己記述でないこと（別プラットフォームを指定すると失敗する）。
#[test]
fn disk_cache_requires_correct_platform() {
    let (data, expected) = load("multi-platform");
    let secret = secret_for(&expected);
    let connector_len = {
        let mut buf = [0u8; bee::REMOTE_HEADER_SIZE];
        buf.copy_from_slice(&data[..bee::REMOTE_HEADER_SIZE]);
        i64::from_le_bytes(buf) as usize
    };
    let parsed = bee::parse_bee(&data, &secret, "Minecraft").expect("parse");
    let idx = bee::entry_index(&parsed.connector, "Minecraft").expect("entry");
    let (start, end) = bee::section_ranges(&parsed.connector, connector_len).expect("ranges")[idx];
    let disk = bee::to_disk_format(&data, connector_len, start, end).expect("disk");

    assert!(bee::parse_disk_format(&disk, &secret, "Minecraft").is_ok());
    // Generic を要求すると、長さが合わずに失敗する（自己記述でない証拠）
    assert!(bee::parse_disk_format(&disk, &secret, "StandaloneWindows64").is_err());
}
