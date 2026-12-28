"""BEE リファレンス実装（Python）.

`docs/reference/bee-format.md` の仕様を、そのままコードに落としたもの。
目的は 3 つ:

1. **BEE テストベクタの生成**（Rust 実装の正解データ）
2. **Rust 実装の移植基準**（アルゴリズムの曖昧さを残さない）
3. **CI での相互検証**（Rust が無い環境でも BEE の検証ができる）

参照実装であり、製品コードではない。性能は考慮しない。

仕様の根拠（BasisVR/Basis@developer）:
  Basis/Packages/com.basis.bundlemanagement/BasisBeeConstants.cs        ... ヘッダ長・上限
  Basis/Packages/com.basis.bundlemanagement/BasisEncryptionWrapper.cs   ... AES/PBKDF2/グラント
  Basis/Packages/com.basis.bundlemanagement/BasisIOManagement.cs        ... Range/取得順序
  Basis/Packages/com.basis.sdk/Scripts/BasisBundleConnector.cs          ... Connector 構造
  Basis/Packages/com.basis.sdk/Scripts/BasisSerialization.cs            ... {"Value":{...}} 形式
"""

from __future__ import annotations

import base64
import hashlib
import json
import struct
from dataclasses import dataclass, field
from typing import Any, Iterable

from Crypto.Cipher import AES
from Crypto.Util.Padding import pad, unpad

# --- 定数（BasisBeeConstants.cs と一致させる） -----------------------------
REMOTE_HEADER_SIZE = 8          # Int64 LE: 暗号化 Connector の長さ
DISK_HEADER_SIZE = 4            # Int32 LE: ディスクキャッシュ形式
MAX_CONNECTOR_BYTES = 64 * 1024 * 1024
MAX_SECTION_BYTES = 4 * 1024 * 1024 * 1024

# --- 暗号パラメータ（BasisEncryptionWrapper.cs と一致させる） ---------------
SALT_SIZE = 16
IV_SIZE = 16
KEY_SIZE = 32                   # AES-256
PBKDF2_ITERATIONS = 10_000
AES_BLOCK = 16
GRANT_ENTRY = SALT_SIZE + KEY_SIZE

# --- 鍵グラント -------------------------------------------------------------
KEY_REQUEST_PREFIX = "\u0001basis-keyreq-v1:"
KEY_GRANT_PREFIX = "\u0001basis-keys-v1:"
MAX_GRANT_ENTRIES = 64

# --- エラー（外部へは種類を区別させない。§2.1 パディングオラクル対策） --------
class BeeError(Exception):
    """利用者に見せるメッセージは粗く、詳細は内部に留める。"""

    def __init__(self, internal: str, public: str = "破損または非対応の BEE です。"):
        super().__init__(internal)
        self.internal = internal
        self.public = public


# ============================================================================
# 鍵導出
# ============================================================================

def derive_key(password: str, salt: bytes) -> bytes:
    """PBKDF2-HMAC-SHA1(UTF-8 password, salt, 10000, 32).

    パスワードが鍵グラント形式なら PBKDF2 を行わず salt 対応の鍵を返す。
    `BasisEncryptionWrapper.DeriveKeyPbkdf2Sha1` と同じ分岐。
    """
    if password.startswith(KEY_GRANT_PREFIX):
        return grant_key_for(password, salt)
    if password.startswith(KEY_REQUEST_PREFIX):
        raise BeeError("鍵がまだ受信されていません", "このコンテンツの鍵を持っていません。")
    return hashlib.pbkdf2_hmac("sha1", password.encode("utf-8"), salt, PBKDF2_ITERATIONS, KEY_SIZE)


def build_grant(entries: Iterable[tuple[bytes, bytes]]) -> str:
    """(salt, key) の列から鍵グラントトークンを作る。

    形式: u16 LE count || count * (salt[16] || key[32])
    """
    items = list(entries)
    if not items or len(items) > MAX_GRANT_ENTRIES:
        raise ValueError("grant entry count out of range")
    blob = struct.pack("<H", len(items))
    for salt, key in items:
        if len(salt) != SALT_SIZE or len(key) != KEY_SIZE:
            raise ValueError("bad grant entry size")
        blob += salt + key
    return KEY_GRANT_PREFIX + base64.b64encode(blob).decode("ascii")


