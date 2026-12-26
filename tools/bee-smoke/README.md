# 実 BEE の疎通確認

実在する BEE ファイルに対して、**形式の妥当性だけ**を確認するツール。

**このリポジトリで秘密情報を扱う唯一の場所。**
取り扱い規則は [`docs/policy/secret-handling.md`](../../docs/policy/secret-handling.md) を必ず読むこと。

## 何をするか / しないか

| レベル | 取得するもの | 内容に触れるか |
|---|---|---|
| `header`（既定） | 先頭 8 バイトのみ | ❌ 触れない。Connector 長の妥当性と、Range 要求に 206 で応答することだけ確認 |
| `connector` | Connector（メタデータ） | ⚠️ メタデータのみ。バージョン・Section 数・プラットフォーム名・作者記載の有無 |
| — | **Section（アセット本体）** | ❌ **実装が存在しない**（取得も復号もしない） |

## 使い方

```bash
export BASISMC_BEE_TEST_URL='...'        # 環境変数のみ。CLI 引数は拒否する
export BASISMC_BEE_TEST_PASSWORD='...'
python3 tools/bee-smoke/bee_smoke.py --level header
```

- 秘密が未設定なら「スキップ（未実行）」と表示して終了する。**成功扱いしない**
- URL は `https://host/<hash8>` に紅葉されて表示される
- ディスクには何も書かない

## 出力例

```
対象: https://host.example/<1a2b3c4d>
レベル: header
  [OK] ヘッダ 8 バイト / Connector 長 = 4,096 バイト
  [OK] Range 要求に 206 で応答（BEE 配信に適格）
完了
```

## CI での実行

`.github/workflows/bee-smoke.yml`（手動実行のみ）。Secrets の登録方法は
`docs/policy/secret-handling.md` §3 を参照。

## 終了コード

| コード | 意味 |
|---|---|
| 0 | 成功、または環境変数が無くスキップ |
| 1 | 検証失敗 |
| 2 | 使い方の誤り（CLI で秘密を渡そうとした） |

## なぜ Section を読まないのか

対象の BEE には **VN3 ライセンスで再配布不可のモデル**が含まれる。
モデルデータ（メッシュ・テクスチャ・ボーン）を復号・抽出する行為は、
本プロジェクトの最重要原則 2（モデル制作者の権利保護）に反する。

形式が正しいことの確認は、ヘッダとメタデータで足りる。
