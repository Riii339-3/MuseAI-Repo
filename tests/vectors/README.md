# BEE テストベクタ

`tools/bee-ref/gen_vectors.py` が生成した固定ベクタ。**リポジトリにコミットする**（重要な資産）。

## 出所と限界（重要）

これらは **本プロジェクトの仕様理解に基づく自作ベクタ**であり、
BasisVR の Unity SDK が生成した実物ではない。

| 項目 | 状態 |
|---|---|
| 「仕様書どおりに実装できているか」の検証 | ✅ できる |
| 「Basis 実装と一致しているか」の検証 | ❌ **できない** |

証跡レベルは **E2**（Basis のソースコードで仕様を確認した水準）。
`docs/policy/basis-fidelity.md` の定義では、E3（実物での動作確認）/
E4（実装間の一致検証）には**達していない**。

実物の BEE が入手できた時点で `real-world/` に追加し、証跡レベルを引き上げること。

---

## 一覧

### ポジティブ

| ファイル | 検証内容 |
|---|---|
| `minimal.bee` | 最小構成（1 Section）。ヘッダ・Connector・Section の基本往復 |
| `multi-platform.bee` | 3 Section（`StandaloneWindows64` / `Generic` / `Minecraft`）。<br>Platform 選択と **Generic フォールバック**（§3.3） |
| `keygrant.bee` | **鍵グラント方式**。パスワードを渡さずに復号できる（§2.2）。<br>パスワード方式との等価性も検証 |
| `assetbundle-endbyte.bee` | `AssetBundleEndByte > 0`。暗号化側の先頭 N バイトがバンドルブロックで、後続は独立暗号化サイドカー（`GraphicsStatePayloads` の Offset/Length で選択・復号） |

### ネガティブ（すべて同じ公開メッセージで失敗すること）

| ファイル | 段階 | 分類 | 何を壊したか |
|---|---|---|---|
| `bad-header-zero.bee` | parse | `connector_length_invalid` | Connector 長 = 0 |
| `bad-header-huge.bee` | parse | `connector_length_invalid` | Connector 長 = 64 MiB + 1 |
| `truncated.bee` | parse | `truncated` | Connector の途中で切る |
| `bad-section-length.bee` | parse | `section_out_of_range` | Section が宣言長より短い |
| `bad-padding.bee` | parse | `decrypt_failed` | Connector 末尾ブロック破壊（PKCS7 不正） |
| `bad-section-padding.bee` | **section_decrypt** | `decrypt_failed` | Section 末尾ブロック破壊。parse は通る |
| `wrong-password.bee` | parse | `decrypt_failed` | 誤ったパスワード |

> **`bad-section-padding` が重要な発見だった**: Connector の復号が成功しても、
> Section の復号は失敗し得る。したがって「Connector が読めた＝ BEE が正当」ではない。
> エラー処理は **2 段階**（Connector 段階 / Section 段階）で設計する必要がある。

---

## 検証項目（`verify_vectors.py` が実行する 64 チェック）

1. ポジティブ: 選択プラットフォーム・Connector フィールド・平文の一致
2. Generic フォールバックの動作
3. ネガティブ: 分類と公開メッセージ
4. **パディングオラクル防御**: すべての失敗で公開メッセージが同一であること
5. **並列復号の等価性**: 16 バイト境界分割復号（1/2/3/4/7 分割）が全体復号と一致
6. **ディスクキャッシュ形式**の往復 + 「正しいプラットフォームを要求する」こと
7. **鍵グラント**による復号

---

## 実行方法

```bash
pip install -r tools/bee-ref/requirements.txt
python3 tools/bee-ref/gen_vectors.py      # 生成（決定的。再生成しても同一バイト列）
python3 tools/bee-ref/verify_vectors.py   # 検証（終了コード 0 = 全件成功）
```

決定的にするため salt / IV は固定値を使っている（実運用では乱数）。
生成器を変更した場合は、**必ず再生成してコミットする**。

---

## 発見された仕様上の注意

### ディスクキャッシュは自己記述ではない

キャッシュ形式（Int32 ヘッダ）には**選択された 1 つの Section しか入っていない**が、
Connector には**全プラットフォームの Section が列挙されたまま**である。

したがってキャッシュ単体からは「どの Section が入っているか」を決められない。
Basis はこの情報を `.BME` メタの `DownloadedPlatform` とファイル名に持たせている。

→ BasisMC も**キャッシュキーにプラットフォームを含める**必要がある。
`docs/reference/bee-format.md` §1.1 に追記済み。