def parse_grant(token: str) -> list[tuple[bytes, bytes]]:
    if not token.startswith(KEY_GRANT_PREFIX):
        raise ValueError("not a grant token")
    blob = base64.b64decode(token[len(KEY_GRANT_PREFIX):])
    if len(blob) < 2:
        raise ValueError("grant too short")
    (count,) = struct.unpack_from("<H", blob, 0)
    if count == 0 or count > MAX_GRANT_ENTRIES or len(blob) != 2 + count * GRANT_ENTRY:
        raise ValueError("malformed grant")
    out = []
    for i in range(count):
        off = 2 + i * GRANT_ENTRY
        out.append((blob[off:off + SALT_SIZE], blob[off + SALT_SIZE:off + GRANT_ENTRY]))
    return out


def grant_key_for(token: str, salt: bytes) -> bytes:
    for s, k in parse_grant(token):
        if s == salt:
            return k
    raise BeeError("salt に対応する鍵がグラントに無い", "このコンテンツのこの部分の鍵を持っていません。")


# ============================================================================
# 暗号化ブロック  salt(16) || IV(16) || AES-256-CBC/PKCS7
# ============================================================================

def encrypt_block(plaintext: bytes, password: str, salt: bytes, iv: bytes) -> bytes:
    if len(salt) != SALT_SIZE or len(iv) != IV_SIZE:
        raise ValueError("bad salt/iv size")
    key = derive_key(password, salt)
    ct = AES.new(key, AES.MODE_CBC, iv).encrypt(pad(plaintext, AES_BLOCK))
    return salt + iv + ct


def decrypt_block(block: bytes, password: str) -> bytes:
    if len(block) < SALT_SIZE + IV_SIZE + AES_BLOCK:
        raise BeeError("暗号化ブロックが短すぎる")
    salt = block[:SALT_SIZE]
    iv = block[SALT_SIZE:SALT_SIZE + IV_SIZE]
    ct = block[SALT_SIZE + IV_SIZE:]
    if len(ct) % AES_BLOCK != 0:
        raise BeeError("暗号文長が 16 の倍数でない")
    key = derive_key(password, salt)
    try:
        return unpad(AES.new(key, AES.MODE_CBC, iv).decrypt(ct), AES_BLOCK)
    except ValueError as exc:  # パディング不正
        raise BeeError(f"パディング不正: {exc}") from exc


def decrypt_block_chunked(block: bytes, password: str, chunks: int) -> bytes:
    """Basis の並列復号と同じ方式（16 バイト境界分割 + 直前暗号文ブロックを IV）で復号する。

    全体を CBC 復号した結果と一致することを検証するために用意している。
    `BasisEncryptionWrapper.DecryptParallelAsync` / `DecryptChunk` に対応。
    """
    salt = block[:SALT_SIZE]
    iv = block[SALT_SIZE:SALT_SIZE + IV_SIZE]
    ct = block[SALT_SIZE + IV_SIZE:]
    if chunks < 1 or len(ct) % AES_BLOCK != 0:
        raise ValueError("bad chunk request")
    key = derive_key(password, salt)
    n_blocks = len(ct) // AES_BLOCK
    out = bytearray()
    for i in range(chunks):
        b_start = n_blocks * i // chunks
        b_end = n_blocks * (i + 1) // chunks
        start, end = b_start * AES_BLOCK, b_end * AES_BLOCK
        chunk_iv = iv if start == 0 else ct[start - AES_BLOCK:start]
        last = i == chunks - 1
        plain = AES.new(key, AES.MODE_CBC, chunk_iv).decrypt(ct[start:end])
        if last:
            plain = unpad(plain, AES_BLOCK)
        out += plain
    return bytes(out)


# ============================================================================
# Connector
# ============================================================================

