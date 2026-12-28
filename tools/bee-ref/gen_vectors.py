"""BEE テストベクタ生成.

`tools/bee-ref/bee_ref.py`（リファレンス実装）で BEE を組み立て、
`tests/vectors/` に固定ベクタとして書き出す。

**限界（重要）**: これらは本プロジェクトの仕様理解に基づく**自作ベクタ**であり、
Basis の Unity SDK が生成した実物ではない。したがって
「仕様書どおりに実装できているか」は検証できるが、
「Basis 実装と一致しているか」は保証しない（証跡レベル E2）。
実物の BEE が入手できた時点で `real-world/` に追加し、E3/E4 に引き上げる。

決定性のため salt / IV は固定値を使う（実運用では乱数）。
"""

from __future__ import annotations

import hashlib
import json
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).parent))
import bee_ref as bee  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "tests" / "vectors"

PASSWORD = "correct horse battery staple"
PUBLIC_ERROR = "破損または非対応の BEE です。"
WRONG_PASSWORD = "incorrect horse"


def _salt_iv(tag: str) -> tuple[bytes, bytes]:
    """決定的な salt / IV（テスト用）。"""
    salt = hashlib.sha256(f"salt:{tag}".encode()).digest()[:16]
    iv = hashlib.sha256(f"iv:{tag}".encode()).digest()[:16]
    return salt, iv


def _connector(unique_version: str, name: str) -> dict:
    """BasisBundleConnector の形（BasisBundleConnector.cs に合わせる）。"""
    return {
        "UniqueVersion": unique_version,
        "BasisBundleDescription": {
            "AssetBundleName": name,
            "AssetBundleDescription": "BasisMC テストベクタ",
            "AssetBundleIcon": None,
            "Tags": ["test"],
            "ContentGroupId": "basismc-test-" + name,
            "Authorship": {
                "Author": "BasisMC",
                "Contact": "",
                "License": "Test vector - not a real asset",
                "Credits": "",
            },
        },
        "ImageBase64": "",
        "FarLodBase64": None,
        "DateOfCreation": "2026-12-24T00:00:00.0000000Z",
        "Bounds": {"center": {"x": 0.0, "y": 0.0, "z": 0.0}, "extents": {"x": 0.5, "y": 0.9, "z": 0.5}},
        "MetaData": {
            "TrianglesCount": 1200,
            "MaterialCount": 2,
            "BonesCount": 24,
            "TextureMemoryBytes": 0,
            "GraphicsPipeline": "Built-in",
            "ContentKind": "Avatar",
            "PropSpawn": None,
            "ComponentNames": [],
        },
    }


