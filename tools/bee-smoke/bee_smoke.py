"""実 BEE ファイルに対する疎通確認（**秘密情報を扱う唯一のツール**）.

このスクリプトは「実在する BEE が本実装の想定どおりの形式か」を**最小限**確認する。
モデルの内容（アセット）は一切取り出さない。

## 取り扱い規則（厳守）

1. **URL とパスワードは環境変数からのみ受け取る。** CLI 引数では受け付けない
   （シェル履歴・プロセス一覧・CI ログへの露出を避けるため）。
2. **ファイルにもログにも書かない。** 出力する URL は `scheme://host/<hash8>` に丸める。
3. **ディスクへ何も書かない。** 一時ファイルも作らない（復号結果を含む）。
4. **Section（アセット本体）は取得も復号もしない。** このスクリプトにそのコードは存在しない。
5. パスワードは使用後に `bytearray` をゼロ埋めして破棄する。

## レベル

- `header`（既定）: 先頭 8 バイトのみ取得し、Connector 長が妥当かを検証する。
  Range 要求が効くこと（206 が返ること）も確認する。**内容には一切触れない。**
- `connector`（明示指定時のみ）: Connector（メタデータ）を復号し、
  バージョン・Section 数・プラットフォーム名・作者/ライセンスの**有無**だけを表示する。
  アセットの内容は表示しない・保存しない。

## 終了コード

- 0: 成功、または環境変数が無くスキップ（**CI では「未実行」と明示する**）
- 1: 検証失敗
- 2: 使い方の誤り（引数で秘密を渡そうとした等）
"""

from __future__ import annotations

import argparse
import hashlib
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

URL_ENV = "BASISMC_BEE_TEST_URL"
PASSWORD_ENV = "BASISMC_BEE_TEST_PASSWORD"

MAX_CONNECTOR_BYTES = 64 * 1024 * 1024
REMOTE_HEADER_SIZE = 8


# ---------------------------------------------------------------------------
# 秘密情報の取り扱い
# ---------------------------------------------------------------------------

def redact_url(url: str) -> str:
    """URL を `scheme://host/<hash8>` に丸める。パス・クエリは出さない。"""
    try:
        p = urllib.parse.urlsplit(url)
        digest = hashlib.sha256(url.encode("utf-8")).hexdigest()[:8]
        return f"{p.scheme}://{p.hostname or '?'}/<{digest}>"
    except Exception:
        return "<unprintable-url>"


def load_secrets() -> tuple[str, bytearray] | None:
    url = os.environ.get(URL_ENV, "").strip()
    pw = os.environ.get(PASSWORD_ENV, "")
    if not url or not pw:
        return None
    # bytearray にして、使用後にゼロ埋めできるようにする
    return url, bytearray(pw.encode("utf-8"))


def wipe(buf: bytearray) -> None:
    for i in range(len(buf)):
        buf[i] = 0
    buf.clear()


# ---------------------------------------------------------------------------
# 取得（Range のみ）
# ---------------------------------------------------------------------------

def fetch_range(url: str, start: int, end_inclusive: int, timeout: int = 30) -> bytes:
    """`bytes=start-end` で取得する。206 以外は失敗として扱う（Basis と同じ方針）。"""
    req = urllib.request.Request(url, method="GET")
    req.add_header("Range", f"bytes={start}-{end_inclusive}")
    req.add_header("User-Agent", "basismc-bee-smoke/0")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            if resp.status != 206:
                raise RuntimeError(
                    f"ホストが Range 要求に 206 で応答しませんでした（status={resp.status}）。"
                    " このホストは BEE 配信に使えません。"
                )
            return resp.read()
    except urllib.error.HTTPError as exc:
        raise RuntimeError(f"HTTP {exc.code}") from None


# ---------------------------------------------------------------------------
# 検証
# ---------------------------------------------------------------------------

def check_header(url: str) -> dict:
    head = fetch_range(url, 0, REMOTE_HEADER_SIZE - 1)
    if len(head) != REMOTE_HEADER_SIZE:
        raise RuntimeError(f"ヘッダ長が {len(head)} バイト（期待 {REMOTE_HEADER_SIZE}）")
    conn_len = int.from_bytes(head, "little", signed=True)
    if conn_len <= 0:
        raise RuntimeError(f"Connector 長が不正: {conn_len}")
    if conn_len > MAX_CONNECTOR_BYTES:
        raise RuntimeError(f"Connector 長が上限超過: {conn_len}")
    return {"connector_length": conn_len}


