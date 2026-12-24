# BEE リファレンス実装（開発用）

`docs/reference/bee-format.md` をそのままコードにしたもの。**製品コードではない。**

用途:
- テストベクタの生成（`gen_vectors.py`）
- Rust 実装の移植基準
- Rust ツールチェーンが無い環境（CI の一部）でも BEE を検証できる

## 依存

```bash
pip install -r requirements.txt
```

`pycryptodome` のみ（AES-CBC）。PBKDF2 / SHA-1 / SHA-256 は標準ライブラリの `hashlib` を使う。

## 使い方

```bash
python3 gen_vectors.py      # tests/vectors/ を生成
python3 verify_vectors.py   # 検証（exit 0 = 成功）
```

## 移植時の注意（Rust 実装者向け）

| 項目 | 値 | 間違えやすい点 |
|---|---|---|
| 暗号モード | AES-256-**CBC** | GCM と書いてある資料は無いが、ドキュメントに CBC の記載も無い。**ソースが根拠** |
| パディング | PKCS7 | 最終ブロックのみ。並列復号の中間ブロックは `None` |
| 鍵導出 | PBKDF2-HMAC-SHA1 / 10,000 / UTF-8 | SHA-256 ではない |
| ブロック | `salt(16) || IV(16) || ct` | salt が先。IV が先ではない |
| ヘッダ | Int64 LE（リモート）/ Int32 LE（キャッシュ） | 2 形式ある |
| `EndByte` | **暗号化後**の長さ | 復号後ではない |
| Connector JSON | `{"Value": {...}}` | ラッパーを忘れると必ず失敗する |
| 並列復号 | 16 バイト境界 + 直前暗号文ブロックを IV | 標準 CBC 部分復号。結果は全体復号と同一 |

## 実装しないこと

- 秘密情報のログ出力（`phase0/03-security-licensing.md` §5）
- 復号失敗の理由を外部へ区別させること（パディングオラクル対策）
- 平文のディスク保存