def write(name: str, data: bytes, expected: dict) -> None:
    (OUT / f"{name}.bee").write_bytes(data)
    (OUT / "expected" / f"{name}.json").write_text(
        json.dumps(expected, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    print(f"  {name}.bee  {len(data):6d} bytes")


# ---------------------------------------------------------------------------
# ポジティブベクタ
# ---------------------------------------------------------------------------

def gen_minimal() -> None:
    sec = bee.Section(
        platform="Minecraft",
        asset_mode="MinecraftAvatar",
        asset_to_load_name="avatar",
        payload=b'{"format":"basismc-avatar","version":1}',
        graphics_apis=["OpenGL"],
    )
    data = bee.build_bee(_connector("v-minimal", "minimal"), [sec], PASSWORD,
                         salt_iv=[_salt_iv("min-conn"), _salt_iv("min-sec0")])
    write("minimal", data, {
        "outcome": "ok",
        "platform": "Minecraft",
        "selected_platform": "Minecraft",
        "unique_version": "v-minimal",
        "section_count": 1,
        "payload_utf8": '{"format":"basismc-avatar","version":1}',
    })


def gen_multi_platform() -> None:
    secs = [
        bee.Section("StandaloneWindows64", "GameObject", "prefab", b"UNITY-BUNDLE-WIN64"),
        bee.Section("Generic", "GLTF", "gltf", b"GLB-BYTES"),
        bee.Section("Minecraft", "MinecraftAvatar", "avatar", b"MC-AVATAR-BYTES"),
    ]
    data = bee.build_bee(
        _connector("v-multi", "multi"),
        secs, PASSWORD,
        salt_iv=[_salt_iv("multi-conn")] + [_salt_iv(f"multi-sec{i}") for i in range(3)],
    )
    write("multi-platform", data, {
        "outcome": "ok",
        "platform": "Minecraft",
        "selected_platform": "Minecraft",
        "unique_version": "v-multi",
        "section_count": 3,
        "payload_utf8": "MC-AVATAR-BYTES",
        # Generic へのフォールバック（§3.3）
        "fallback_probe": {"platform": "PlayStation9", "selected_platform": "Generic",
                           "payload_utf8": "GLB-BYTES"},
        # 一致しないプラットフォーム
        "miss_probe": {"platform": "WebGL2", "selected_platform": "Generic"},
        "section_lengths": "sequential-from-connector-end",
    })


def gen_keygrant() -> None:
    """パスワードを配らずに、salt ごとの鍵だけで復号する（Basis の鍵グラント方式）。"""
    salt_c, iv_c = _salt_iv("grant-conn")
    salt_0, iv_0 = _salt_iv("grant-sec0")
    salt_1, iv_1 = _salt_iv("grant-sec1")

    # 鍵は「グラント保有者」だけが知る。ここでは導出して渡す。
    keys = [(salt_c, bee.derive_key(PASSWORD, salt_c)),
            (salt_0, bee.derive_key(PASSWORD, salt_0)),
            (salt_1, bee.derive_key(PASSWORD, salt_1))]
    token = bee.build_grant(keys)

    secs = [
        bee.Section("StandaloneWindows64", "GameObject", "prefab", b"WIN64-SECTION"),
        bee.Section("Minecraft", "MinecraftAvatar", "avatar", b"MC-SECTION-VIA-GRANT"),
    ]
    data = bee.build_bee(_connector("v-grant", "grant"), secs, PASSWORD,
                         salt_iv=[(salt_c, iv_c), (salt_0, iv_0), (salt_1, iv_1)])
    write("keygrant", data, {
        "outcome": "ok",
        "platform": "Minecraft",
        "selected_platform": "Minecraft",
        "unique_version": "v-grant",
        "section_count": 2,
        "payload_utf8": "MC-SECTION-VIA-GRANT",
        "grant_token": token,
        # パスワードでも復号できること（両方式の等価性）
        "password_equivalent": True,
    })


def gen_assetbundle_endbyte() -> None:
    """AssetBundleEndByte > 0（AssetBundle の後ろに独立暗号化サイドカーが続く形式）.

    上流 Basis と同じく、AssetBundle とサイドカーはそれぞれ独立に暗号化され、
    `AssetBundleEndByte` には**暗号化された** AssetBundle ブロック長が入る。
    復号時は暗号化側をその長さで切り出してから復号する（平文を切るのではない）。
    """
    bundle = b"UNITY-BUNDLE-PAYLOAD"
    sidecar = b"PSO-SIDECAR-DATA" * 3
    sec = bee.Section(
        "StandaloneWindows64", "GameObject", "prefab", bundle,
        graphics_state_payloads=[{
            "graphics_api": "Vulkan",
            "runtime_platform": "StandaloneWindows64",
            "quality_level_name": "High",
            "payload": sidecar,
            "variant_count": 2,
        }],
    )
    data = bee.build_bee(_connector("v-endbyte", "endbyte"), [sec], PASSWORD,
                         salt_iv=[_salt_iv("eb-conn"), _salt_iv("eb-bundle"),
                                  _salt_iv("eb-sidecar")])
    write("assetbundle-endbyte", data, {
        "outcome": "ok",
        "platform": "StandaloneWindows64",
        "selected_platform": "StandaloneWindows64",
        "unique_version": "v-endbyte",
        "section_count": 1,
        # 生成器が埋めた暗号化ブロック長（平文長ではない）
        "asset_bundle_end_byte": sec.asset_bundle_end_byte,
        "payload_utf8": bundle.decode(),
        "graphics_state_payload": {
            "graphics_api": "Vulkan",
            "runtime_platform": "StandaloneWindows64",
            "quality_level_name": "High",
            "payload_utf8": sidecar.decode(),
        },
        "note": "暗号化側の先頭 AssetBundleEndByte バイトが AssetBundle ブロック。"
                "グラフィックス状態ペイロードは独立暗号化ブロックとして後続し、"
                "Offset / Length は暗号化側の位置と長さ",
    })


# ---------------------------------------------------------------------------
# ネガティブベクタ
# ---------------------------------------------------------------------------

def gen_negative() -> None:
    sec = bee.Section("Minecraft", "MinecraftAvatar", "avatar", b"PAYLOAD-FOR-NEGATIVE")
    good = bee.build_bee(_connector("v-neg", "neg"), [sec], PASSWORD,
                         salt_iv=[_salt_iv("neg-conn"), _salt_iv("neg-sec0")])

    # 1) ヘッダの Connector 長が 0
    write("bad-header-zero", b"\x00" * 8 + good[8:], {
        "outcome": "error", "reason_class": "connector_length_invalid",
        "public_message": PUBLIC_ERROR,
    })

    # 2) ヘッダの Connector 長が上限超過（64 MiB + 1）
    write("bad-header-huge",
          (bee.MAX_CONNECTOR_BYTES + 1).to_bytes(8, "little") + good[8:], {
        "outcome": "error", "reason_class": "connector_length_invalid",
        "public_message": PUBLIC_ERROR,
    })

    # 3) Connector の途中で切れている（ヘッダは正しい）
    conn_len = int.from_bytes(good[:8], "little")
    write("truncated", good[: 8 + conn_len // 2], {
        "outcome": "error", "stage": "parse", "reason_class": "truncated",
        "public_message": PUBLIC_ERROR,
    })

    # 4) Section が宣言より短い（Connector は無傷）
    #    → 宣言された EndByte がファイル末尾を超える = section_out_of_range
    write("bad-section-length", good[:-32], {
        "outcome": "error", "stage": "parse", "reason_class": "section_out_of_range",
        "public_message": PUBLIC_ERROR,
    })

    # 5) Connector の末尾ブロックを壊して PKCS7 パディングを不正にする
    bad = bytearray(good)
    bad[8 + conn_len - 1] ^= 0xFF
    write("bad-padding", bytes(bad), {
        "outcome": "error", "stage": "parse", "reason_class": "decrypt_failed",
        "public_message": PUBLIC_ERROR,
    })

    # 6) Section の末尾ブロックを壊す（Connector は無傷なので parse は通る）
    bad = bytearray(good)
    bad[-1] ^= 0xFF
    write("bad-section-padding", bytes(bad), {
        "outcome": "error", "stage": "section_decrypt", "platform": "Minecraft",
        "reason_class": "decrypt_failed", "public_message": PUBLIC_ERROR,
        "note": "Connector は正常。Section 復号時に初めて検出される",
    })

    # 7) 誤ったパスワード
    write("wrong-password", good, {
        "outcome": "error", "stage": "parse", "reason_class": "decrypt_failed",
        "password": WRONG_PASSWORD, "public_message": PUBLIC_ERROR,
    })


def main() -> None:
    (OUT / "expected").mkdir(parents=True, exist_ok=True)
    print("generating test vectors ...")
    gen_minimal()
    gen_multi_platform()
    gen_keygrant()
    gen_assetbundle_endbyte()
    gen_negative()
    print(f"done -> {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
