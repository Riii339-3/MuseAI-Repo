#!/usr/bin/env python3
"""GameTest 用の「空の構造物」テンプレート（.nbt）を作る。

GameTest は構造物テンプレート（`data/<namespace>/structure/<name>.nbt`）を必要とする。
Fabric には `FabricGameTest.EMPTY_STRUCTURE` があるが、Forge / NeoForge には無いので
自前で 1x1x1 の空テンプレートを同梱する（テストはブロックを置かないので大きさは不要）。

NBT は gzip 圧縮。出力は決定的（mtime を 0 にする）なので、生成し直しても差分が出ない。

使い方:
    python3 tools/nbt/gen_empty_structure.py --data-version 3955 \
        --out mc/tree-main/neoforge/src/main/resources/data/basismc/structure/empty.nbt
"""

from __future__ import annotations

import argparse
import gzip
import struct
import sys

TAG_END = 0
TAG_BYTE = 1
TAG_SHORT = 2
TAG_INT = 3
TAG_LONG = 4
TAG_FLOAT = 5
TAG_DOUBLE = 6
TAG_BYTE_ARRAY = 7
TAG_STRING = 8
TAG_LIST = 9
TAG_COMPOUND = 10
TAG_INT_ARRAY = 11
TAG_LONG_ARRAY = 12

# Minecraft の DataVersion（構造物の読み込み時に DataFixerUpper が使う）
DATA_VERSIONS = {
    "1.20.1": 3465,
    "1.21.1": 3955,
}


def _str(value: str) -> bytes:
    raw = value.encode("utf-8")
    return struct.pack(">H", len(raw)) + raw


def _entry(tag_id: int, name: str, payload: bytes) -> bytes:
    return bytes([tag_id]) + _str(name) + payload


def _compound(entries: list[bytes]) -> bytes:
    """名前なしの compound（リストの要素用）。"""
    return b"".join(entries) + bytes([TAG_END])


def _int(value: int) -> bytes:
    return struct.pack(">i", value)


def _list(elem_id: int, items: list[bytes]) -> bytes:
    return bytes([elem_id]) + struct.pack(">i", len(items)) + b"".join(items)


def build(data_version: int) -> bytes:
    air = _compound([_entry(TAG_STRING, "Name", _str("minecraft:air"))])
    size = _list(TAG_INT, [_int(1), _int(1), _int(1)])

    body = [
        _entry(TAG_INT, "DataVersion", _int(data_version)),
        _entry(TAG_LIST, "size", size),
        # 1.20 以降は palettes、それ以前は palette。両方書いておく（読み手は palettes を優先）。
        _entry(TAG_LIST, "palettes", _list(TAG_COMPOUND, [_compound([_entry(TAG_LIST, "palette", _list(TAG_COMPOUND, [air]))])])),
        _entry(TAG_LIST, "palette", _list(TAG_COMPOUND, [air])),
        _entry(TAG_LIST, "blocks", _list(TAG_END, [])),
        _entry(TAG_LIST, "entities", _list(TAG_END, [])),
    ]
    return bytes([TAG_COMPOUND]) + _str("") + _compound(body)


# --------------------------------------------------------------------------
# 検算用の最小リーダ（生成物が壊れていないことを確かめる）
# --------------------------------------------------------------------------
class Reader:
    def __init__(self, data: bytes) -> None:
        self.data = data
        self.pos = 0

    def take(self, n: int) -> bytes:
        chunk = self.data[self.pos:self.pos + n]
        if len(chunk) != n:
            raise ValueError("NBT が途中で終わっています")
        self.pos += n
        return chunk

    def unpack(self, fmt: str):
        size = struct.calcsize(fmt)
        return struct.unpack(fmt, self.take(size))[0]

    def string(self) -> str:
        return self.take(self.unpack(">H")).decode("utf-8")

    def payload(self, tag_id: int):
        if tag_id == TAG_BYTE:
            return self.unpack(">b")
        if tag_id == TAG_SHORT:
            return self.unpack(">h")
        if tag_id == TAG_INT:
            return self.unpack(">i")
        if tag_id == TAG_LONG:
            return self.unpack(">q")
        if tag_id == TAG_FLOAT:
            return self.unpack(">f")
        if tag_id == TAG_DOUBLE:
            return self.unpack(">d")
        if tag_id == TAG_BYTE_ARRAY:
            return self.take(self.unpack(">i"))
        if tag_id == TAG_STRING:
            return self.string()
        if tag_id == TAG_LIST:
            elem_id = self.unpack(">B")
            count = self.unpack(">i")
            return [self.payload(elem_id) for _ in range(count)]
        if tag_id == TAG_COMPOUND:
            out = {}
            while True:
                inner = self.unpack(">B")
                if inner == TAG_END:
                    return out
                # 注意: 代入の右辺が先に評価されるので、名前と値を別の文で読む。
                key = self.string()
                out[key] = self.payload(inner)
        if tag_id in (TAG_INT_ARRAY, TAG_LONG_ARRAY):
            width = 4 if tag_id == TAG_INT_ARRAY else 8
            count = self.unpack(">i")
            fmt = ">i" if width == 4 else ">q"
            return [self.unpack(fmt) for _ in range(count)]
        raise ValueError(f"未知のタグ: {tag_id}")


def verify(raw: bytes) -> dict:
    reader = Reader(raw)
    tag_id = reader.unpack(">B")
    if tag_id != TAG_COMPOUND:
        raise ValueError("ルートが compound ではありません")
    root = reader.string(), reader.payload(TAG_COMPOUND)
    if reader.pos != len(raw):
        raise ValueError("末尾に余分なデータがあります")
    return root[1]


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data-version", type=int, default=None,
                        help="整数、または 1.20.1 / 1.21.1 のようなバージョン名")
    parser.add_argument("--minecraft", default=None, help="バージョン名（--data-version の代わり）")
    parser.add_argument("--out", required=True)
    args = parser.parse_args(argv)

    data_version = args.data_version
    if data_version is None and args.minecraft:
        data_version = DATA_VERSIONS[args.minecraft]
    if data_version is None:
        data_version = DATA_VERSIONS["1.21.1"]

    raw = build(data_version)
    parsed = verify(raw)
    assert parsed["DataVersion"] == data_version, parsed
    assert parsed["size"] == [1, 1, 1], parsed
    assert parsed["blocks"] == [] and parsed["entities"] == [], parsed
    assert parsed["palettes"][0]["palette"][0]["Name"] == "minecraft:air", parsed

    with open(args.out, "wb") as handle:
        handle.write(gzip.compress(raw, mtime=0))
    print(f"{args.out}: {len(gzip.compress(raw, mtime=0))} bytes（DataVersion={data_version}）")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
