"""BEE テストベクタの検証.

`gen_vectors.py` が書き出したベクタを読み直し、期待値と照合する。

検証内容:
  1. ポジティブベクタ: 指定プラットフォームの Section が選ばれ、平文が一致する
  2. Generic へのフォールバック（§3.3）
  3. ネガティブベクタ: 期待どおりの**分類**で失敗する
  4. **パディングオラクル防御**: 失敗時の公開メッセージが全ケースで同一である
  5. **並列復号の等価性**: 16 バイト境界分割復号が全体復号と一致する
  6. **ディスクキャッシュ形式**の往復
  7. **鍵グラント**でパスワード無しに復号できる

終了コード 0 = 全件成功。
"""

from __future__ import annotations

import json
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import bee_ref as bee  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parents[2]
VEC = ROOT / "tests" / "vectors"

PASSWORD = "correct horse battery staple"
PUBLIC_ERROR = "破損または非対応の BEE です。"

_failures: list[str] = []
_checks = 0


def check(cond: bool, label: str, detail: str = "") -> None:
    global _checks
    _checks += 1
    if not cond:
        _failures.append(f"{label}: {detail}" if detail else label)


def classify(exc: bee.BeeError) -> str:
    """内部メッセージを検証用の分類に落とす（外部へは出さない）。"""
    m = exc.internal
    if "Connector 長が不正" in m or "Connector 長が上限超過" in m:
        return "connector_length_invalid"
    if "切り詰め" in m or "短い" in m:
        return "truncated"
    if "範囲外" in m or "超えている" in m:
        return "section_out_of_range"
    if "パディング不正" in m or "暗号文長" in m or "JSON が不正" in m or "Value" in m:
        return "decrypt_failed"
    if "Section が 1 つも無い" in m:
        return "no_sections"
    return "other:" + m


def public_message(exc: bee.BeeError) -> str:
    return exc.public


def load(name: str) -> tuple[bytes, dict]:
    data = (VEC / f"{name}.bee").read_bytes()
    expected = json.loads((VEC / "expected" / f"{name}.json").read_text(encoding="utf-8"))
    return data, expected


# ---------------------------------------------------------------------------

def verify_positive(name: str) -> None:
    data, exp = load(name)
    password = exp.get("password", PASSWORD)

    try:
        parsed = bee.parse_bee(data, password, exp["platform"])
    except bee.BeeError as exc:
        check(False, f"{name}: parse", f"unexpected BeeError: {exc.internal}")
        return

    # Connector の基本フィールド
    check(parsed.connector.get("UniqueVersion") == exp["unique_version"],
          f"{name}: UniqueVersion", str(parsed.connector.get("UniqueVersion")))
    check(len(parsed.connector["BasisBundleGenerated"]) == exp["section_count"],
          f"{name}: section count", str(len(parsed.connector["BasisBundleGenerated"])))

    # 選択された Section
    entry = bee.select_section(parsed.connector, exp["platform"])
    check(entry is not None, f"{name}: select_section")
    if entry is None:
        return
    check(entry["Platform"] == exp["selected_platform"],
          f"{name}: selected platform", entry["Platform"])

    # 平文
    ranges = bee.section_ranges(parsed.connector, len(json.dumps(
        {"Value": parsed.connector}, separators=(",", ":")).encode()))
    # ↑ 長さは使わない（実データから引く）
    idx = parsed.connector["BasisBundleGenerated"].index(entry)
    encrypted = parsed.sections[idx][1]
    plain = bee.decrypt_section(entry, encrypted, password)
    check(plain.decode("utf-8", "replace") == exp["payload_utf8"],
          f"{name}: payload", plain[:40].hex())

    # 並列復号の等価性（§2.1）。
    # AssetBundleEndByte は暗号化側の長さなので、先に切り出してから復号・比較する。
    part = encrypted
    if entry.get("AssetBundleEndByte"):
        part = encrypted[: entry["AssetBundleEndByte"]]
    full = bee.decrypt_block(part, password)
    check(full == plain, f"{name}: decrypt_section equals block decrypt")
    for chunks in (1, 2, 3, 4, 7):
        if (len(part) - bee.SALT_SIZE - bee.IV_SIZE) // bee.AES_BLOCK < chunks:
            continue
        got = bee.decrypt_block_chunked(part, password, chunks)
        check(got == full, f"{name}: chunked decrypt (n={chunks})")

    # グラフィックス状態ペイロード（独立暗号化サイドカー）
    gp_exp = exp.get("graphics_state_payload")
    if gp_exp:
        payload = bee.select_graphics_state_payload(
            entry, gp_exp["graphics_api"], gp_exp["runtime_platform"],
            gp_exp["quality_level_name"])
        check(payload is not None, f"{name}: graphics state payload selected")
        if payload is not None:
            # Offset は暗号化 AssetBundle ブロックの直後でなければならない。
            check(payload["Offset"] == entry["AssetBundleEndByte"],
                  f"{name}: graphics state offset", str(payload["Offset"]))
            gp_plain = bee.decrypt_graphics_state(payload, encrypted, password)
            check(gp_plain.decode("utf-8", "replace") == gp_exp["payload_utf8"],
                  f"{name}: graphics state payload", gp_plain[:40].hex())
        check(bee.select_graphics_state_payload(
            entry, "Direct3D11", gp_exp["runtime_platform"], gp_exp["quality_level_name"]) is None,
            f"{name}: graphics state api mismatch")

    # フォールバック（§3.3）
    probe = exp.get("fallback_probe")
    if probe:
        e = bee.select_section(parsed.connector, probe["platform"])
        check(e is not None and e["Platform"] == probe["selected_platform"],
              f"{name}: generic fallback", str(e and e["Platform"]))
        if e:
            i = parsed.connector["BasisBundleGenerated"].index(e)
            p = bee.decrypt_section(e, parsed.sections[i][1], password)
            check(p.decode() == probe["payload_utf8"], f"{name}: fallback payload")

    # ディスクキャッシュ形式の往復（§1.1）
    conn_len = int.from_bytes(data[:8], "little")
    start, end = bee.section_ranges(parsed.connector, conn_len)[idx]
    disk = bee.to_disk_format(data, conn_len, start, end)
    check(disk[:4] == conn_len.to_bytes(4, "little"), f"{name}: disk header is Int32")
    reparsed = bee.parse_disk_format(disk, password, exp["selected_platform"])
    check(reparsed.connector["UniqueVersion"] == exp["unique_version"],
          f"{name}: disk roundtrip")
    check(reparsed.sections[0][1] == encrypted, f"{name}: disk roundtrip payload")
    # キャッシュは自己記述でない: 別プラットフォームを指定すると失敗するはず
    if exp["section_count"] > 1:
        other = "StandaloneWindows64" if exp["selected_platform"] != "StandaloneWindows64" else "Minecraft"
        got_err = False
        try:
            bee.parse_disk_format(disk, password, other)
        except bee.BeeError:
            got_err = True
        check(got_err, f"{name}: disk cache requires correct platform")

    # 鍵グラント（§2.2）
    token = exp.get("grant_token")
    if token:
        p = bee.parse_bee(data, token, exp["platform"])
        i = [k for k, e in enumerate(p.connector["BasisBundleGenerated"])
             if e["Platform"] == exp["selected_platform"]][0]
        plain_grant = bee.decrypt_section(p.connector["BasisBundleGenerated"][i],
                                          p.sections[i][1], token)
        check(plain_grant.decode() == exp["payload_utf8"], f"{name}: decrypt via grant")
        if exp.get("password_equivalent"):
            check(token.startswith(bee.KEY_GRANT_PREFIX), f"{name}: grant prefix")
            check(len(bee.parse_grant(token)) >= 1, f"{name}: grant parse")