def encode_connector(connector: dict[str, Any]) -> bytes:
    """Basis は `JsonUtility.ToJson(new Wrapper<T>{Value=...})` で書く。

    つまりトップレベルは `{"Value": {...}}`。これを再現する。
    """
    return json.dumps({"Value": connector}, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def decode_connector(raw: bytes) -> dict[str, Any]:
    try:
        obj = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise BeeError(f"Connector の JSON が不正: {exc}") from exc
    if not isinstance(obj, dict) or "Value" not in obj:
        raise BeeError("Connector に Value ラッパーが無い")
    value = obj["Value"]
    if not isinstance(value, dict):
        raise BeeError("Connector の Value がオブジェクトでない")
    return value


# ============================================================================
# BEE 本体
# ============================================================================

@dataclass
class Section:
    """`BasisBundleGenerated` 1 件 + 中身。"""

    platform: str
    asset_mode: str
    asset_to_load_name: str
    payload: bytes
    asset_bundle_crc: int = 0
    asset_bundle_hash: str = ""
    graphics_apis: list[str] = field(default_factory=list)
    generic_avatar_data_json: str | None = None
    # 0 以外なら「暗号化された AssetBundle ブロックの長さ。続くサイドカーは含まない」
    # （平文長ではない。Basis の BasisEncryptionToData.AssetBundlePart 参照）。
    asset_bundle_end_byte: int = 0
    # AssetBundle の後に続くサイドカー。各要素が独立に暗号化されて追記される。
    sidecar_payloads: list[bytes] = field(default_factory=list)
    # グラフィックス状態ペイロード。各辞書は
    # {"graphics_api", "runtime_platform", "quality_level_name", "payload", "variant_count"} を持つ。
    # 独立に暗号化されて追記され、Connector には暗号化側の Offset / Length が記録される。
    graphics_state_payloads: list[dict[str, Any]] = field(default_factory=list)


def build_bee(
    connector: dict[str, Any],
    sections: list[Section],
    password: str,
    *,
    salt_iv: list[tuple[bytes, bytes]] | None = None,
) -> bytes:
    """BEE を組み立てる。

    `connector` には UniqueVersion / BasisBundleDescription / MetaData 等が入っている前提で、
    `BasisBundleGenerated[]` と `ImageBase64` 等はここで埋める。

    戻り値はリモート形式（Int64 LE ヘッダ）。
    """
    if salt_iv is None:
        block_count = 1 + sum(1 + len(s.sidecar_payloads) + len(s.graphics_state_payloads)
                              for s in sections)
        salt_iv = [(hashlib.sha256(f"s{i}".encode()).digest()[:16],
                    hashlib.sha256(f"v{i}".encode()).digest()[:16]) for i in range(block_count)]

    encrypted_sections: list[bytes] = []
    generated: list[dict[str, Any]] = []
    cursor = 1  # salt_iv[0] は Connector 用。Section の各ブロックが続く。
    for sec in sections:
        payloads = [sec.payload, *sec.sidecar_payloads,
                    *[gp["payload"] for gp in sec.graphics_state_payloads]]
        blocks: list[bytes] = []
        offsets: list[int] = []
        at = 0
        for payload in payloads:
            salt, iv = salt_iv[cursor]
            cursor += 1
            encrypted = encrypt_block(payload, password, salt, iv)
            offsets.append(at)
            at += len(encrypted)
            blocks.append(encrypted)
        block = b"".join(blocks)
        abe = sec.asset_bundle_end_byte
        if sec.sidecar_payloads or sec.graphics_state_payloads:
            # AssetBundleEndByte は復号後の平文長ではなく暗号化ブロック長。
            if abe == 0:
                abe = len(blocks[0])
            elif abe != len(blocks[0]):
                raise ValueError(
                    "AssetBundleEndByte は暗号化 AssetBundle ブロック長でなければなりません")
        sec.asset_bundle_end_byte = abe
        encrypted_sections.append(block)
        entry = {
            "FormatVersion": 1,
            "AssetMode": sec.asset_mode,
            "AssetToLoadName": sec.asset_to_load_name,
            "AssetBundleCRC": sec.asset_bundle_crc,
            "AssetBundleHash": sec.asset_bundle_hash,
            "IsEncrypted": True,
            "Password": "",          # 実運用では空。埋め込まない。
            "Platform": sec.platform,
            "EndByte": len(block),   # ★暗号化後の長さ
            "AssetBundleEndByte": sec.asset_bundle_end_byte,
            "GraphicsAPIs": sec.graphics_apis or None,
            "GenericAvatarDataJson": sec.generic_avatar_data_json,
        }
        if sec.graphics_state_payloads:
            base = 1 + len(sec.sidecar_payloads)
            entry["GraphicsStatePayloads"] = [
                {
                    "GraphicsAPI": gp.get("graphics_api"),
                    "RuntimePlatform": gp.get("runtime_platform"),
                    "QualityLevelName": gp.get("quality_level_name"),
                    "Offset": offsets[base + j],          # 暗号化 Section 先頭からの位置
                    "Length": len(blocks[base + j]),      # 暗号化後の長さ（平文長ではない）
                    "VariantCount": gp.get("variant_count", 0),
                }
                for j, gp in enumerate(sec.graphics_state_payloads)
            ]
        generated.append(entry)

    full = dict(connector)
    full["BasisBundleGenerated"] = generated
    connector_block = encrypt_block(encode_connector(full), password, salt_iv[0][0], salt_iv[0][1])

    out = struct.pack("<q", len(connector_block)) + connector_block + b"".join(encrypted_sections)
    if len(connector_block) > MAX_CONNECTOR_BYTES:
        raise ValueError("connector too large")
    return out


@dataclass
class ParsedBee:
    connector: dict[str, Any]
    sections: list[tuple[dict[str, Any], bytes]]   # (エントリ, 暗号化されたままの Section バイト列)


def section_ranges(connector: dict[str, Any], connector_len: int) -> list[tuple[int, int]]:
    """各 Section の (start, end) を返す（inclusive）。仕様 §1 の式そのもの。"""
    ranges = []
    previous_end = REMOTE_HEADER_SIZE + connector_len - 1
    for entry in connector["BasisBundleGenerated"]:
        start = previous_end + 1
        length = entry["EndByte"]
        end = start + length - 1
        ranges.append((start, end))
        previous_end = end
    return ranges


def select_section(connector: dict[str, Any], platform: str) -> dict[str, Any] | None:
    """Platform 選択規則（Basis のダウンロード経路 `DownloadBEEEx` に合わせる）。

    完全一致を優先し、無ければ Generic にフォールバックする。
    完全一致は最後の一致、Generic は最初に見つけた候補（大小無視）を採る。
    なお上流 `GetPlatform` は完全一致も先勝ちであり、Basis 内部で規則が食い違う。
    """
    entries = connector["BasisBundleGenerated"]
    found = None
    for e in entries:
        if e["Platform"] == platform:
            found = e
    if found is not None:
        return found
    for e in entries:
        if str(e["Platform"]).lower() == "generic":
            return e
    return None


def parse_bee(data: bytes, password: str, platform: str = "Minecraft") -> ParsedBee:
    """リモート形式の BEE を読む。§4 の取得シーケンスと同じ検証を行う。"""
    if len(data) < REMOTE_HEADER_SIZE:
        raise BeeError("ヘッダが短い")
    (connector_len,) = struct.unpack_from("<q", data, 0)
    if connector_len <= 0:
        raise BeeError(f"Connector 長が不正: {connector_len}")
    if connector_len > MAX_CONNECTOR_BYTES:
        raise BeeError(f"Connector 長が上限超過: {connector_len}")
    if len(data) < REMOTE_HEADER_SIZE + connector_len:
        raise BeeError("Connector が切り詰められている")

    connector_raw = data[REMOTE_HEADER_SIZE:REMOTE_HEADER_SIZE + connector_len]
    connector = decode_connector(decrypt_block(connector_raw, password))

    if not connector.get("BasisBundleGenerated"):
        raise BeeError("Section が 1 つも無い")

    ranges = section_ranges(connector, connector_len)
    parsed: list[tuple[dict[str, Any], bytes]] = []
    for entry, (start, end) in zip(connector["BasisBundleGenerated"], ranges):
        if entry["EndByte"] <= 0 or entry["EndByte"] > MAX_SECTION_BYTES:
            raise BeeError(f"Section 長が不正: {entry['EndByte']}")
        if end >= len(data):
            raise BeeError(f"Section が範囲外: {start}-{end} (size={len(data)})")
        parsed.append((entry, data[start:end + 1]))
    return ParsedBee(connector, parsed)


def decrypt_section(entry: dict[str, Any], encrypted: bytes, password: str) -> bytes:
    """AssetBundle 平文だけを返す。

    `AssetBundleEndByte` は復号後の平文長ではなく、暗号化された AssetBundle
    ブロックの長さである。そのため平文を切り取るのではなく、先に暗号化側を
    切り出してから復号する（Basis の `AssetBundlePart` と同じ）。
    後続サイドカーは独立に暗号化されているため、全体を 1 ストリームとして
    復号した上で平文を切る方式では復号自体が壊れる。
    """
    end = entry.get("AssetBundleEndByte") or 0
    if end > 0:
        if end > len(encrypted):
            raise BeeError("AssetBundleEndByte が暗号化 Section を超えている")
        encrypted = encrypted[:end]
    return decrypt_block(encrypted, password)


def select_graphics_state_payload(
    entry: dict[str, Any],
    graphics_api: str,
    runtime_platform: str | None = None,
    quality_level_name: str | None = None,
) -> dict[str, Any] | None:
    """グラフィックス状態ペイロードを選択する（上流 `TryGetEmbeddedGraphicsStatePart` と同じ規則）.

    `GraphicsAPI` と `RuntimePlatform` は大小を区別せず、`QualityLevelName` は区別する。
    後2つが空欄または欠落した宣言はどの要求にも一致する。一致する最初のものを返す。
    """
    for payload in entry.get("GraphicsStatePayloads") or []:
        if not payload.get("Length"):
            continue
        api = payload.get("GraphicsAPI") or ""
        if api.lower() != graphics_api.lower():
            continue
        platform = payload.get("RuntimePlatform") or ""
        if platform and platform.lower() != (runtime_platform or "").lower():
            continue
        quality = payload.get("QualityLevelName") or ""
        if quality and quality != (quality_level_name or ""):
            continue
        return payload
    return None


def decrypt_graphics_state(payload: dict[str, Any], encrypted: bytes, password: str) -> bytes:
    """グラフィックス状態ペイロードを切り出して復号する。

    `Offset` / `Length` は暗号化された Section 先頭からの位置であり、
    ペイロード本体も独立に暗号化されている。
    """
    offset = payload.get("Offset") or 0
    length = payload.get("Length") or 0
    if offset < 0 or length <= 0 or offset > len(encrypted) or length > len(encrypted) - offset:
        raise BeeError("グラフィックス状態ペイロードの範囲が不正")
    return decrypt_block(encrypted[offset:offset + length], password)


# ============================================================================
# ディスクキャッシュ形式（Int32 ヘッダ）
# ============================================================================

def to_disk_format(remote: bytes, connector_len: int, section_start: int, section_end: int) -> bytes:
    """リモート形式からキャッシュ形式を作る（Connector + 選択 Section のみ）。"""
    connector_block = remote[REMOTE_HEADER_SIZE:REMOTE_HEADER_SIZE + connector_len]
    section = remote[section_start:section_end + 1]
    return struct.pack("<i", connector_len) + connector_block + section


def parse_disk_format(data: bytes, password: str, platform: str) -> ParsedBee:
    """ディスクキャッシュ形式（Int32 ヘッダ）を読む。

    **重要**: キャッシュには「選択された 1 つの Section」しか入っていないが、
    Connector には全プラットフォームの Section が列挙されたままである。
    したがって**キャッシュだけでは、どの Section が入っているか自己記述できない。**

    Basis はこの情報を `.BME` メタの `DownloadedPlatform` と、
    ファイル名（`GetBeeCacheFilePath(..., cachePlatform)`）に持たせている。
    本実装も `platform` を呼び出し側から要求する。
    """
    if len(data) < DISK_HEADER_SIZE:
        raise BeeError("キャッシュヘッダが短い")
    (connector_len,) = struct.unpack_from("<i", data, 0)
    if connector_len <= 0 or connector_len > MAX_CONNECTOR_BYTES:
        raise BeeError("キャッシュの Connector 長が不正")
    if len(data) < DISK_HEADER_SIZE + connector_len:
        raise BeeError("キャッシュの Connector が切り詰められている")

    connector = decode_connector(
        decrypt_block(data[DISK_HEADER_SIZE:DISK_HEADER_SIZE + connector_len], password)
    )
    entries = connector.get("BasisBundleGenerated") or []
    if not entries:
        raise BeeError("Section が 1 つも無い")

    entry = select_section(connector, platform)
    if entry is None:
        raise BeeError(f"キャッシュのプラットフォームが Connector に無い: {platform}")

    rest = data[DISK_HEADER_SIZE + connector_len:]
    if len(rest) != entry["EndByte"]:
        raise BeeError(
            f"キャッシュ内の Section 長が一致しない: 期待 {entry['EndByte']}, 実際 {len(rest)}"
            "（別プラットフォームのキャッシュを読もうとしている可能性）"
        )
    return ParsedBee(connector, [(entry, rest)])
