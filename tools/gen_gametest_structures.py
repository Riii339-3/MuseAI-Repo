#!/usr/bin/env python3
"""Writes the empty structure template used by the game tests.

The vanilla game test framework needs a structure file to place before the test starts. The tests in
this mod build everything with absolute coordinates, so a 3x3x3 block of air is enough.

Two paths are written on purpose: NeoForge resolves gametest templates through the regular structure
manager (``data/<ns>/structure/<name>.nbt``), and older layouts used ``structure/gametest``.
"""
from __future__ import annotations

import gzip
import pathlib
import struct

ROOT = pathlib.Path(__file__).resolve().parent.parent
NS = "createnucleartech"
TEMPLATE = "cnt_empty"
SIZE = 3
DATA_VERSION = 3955  # Minecraft 1.21.1


# --------------------------------------------------------------- tiny NBT writer
def tag_byte(v: int) -> bytes:
    return struct.pack(">b", v)


def tag_int(v: int) -> bytes:
    return struct.pack(">i", v)


def tag_string(v: str) -> bytes:
    raw = v.encode("utf-8")
    return struct.pack(">H", len(raw)) + raw


def named(tag_id: int, name: str, payload: bytes) -> bytes:
    return bytes([tag_id]) + tag_string(name) + payload


def compound_body(entries: list[bytes]) -> bytes:
    """Payload of a TAG_Compound: its entries followed by TAG_End (no id/name header)."""
    return b"".join(entries) + b"\x00"


def compound(entries: list[bytes], name: str = "") -> bytes:
    return named(10, name, compound_body(entries))


def list_of(tag_id: int, payloads: list[bytes], name: str) -> bytes:
    return bytes([9]) + tag_string(name) + bytes([tag_id]) + struct.pack(">i", len(payloads)) + b"".join(payloads)


def build_structure() -> bytes:
    entry = [
        named(3, "DataVersion", tag_int(DATA_VERSION)),
        list_of(3, [tag_int(SIZE), tag_int(SIZE), tag_int(SIZE)], "size"),
        list_of(10, [compound_body([named(8, "Name", tag_string("minecraft:air"))])], "palette"),
        list_of(10, [], "blocks"),
        list_of(10, [], "entities"),
    ]
    return gzip.compress(compound(entry))


def main() -> None:
    data = build_structure()
    targets = [
        ROOT / "src/main/resources/data" / NS / "structure" / f"{TEMPLATE}.nbt",
        ROOT / "src/main/resources/data" / NS / "structure/gametest" / f"{TEMPLATE}.nbt",
        ROOT / "src/main/resources/data" / NS / "structures" / f"{TEMPLATE}.nbt",
    ]
    for target in targets:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
        print(f"wrote {target.relative_to(ROOT)} ({len(data)} bytes)")


if __name__ == "__main__":
    main()
