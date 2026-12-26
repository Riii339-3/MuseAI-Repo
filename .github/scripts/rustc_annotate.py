#!/usr/bin/env python3
"""rustc / cargo のログを GitHub アノテーションに変換する。

このリポジトリでは CI ランナーのログ取得ホストに到達できない環境から
結果を確認する必要があるため、失敗内容をアノテーションとして公開する
（アノテーションは API から読める）。秘密情報は含めない前提。
"""
import re
import sys

MAX = 10


def main() -> int:
    if len(sys.argv) < 2:
        print("usage: rustc_annotate.py <logfile>", file=sys.stderr)
        return 0
    try:
        with open(sys.argv[1], encoding="utf-8", errors="replace") as fh:
            lines = fh.read().splitlines()
    except OSError as exc:
        print(f"::error title=log::ログを読めません: {exc}")
        return 0

    blocks = []
    cur = None
    for line in lines:
        if re.match(r"^error(\[[A-Za-z0-9_]+\])?:", line) or line.startswith("error: "):
            if cur is not None:
                blocks.append(cur)
            cur = [line]
        elif cur is not None:
            if not line.strip():
                blocks.append(cur)
                cur = None
            else:
                cur.append(line)
    if cur is not None:
        blocks.append(cur)

    out = []
    seen = set()
    for block in blocks:
        text = " ┃ ".join(x.strip() for x in block if x.strip())
        text = text.replace("%", "%25").replace("\r", "")
        if text in seen:
            continue
        seen.add(text)
        out.append(text)

    print(f"rustc エラー ブロック数: {len(out)}")
    for text in out[:MAX]:
        print(f"::error title=rustc::{text}")
    if len(out) > MAX:
        print(f"::error title=rustc::残り {len(out) - MAX} 件は省略（全 {len(out)} 件）")
    # 失敗行の位置情報も拾う
    for line in lines[:400]:
        if "-->" in line:
            print(f"::warning title=位置::{line.strip()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
