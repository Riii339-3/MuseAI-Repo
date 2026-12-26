#!/usr/bin/env python3
"""JUnit XML から失敗したテスト名とメッセージを取り出し、アノテーションとして出す。

CI ランナーのログ取得ホストへ到達できない環境からでも失敗内容を読めるようにするため。
秘密情報は含まない（テスト名とアサーションメッセージのみ）。
"""
import glob
import re
import sys
import xml.etree.ElementTree as ET


def main() -> int:
    paths = sys.argv[1:] or glob.glob("core/build/test-results/test/TEST-*.xml")
    shown = 0
    for path in paths:
        try:
            tree = ET.parse(path)
        except (ET.ParseError, OSError) as exc:
            print(f"::warning title=xml::読めません {path}: {exc}")
            continue
        for case in tree.iter("testcase"):
            problem = case.find("failure") or case.find("error")
            if problem is None:
                continue
            message = (problem.get("message") or problem.text or "").strip().replace("\n", " ")
            name = case.get("name", "?")
            print(f"::error title=test:{name}::{message[:600]}")
            shown += 1
            if shown >= 10:
                print("::error title=test::残りは省略")
                return 0
    if shown == 0:
        print("::warning title=test::失敗したテストは XML から見つかりませんでした")
    return 0


if __name__ == "__main__":
    sys.exit(main())