def check_connector(url: str, password: bytearray, conn_len: int) -> dict:
    """Connector のみ復号し、**メタデータの存在だけ**を報告する。

    アセット本体（Section）は取得しない。
    """
    sys.path.insert(0, str(os.path.join(os.path.dirname(__file__), "..", "bee-ref")))
    import bee_ref  # 遅延 import（header レベルのみなら不要）

    block = fetch_range(url, REMOTE_HEADER_SIZE, REMOTE_HEADER_SIZE + conn_len - 1)
    if len(block) != conn_len:
        raise RuntimeError(f"Connector 長が一致しません（{len(block)} != {conn_len}）")

    pw_text = password.decode("utf-8")
    try:
        raw = bee_ref.decrypt_block(block, pw_text)
    finally:
        del pw_text
    connector = bee_ref.decode_connector(raw)

    entries = connector.get("BasisBundleGenerated") or []
    desc = connector.get("BasisBundleDescription") or {}
    authorship = desc.get("Authorship") or {}
    meta = connector.get("MetaData") or {}

    return {
        "unique_version": connector.get("UniqueVersion"),
        "section_count": len(entries),
        "platforms": [e.get("Platform") for e in entries],
        "asset_modes": sorted({e.get("AssetMode") for e in entries}),
        "content_kind": meta.get("ContentKind"),
        "has_authorship": bool(authorship.get("Author") or authorship.get("License")),
        "has_thumbnail": bool(connector.get("ImageBase64")),
        "total_encrypted_section_bytes": sum(int(e.get("EndByte") or 0) for e in entries),
        "declares_minecraft_section": any(e.get("Platform") == "Minecraft" for e in entries),
    }


# ---------------------------------------------------------------------------

def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser(description="実 BEE の疎通確認（秘密は環境変数のみ）")
    ap.add_argument("--level", choices=("header", "connector"), default="header")
    ap.add_argument("--verbose", action="store_true")
    # 誤って CLI で秘密を渡そうとした場合に明示的に拒否する
    ap.add_argument("--url", help=argparse.SUPPRESS)
    ap.add_argument("--password", help=argparse.SUPPRESS)
    args = ap.parse_args(argv)

    if args.url or args.password:
        print("エラー: URL とパスワードは CLI で渡さないでください。"
              f" 環境変数 {URL_ENV} / {PASSWORD_ENV} を使用してください。", file=sys.stderr)
        return 2

    secrets = load_secrets()
    if secrets is None:
        print(f"スキップ: {URL_ENV} と {PASSWORD_ENV} が設定されていません。")
        print("（これは成功ではなく **未実行** です。§14.7 に従い、成功として扱いません）")
        return 0

    url, password = secrets
    shown = redact_url(url)
    print(f"対象: {shown}")
    print(f"レベル: {args.level}")

    try:
        info = check_header(url)
        print(f"  [OK] ヘッダ 8 バイト / Connector 長 = {info['connector_length']:,} バイト")
        print("  [OK] Range 要求に 206 で応答（BEE 配信に適格）")

        if args.level == "connector":
            meta = check_connector(url, password, info["connector_length"])
            print(f"  [OK] Connector 復号成功（AES-256-CBC / PBKDF2-SHA1 10,000）")
            print(f"       UniqueVersion : {meta['unique_version']}")
            print(f"       Section 数    : {meta['section_count']}")
            print(f"       Platform      : {', '.join(map(str, meta['platforms']))}")
            print(f"       AssetMode     : {', '.join(map(str, meta['asset_modes']))}")
            print(f"       ContentKind   : {meta['content_kind']}")
            print(f"       作者/ライセンス記載: {'あり' if meta['has_authorship'] else 'なし'}")
            print(f"       Minecraft Section: "
                  f"{'あり' if meta['declares_minecraft_section'] else 'なし（Generic へフォールバック）'}")
            print("  ※ Section（アセット本体）は取得も復号もしていません。")
    except Exception as exc:
        print(f"  [FAIL] {exc}", file=sys.stderr)
        return 1
    finally:
        wipe(password)

    print("完了")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
