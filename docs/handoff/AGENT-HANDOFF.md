# 引継ぎ（別エージェント用・毎回更新）

最終更新: 2026-12-28 / ブランチ `arena/9f1a6805-museai-repo`（基点 `main` `f4298d1e`）

## 最初に読む

1. `docs/phase3/01-avatar-and-input.md`（Phase 3 の設計・到達点・実測）
2. `docs/reference/bee-format.md`（BEE 仕様の理解。下の「実測で確定したこと」で上書きされる部分あり）
3. `docs/architecture/02-java-native-bridge.md`（描画の検証基盤）

## 環境の制約（重要）

- サンドボックスに **Java / cargo / Gradle は無い**。ビルドとテストは **CI のみ**。手元で `javac` できない前提で書く。
- CI の見方: `gh run list --workflow={core,mod,native,bee}.yml --limit 1 --json databaseId` → `gh run watch <id> --exit-status`
- ログは `gh run view --log` 不可。**注釈**で読む:
  `gh api repos/Riii339-3/MuseAI-Repo/check-runs/<jobId>/annotations --jq '.[] | .message'`
  jobId は `gh run view <run> --json jobs --jq '.jobs[] | select(.name|contains("1.21.1 fabric")) | .databaseId'`
- 到達可能な外部ホストは `github.com` / `api.github.com` / `codeload.github.com` / `registry.npmjs.org` / pypi。Maven は不可（CI 側で取得）。
- GitHub のシークレット: `BASISMC_BEE_TEST_URL` / `BASISMC_BEE_TEST_PASSWORD`（**値は絶対にログ・コミット・チャットに出さない**）。

## 現在の緑の基準

| 対象 | 状態 |
| --- | --- |
| `core` | `tests=112 skipped=0` |
| `native` | 157 件 |
| `mod` | 7/7 success（run `52290737161` 以降の系統） |
| `bee` | 実ファイルで復号〜Connector 読み取り OK（`BEE 実ファイル試験: OK`） |

## 1.21.1 Fabric の起動試験が見ているもの（すべて必須）

描画の自己診断 / アバターのメッシュ焼き / デバッグ入力 / テクスチャ登録 / 表示モード /
駆動 `RUNNING`（ネイティブ同梱）/ 前腕が左右とも非 0 / PNG の展開・登録。
GL 依存の診断は **20 tick 後**に実行する（起動直後は dt が溜まらず 0 になる）。

## 実測で確定したこと（実ファイル 220,251,496 バイト）

- 並び: **先頭 8 バイトのヘッダ** → `[salt 16][IV 16][暗号文]`（`BeeLayout` の「リモート 8 バイト」）
- CBC は**単一ストリーム**。平文長 = 暗号文長（220,251,456）で **PKCS7 のパディングは付かない**
  （`BeeCipher.decrypt` の PKCS7 前提は実ファイルでは失敗する。検査ツールは NoPadding で復号）
- KDF は仕様どおり PBKDF2-HMAC-SHA1 10,000 / 256 bit / UTF-8
- 平文は**複数プラットフォームの Unity AssetBundle の連結**。各 Section の `EndByte` は平文内の終端
- Connector は 2.4 MB で大きな埋め込みを含む（自前パーサの文字列 1 MiB 上限に当たる）。
  検査では `UniqueVersion` / `BasisBundleGenerated` / `MetaData` だけ取り出して `BeeConnector` に渡す
- 外部情報: BasisVR 公式ドキュメント「BEE は複数プラットフォームのアセットを含む多アセットバンドル」
  （`https://docs.basisvr.org/docs/avatars/`, `https://docs.basisvr.org/en/docs/faq`）

## 次にやるべきこと（優先順）

1. **`BeeCipher` の実ファイル対応（2026-12-29 に一部実装・未ビルド）**: `BeeCipher.decryptAuto`
   （Java）と `decrypt_block_auto`（Rust）を追加。PKCS7 を先に試し、失敗時のみパディング無しで復号する。
   追加テスト: Java `BeeCipherTest` 3 件（→ `@Test` 計 115）、Rust `bmc-bee` 2 件（→ `#[test]` 計 159）。
   **sandbox では Java/cargo が無く、CI 未実行。次回は CI の結果を確認すること。**
   `tools/bee-check/BeeCheck.java` は変更していない（CI で OK 実績がある検査経路を維持）。
   仕様とのずれ（ブロック構造）は `docs/reference/bee-format.md` 末尾の追記を参照。
2. **Section の切り出し**: 平文 + `EndByte` から各プラットフォームの AssetBundle を取り出す
   （`BeeLayout` の Section 表と突き合わせる）
3. **アバターの見た目**: AssetBundle（Unity）をそのまま読むのは非現実的なので、
   BEE から**メッシュ・テクスチャに相当する情報**を取り出す道筋を決める（要相談）
4. **26.x 描画**（`PlayerRenderer` 不在、`basismc.mixins.json` のバージョン分け）— 指示により最後
5. **目視確認**（人が実施）: `-Dbasismc.display=avatar` で白テクスチャ／分割モデルが見えるか

## 触るときの注意

- 骨格の添字の**正本は `core/.../anim/HumanoidRest`**。描画側は `SplitModelPose.binding()` 経由で使う
  （ずれると「求解はしたのに部位が動かない」になる。実際に起きた）
- レスト姿勢の x は**左手が正**（描画側の `OUT_LEFT = +x` に合わせる）
- Stonecutter: 新規ファイルは先頭 `//? if <26.1 {` ＋ 末尾 `//?}`。**末尾に追記するときは `//?}` の直前**
  （最後の `}` を探すと条件を壊して `stonecutterPrepare FAILED`）
- 26.1.2 には `io.github.riiimc.basismc.client` が無い。共通コードからの参照は必ず条件化
- テクスチャ登録は **GL 初期化後**（最初の tick 以降）。init でやると SIGABRT
- `mod.yml` の `paths` に `core/**` が入っている（includeBuild のため）
- テストは 0 件/skip を CI が失敗させる。`Assume` で飛ばさない
