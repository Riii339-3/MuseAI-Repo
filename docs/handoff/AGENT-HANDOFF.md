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
| `core` | `tests=125 skipped=0`（run `52338084335`） |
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

1. （完了）BEE 是正変更とコア側の残作業、GUI から描画までの配線の CI 検証:
   `core` tests=125 / `native` / `bee` / `vectors` / `mod` すべて success
   （`core` run `52338084335`、`mod` run `52357355623`）。サンドボックスに Java/cargo が無く
   ローカル実行はできないため、検証は今後も CI で行う。
2. **Section の切り出しと復号（コア側は完了）**: Java `BeeFile` は `openRemote` / `sectionBlock` /
   `assetBundleBlock` / `decryptSection` に加え、一括入口 `loadSelected`（開く→選択→復号）、
   `verifyAssetBundleCrc`（宣言 CRC の検証）、グラフィックス状態ペイロードの
   選択・切り出し・復号（`GraphicsStatePayloads[].Offset/Length` は暗号化側。Rust `bmc-bee` と
   Python 参照実装にも同じ API を追加し、`assetbundle-endbyte` ベクタで固定済み）。
   Minecraft では Unity 向け PSO として利用しないが、切り分け自体は可能になった。
   パディングの自動判別（PKCS7/NoPadding 併用）は**実装しない**。切り出し位置の誤りを
   パディング検査で検出できなくなるため（`BeeCipher` の javadoc 参照）。
### Minecraft 側ローダー配線（決定・実装済み）

ユーザーの決定により、入力は**案C（GUI のファイル選択）**、範囲は**描画まで**とした。
tree-main の 1.21.1（Fabric / NeoForge の両方）に実装済みで、CI のビルドと
クライアント起動試験（mod run `52357355623`）まで成功している。

- タイトル画面の左下に「BasisMC: BEEを開く…」ボタンを追加（`TitleScreenBeeMixin`）。
- ファイルのパスとパスワードはゲーム内画面（`BeeFileScreen` →
  `BeePasswordScreen`、パスワードは伏せ字表示の `PasswordEditBox`）で受ける。
  Minecraft 実行時は AWT が headless になり OS ダイアログが開けないため
  （`HeadlessException` で実際にクラッシュした）。パスワードは画面・ログに出さず、
  読み込み後に保持しない。復号部は `BeeGuiLoader.load`。
- 復号は `BeeFile.loadSelected`（プラットフォーム優先順位 `Minecraft` → `Generic`）で、
  宣言 CRC（`verifyAssetBundleCrc`）も検証する。
- 復号結果が GLB の場合だけ、core の `GlbParser`（位置・法線・UV・インデックス・
  ノード変換・埋め込み画像）で解析し、`BeeAvatarMesh` としてローカルプレイヤーに描く
  （`LivingEntityBeeMixin` がバニラ描画を差し替え、体の向きだけ合わせる）。
- スキニングは未適用のため、メッシュはバインドポーズのまま剛体として付く。
  Unity AssetBundle の Section は GLB でないため描画せず、理由をログに出す。
- 26.x と legacy ツリーへの配線はまだ無い（後方互換のため `<26.1` で条件化）。

1.21.1 の描画 API の注意点: `VertexConsumer` は `addVertex` / `setColor` / `setUv` /
`setUv1` / `setUv2` / `setNormal` が抽象メソッドで、`vertex(...)` 系や `endVertex()` は無い。
行列要素は JOML フィールドが非公開のため `get(float[])` で取り出して手計算する
（`BeeAvatarMesh.render` 参照。試行錯誤の経緯はコミット履歴 `6afd768`〜`d45e3ef`）。

3. **アバターの見た目の残り**: Generic(GLTF) の GLB はバインドポーズで描けるようになった。
   次はスキニング（`JOINTS_0`/`WEIGHTS_0` と `skin`）の適用と、D-01 の Minecraft Section
   （GLB＋MC 用メタ JSON）の解釈。Unity AssetBundle の直接変換は扱わない方針のまま。
4. **26.x 描画**（`PlayerRenderer` 不在、`basismc.mixins.json` のバージョン分け）— 指示により最後
5. **目視確認**（人が実施）: `-Dbasismc.display=avatar` で白テクスチャ／分割モデルが見えるか。
   併せて、タイトル画面の「BasisMC: BEEを開く…」から GLB 入り BEE を開いて、
   自分のモデルがバインドポーズで描かれるか（向き・大きさ・テクスチャ）を確認する。

## 触るときの注意

- 骨格の添字の**正本は `core/.../anim/HumanoidRest`**。描画側は `SplitModelPose.binding()` 経由で使う
  （ずれると「求解はしたのに部位が動かない」になる。実際に起きた）
- `@Shadow` は**宣言クラスに向けないと見つからない**（Mixin は継承先を辿らない）。
  例: `model` は `PlayerRenderer` ではなく `LivingEntityRenderer` で宣言されているため、
  差し替えは `LivingEntityRendererModelMixin`（受け口は `ModelHolder`）経由にする
  （`was not located in the target class` で実際にクラッシュした）
- レスト姿勢の x は**左手が正**（描画側の `OUT_LEFT = +x` に合わせる）
- Stonecutter: 新規ファイルは先頭 `//? if <26.1 {` ＋ 末尾 `//?}`。**末尾に追記するときは `//?}` の直前**
  （最後の `}` を探すと条件を壊して `stonecutterPrepare FAILED`）
- 26.1.2 には `io.github.riiimc.basismc.client` が無い。共通コードからの参照は必ず条件化
- テクスチャ登録は **GL 初期化後**（最初の tick 以降）。init でやると SIGABRT
- `mod.yml` の `paths` に `core/**` が入っている（includeBuild のため）
- テストは 0 件/skip を CI が失敗させる。`Assume` で飛ばさない
