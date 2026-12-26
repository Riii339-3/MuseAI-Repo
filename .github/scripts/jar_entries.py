#!/usr/bin/env python3
"""jar の中のネイティブライブラリ一覧を出す（unzip の有無に依存しない）。"""
import sys
import zipfile

prefix = sys.argv[2] if len(sys.argv) > 2 else "basismc/native/"
try:
    with zipfile.ZipFile(sys.argv[1]) as archive:
        for name in archive.namelist():
            if name.startswith(prefix):
                print(name)
except (OSError, zipfile.BadZipFile) as exc:
    print(f"jar を読めません: {exc}", file=sys.stderr)
    sys.exit(1)
