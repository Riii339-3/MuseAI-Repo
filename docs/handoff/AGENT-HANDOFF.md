# 引継ぎ（別エージェント用・毎回更新）

最終更新: 2026-12-28 / ブランチ `arena/3259c717-museai-repo`（基点 `4b1b50b`）

## 最初に読む

1. `docs/phase3/01-avatar-and-input.md`（Phase 3 の設計・到達点・実測）
2. `docs/reference/bee-format.md`（BEE 仕様の理解。下の「実測で確定したこと」の訂正を含む）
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
| `core` | `tests=119 skipped=0`（run `52308555364`） |
| `native` | success（run `52308555393`。ベクタ適合試験含む） |
| `mod` | success（run `52308555331`） |
| `bee` | 実ファイルで復号〜Connector 読み取り OK（run `52308555354`、ブロック単位復号の新しい `BeeCheck`） |
| `vectors` | success（run `52308555405`、再生成一致含む） |

## 1.21.1 Fabric の起動試験が見ているもの（すべて必須）

描画の自己診断 / アバターのメッシュ焼き / デバッグ入力 / テクスチャ登録 / 表示モード /
駆動 `RUNNING`（ネイティブ同梱）/ 前腕が左右とも非 0 / PNG の展開・登録。
GL 依存の診断は **20 tick 後**に実行する（起動直後は dt が溜まらず 0 になる）。

## 実測で確定したこと（実ファイル 220,251,496 バイト）

- 並び: **先頭 8 バイトのヘッダ** → Connector ブロック → Section ブロック群。
  各ブロックは `[salt 16][IV 16][AES-256-CBC/PKCS7 暗号文]` で**独立に暗号化**されている
  （上流 `881ebff4e6dd` で確認。ファイル全体を 1 本の CBC ストリームとして復号してはならない）
- 旧記述の「単一ストリーム / PKCS7 なし / 平文長 = 暗号文長」は**誤りとして取り下げた**。
  全体を NoPadding で復号すれば長さが一致するのは自明であり、末尾で PKCS7 検査が通らなかったのは
  後続が別ブロックであるため。Connector の平文が読めたのは先頭ブロック分が一致しただけである
  （詳細: `docs/phase3/01-avatar-and-input.md` の訂正節）
- KDF は仕様どおり PBKDF2-HMAC-SHA1 10,000 / 256 bit / UTF-8
- 各 Section の `EndByte` は**暗号化後の長さ**。`AssetBundleEndByte` は暗号化された
  AssetBundle ブロックの長さであり、復号前に暗号化側を切り出す（平文を切るのではない）
- Connector は 2.4 MB で大きな埋め込みを含む。自前パーサの文字列上限は入力上限と同じ 64 MiB に
  引き上げ済みのため、`BeeCheck` は Connector ブロックだけを PKCS7 復号して直接読む
  （旧来の「全体 NoPadding 復号 + 3 項目だけ組み直す」回避策は廃止）
- 新しい `BeeCheck` の実ファイル結果（run `52308555354`）: Section 6 件の範囲が
  Connector 直後からファイル末尾（220,251,495）まで隙間なく並ぶことを確認。
  全 Section とも `AssetBundleEndByte=0`（PSO サイドカー導入前の形式で、Section 全体がバンドル）、
  `FormatVersion` は未記載（0 として扱う）。Generic(GLTF) は末尾の Section である
- 外部情報: BasisVR 公式ドキュメント「BEE は複数プラットフォームのアセットを含む多アセットバンドル」
  （`https://docs.basisvr.org/docs/avatars/`, `https://docs.basisvr.org/en/docs/faq`）

## 次にやるべきこと（優先順）

1. （完了）BEE 是正変更の CI 検証: `core` tests=119 / `native` / `bee` / `vectors` / `mod` すべて success
   （run `52308555364` 系統）。サンドボックスに Java/cargo が無くローカル実行はできないため、
   検証は今後も CI で行う。
2. **Section の切り出しと復号**: Java 側は `BeeFile`（`openRemote` / `sectionBlock` /
   `assetBundleBlock` / `decryptSection`）を実装済み。Rust `decrypt_section` と Python 参照実装も
   「暗号化側で切り出してから復号」に統一済み。
   ただし `BeeFile` はまだ実際のローダーから呼ばれていない（配線は未了）。
   `GraphicsStatePayloads` サイドカーの復号は未実装（Minecraft では不要な Unity 向け PSO のため、
   当面は切り飛ばす。サイドカーの位置情報自体も `BeeConnector` では保持しない）。
   パディングの自動判別（PKCS7/NoPadding 併用）は**実装しない**。切り出し位置の誤りを
   パディング検査で検出できなくなるため（`BeeCipher` の javadoc 参照）。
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