def verify_negative(name: str) -> None:
    data, exp = load(name)
    password = exp.get("password", PASSWORD)
    stage = exp.get("stage", "parse")
    try:
        parsed = bee.parse_bee(data, password, exp.get("platform", "Minecraft"))
        if stage == "section_decrypt":
            entry = bee.select_section(parsed.connector, exp["platform"])
            idx = parsed.connector["BasisBundleGenerated"].index(entry)
            bee.decrypt_section(entry, parsed.sections[idx][1], password)
        else:
            check(False, f"{name}: expected failure at {stage}", "parse succeeded")
            return
    except bee.BeeError as exc:
        got = classify(exc)
        check(got == exp["reason_class"], f"{name}: reason_class", f"{got} != {exp['reason_class']}")
        check(public_message(exc) == exp["public_message"], f"{name}: public message",
              public_message(exc))
        return
    check(False, f"{name}: expected failure", "parsed successfully")


def verify_padding_oracle() -> None:
    """失敗の公開メッセージが全ケースで同一であること（§2.1）."""
    seen = set()
    for p in sorted((VEC / "expected").glob("*.json")):
        exp = json.loads(p.read_text(encoding="utf-8"))
        if exp.get("outcome") != "error":
            continue
        data = (VEC / f"{p.stem}.bee").read_bytes()
        try:
            parsed = bee.parse_bee(data, exp.get("password", PASSWORD),
                                   exp.get("platform", "Minecraft"))
            if exp.get("stage") == "section_decrypt":
                entry = bee.select_section(parsed.connector, exp["platform"])
                idx = parsed.connector["BasisBundleGenerated"].index(entry)
                bee.decrypt_section(entry, parsed.sections[idx][1],
                                    exp.get("password", PASSWORD))
        except bee.BeeError as exc:
            seen.add(public_message(exc))
    check(seen == {PUBLIC_ERROR}, "padding oracle: uniform public message", str(seen))


def main() -> int:
    if not VEC.exists():
        print("no vectors; run gen_vectors.py first", file=sys.stderr)
        return 2

    positives = ["minimal", "multi-platform", "keygrant", "assetbundle-endbyte"]
    negatives = ["bad-header-zero", "bad-header-huge", "truncated",
                 "bad-section-length", "bad-padding", "bad-section-padding",
                 "wrong-password"]

    for n in positives:
        verify_positive(n)
    for n in negatives:
        verify_negative(n)
    verify_padding_oracle()

    print(f"checks: {_checks}, failures: {len(_failures)}")
    for f in _failures:
        print("  FAIL", f)
    return 0 if not _failures else 1


if __name__ == "__main__":
    sys.exit(main())
