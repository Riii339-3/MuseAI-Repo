# 引継ぎ（別エージェント用・毎回更新）

最終更新: 2026-12-29 / ブランチ `arena/adaa8fe5-museai-repo`（基点 `main` `4b1b50b`）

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
| `core` | `tests=150 skipped=0`（2026-12-29 CI run `52464157404`、コミット `993be45`） |
| `native` | 159 件（CI 成功。最新は run `52464157309`、コミット `993be45`） |
| `mod` | 7/7 success（run `52290737161` 以降の系統） |
| `bee` | 手動実行のみ（push 起動は 2026-12-29 に削除）。旧結果は「実ファイルについて」節の訂正を参照 |

## 1.21.1 Fabric の起動試験が見ているもの（すべて必須）

描画の自己診断 / アバターのメッシュ焼き / デバッグ入力 / テクスチャ登録 / 表示モード /
駆動 `RUNNING`（ネイティブ同梱）/ 前腕が左右とも非 0 / PNG の展開・登録。
GL 依存の診断は **20 tick 後**に実行する（起動直後は dt が溜まらず 0 になる）。

## 実ファイルについて（2026-12-29 に訂正）

**最新（2026-12-29）**: CI `bee`（手動）が OK。Connector・全 Section の PKCS7 復号・Generic GLB の読み取りが通った。
1.21.1 Fabric では GLB メッシュでプレイヤーを描く（読込済みはバニラの形を描かない）。キー K で設定画面。CI 起動試験に『アバター読込の自己診断: OK』を必須化。
残り: BEE 内テクスチャの接続、スキン（骨の追従）、NeoForge 1.21.1 と 1.20.1 への展開、GameTest 側の検査、人手の目視確認（向き・見た目・GUI）（D-10 / D-11、`roadmap/01-phases.md` Phase 3.10〜3.15）。

**重要な訂正**: 旧版の「単一 CBC ストリーム・PKCS7 は付かない・EndByte は平文内の終端・平文は AssetBundle の連結」は**誤り**。
実ファイル全体を 1 本の CBC として復号した検査の誤読だった。Basis のソース（`881ebff4e6dd`）で次を確認済み:
- 暗号ブロックは **Connector と Section ごと**（各々先頭に salt16 + IV16）。PKCS7 はブロック単位で正しい。
- `EndByte` は **暗号化後の Section 長**（`DownloadBEEEx` が `start..start+EndByte-1` を Range 取得）。
- Section は `DecryptSection` で個別に復号する。
- 同一プラットフォームが複数ある場合は**最後の一致**を採る（`// Do not break`）。Java `BeeConnector.select` を修正済み。

確かな観測（CI の Connector 読み取り。Connector のみ）:
- 先頭 8 バイトの Int64 LE ヘッダ、Connector の JSON に `{"Value"` を含み、`UniqueVersion` / `BasisBundleGenerated` / `MetaData` を読めた。
- Connector は約 2.4 MB で、大きな埋め込みを含む（自前パーサの文字列 1 MiB 上限に当たる）。

**ポリシー違反の記録（2026-12-29）**: `docs/policy/secret-handling.md` §4 は「Section の復号・抽出は行わない」「Connector の復号は明示時のみ」と定める。
（a）私のコミットが `core/.../bee/**` を変更したため `bee.yml` が push で自動起動し、ファイル全体を復号した（Section を含む）。
（b）同ワークフローの検査ツール `tools/bee-check/BeeCheck.java` も全体復号の設計。
対応: `bee.yml` は `workflow_dispatch` のみに変更（push 起動を削除）。**BeeCheck の全体復号は規則違反のため、利用者の判断が必要**（下の「次にやるべきこと」1）。
この過程で得た平文の内容は記録・保存していない（artifact なし、ログは注釈の要約のみ）。

- 外部情報: BasisVR 公式ドキュメント「BEE は複数プラットフォームのアセットを含む多アセットバンドル」
  （`https://docs.basisvr.org/docs/avatars/`, `https://docs.basisvr.org/en/docs/faq`）

## 次にやるべきこと（優先順）

1. **【利用者の判断】BeeCheck の検査範囲**: 現行 `BeeCheck` は全体を復号する（Section まで）。policy §4 に従うなら、
   Connector のブロック（先頭 8 バイトの長さ分）だけを、利用者が明示した `--level connector` で復号する形へ改める必要がある。
   このまま進めてよいか、利用者に確認すること。
2. ~~`BeeCipher` の実ファイル対応~~: **不要と判明**（PKCS7 はブロック単位で正しい）。旧版の方針は撤回した。
3. **Section の取り出し**（`EndByte` = 暗号化長、Range 取得 → `DecryptSection` 相当）: 実装は可能だが、Section の復号は policy §4 で禁止。利用者の判断が必要。
4. **アバターの見た目**: メッシュ・テクスチャ相当の取り出し方（上記 3 と同じ判断）。
5. **26.x 描画**（`PlayerRenderer` 不在、`basismc.mixins.json` のバージョン分け）— 指示により最後
6. **目視確認**（人が実施）: `-Dbasismc.display=avatar` で白テクスチャ／分割モデルが見えるか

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
