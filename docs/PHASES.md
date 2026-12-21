# フェーズ実装メモ

各フェーズで「何を作ったか」「Create 6.0.10 のソースで何を確認したか」を残す。
ビルド検証は `.github/workflows/build.yml` (compileJava → build) で行う。

## Phase 0 — 基盤

- NeoGradle 7.0.170 (`net.neoforged.gradle.userdev`) + `gradle-wrapper.properties` (Gradle 8.14.2)
- `gradle.properties` に確定版数 (MC 1.21.1 / NeoForge 21.1.219 / Create 6.0.10-280 slim / Ponder 1.0.82 /
  Flywheel 1.0.6 / Registrate MC1.21-1.3.0+67)
- `build.gradle`: `maven.createmod.net` / `maven.ithundxr.dev/snapshots` を追加、
  Create は `implementation(...:slim) { transitive = false }`、Ponder/Flywheel/Registrate は compileOnly
- `neoforge.mods.toml`: Create `[6.0.10,6.1.0)` をハード依存に
- 登録は `DeferredRegister` + `DeferredHolder` に統一 (Registrate 不使用)
- `tools/gen_assets.py` (Pillow) で 16x16 テクスチャ・モデル・blockstate を手続き生成
- CI: JSON 構文チェック → compileJava → build。失敗時は `.ci/last-build.log` をブランチへ push

### Create 6.0.10 で確認した API

| 目的 | 確認したソース |
| --- | --- |
| 回転体の基底 | `content/kinetics/base/KineticBlockEntity`, `GeneratingKineticBlockEntity` |
| ブロック側 | `KineticBlock`, `HorizontalKineticBlock`, `RotatedPillarKineticBlock`, `IRotate` |
| BE の tick/sync | `foundation/blockEntity/SmartBlockEntity`, `SyncedBlockEntity` |
| ブロック⇔BE の結線 | `foundation/block/IBE` (`onRemove` は `SmartBlockEntity#destroy` を呼ぶ) |
| 発電機の作法 | `CreativeMotorBlockEntity#initialize/getGeneratedSpeed/updateGeneratedRotation` |

## Phase 1 — 資源

- 鉱石 4 種 (ウラン/蛍石/硫黄/鉛) × 石/深層 + ストレージブロック + ケーシング 5 種
- ワールドジェン: `worldgen/configured_feature` + `placed_feature` + `neoforge/biome_modifier`
- Create レシピ: 粉砕 (`create:crushing`)、加熱混合 (`create:mixing`, `heat_requirement`)、
  圧縮 (`create:compacting`)、プレス (`create:pressing`)
- 鋼 = 加熱 Basin (鉄 + 炭), 黒鉛 = 過熱圧縮 (石炭)

## Phase 2 — 化学・濃縮

- 流体 10 種 (`BaseFlowingFluid` + `FluidType`、液体ブロックとバケツは `ModFluids` 内で完結)
- 硫酸 → イエローケーキ → UF6 (加熱 Basin)
- **Gas Centrifuge**: 縦軸シャフト、入力 UF6 1000mB → 濃縮 100 + 劣化 900 (1段では HEU にならない)
- **Kinetic Centrifuge**: 横軸シャフト、使用済み燃料の再処理 (U / Pu-239 / Tc-99)
- 処理表は `data/MachineProcesses` (コード内)。カスタムレシピ型は登録しない方針 (DESIGN §0)

## Phase 3 — RTG / ZIRNOX / Steam Turbine / 燃料棒

- Steam Turbine = `GeneratingKineticBlockEntity`。蒸気密度 3 段階で RPM 32/64/128、容量 256/512/1024
- RTG = Pu-238 ペレット 1 個で 20 分間 16 RPM / 64 SU
- ZIRNOX = 単体炉。水 30mB/s/燃料、温度 900℃ でメルトダウン
- 燃料棒: 天然ウラン (逐次組立で濃縮)、Pu、MOX、三重水素セル

## Phase 4 — シカゴパイル / 再処理 / 放射線

- シカゴパイル: 制御盤の周囲 3x3x3 を黒鉛減速材/制御棒 26 個で囲む → 臨界。
  燃料棒消費ごとに Pu-239 粉末を副生 (Tc-99 15%)
- 放射線: `ModAttachments.RADIATION` (float, `copyOnDeath`) + `Radiation` (環境線量/所持線量/症状/フィールド)
- 防護: ハザードスーツ 4 部位で最大 90% 軽減
- 廃棄物バレル (27 スロット)、除染シャワー (水 5mB で 8 RAD 除去)、リアクターアラーム (周囲 12 の炉を監視し
  レッドストーン 7/14 を出力)

## Phase 5 — RBMK / シュラビジウム / 重水

- RBMK: 制御盤 + 7x7x7 内の燃料チャンネル 8 本以上で臨界。チャンネル数で出力 (最大 3x)、制御棒で抑制
- 燃料棒 3 本ごとにシュラビジウムナゲット、20% でデッシュナゲット
- 重水はガス遠心 (水 → 重水)、三重水素は重水のガス遠心

## Phase 6 — 兵器・仕上げ

- `NukeStage` 5 段階 (MK-I / MK-II / 核 / 熱核 / シュラビジウム)
- `NuclearExplosion`: 球状破壊 (中心はマグマ、外周はガラス化) + 熱傷 + 残留放射線フィールド
- 起爆: 火打ち石 / 爆薬 / レッドストーン、導火 10 秒
- `en_us.json` / `ja_jp.json` を生成器から出力

## 検証スタック

「コンパイルが通る」だけでは Minecraft Mod は動かないので、4 段階で検証する。

| 段階 | コマンド | 見るもの |
| --- | --- | --- |
| 静的検査 | `python3 tools/validate.py` | 登録名とアセット/データの相互参照（モデル・lang・タグ・レシピの形・loot・worldgen） |
| GameTest | `./gradlew runGameTestServer` | registries / BE生成 / NBT往復 / レシピ読込 / worldgen / 遠心 / タービン / 炉 / 放射線 / 爆発 |
| セルフテスト | `CNT_SELFTEST=1 ./gradlew runServer` | 上記全部を実サーバで。`SELFTEST RESULT: PASS` で終了コード 0 |
| クライアント | `CNT_SMOKE=1 xvfb-run ./gradlew runClient` | タイトル画面到達・全アイテム/ブロックのモデル解決・GUIテクスチャ存在 |

### 静的検査 (`tools/validate.py`)

`ModBlocks` / `ModItems` / `ModFluids` の登録名をソースから抽出し、次を突き合わせる。

- ブロック → blockstate / block model / loot table / lang / BlockItem
- アイテム → item model / lang
- モデルの `parent` と `textures` の参照先が実在するか
- レシピの型ごとの必須キー（`create:mixing` は `ingredients`+`results`、`create:crushing` は
  `processing_time` も、`create:sequenced_assembly` は `transitional_item` も…）
- `pattern` の行長と key の整合、イングリディエントが `item`/`tag`/`neoforge:single` のいずれか
- レシピ・loot・worldgen が参照する `createnucleartech:` ID の実在
- 静的リスト（`ModFluids.ALL` など）の宣言順（フィールド初期化順バグの検出）

実際にこれで `pressing/graphite_rod.json` のイングリディエントが `{"id": ...}`（不正、
Ingredient は `{"item": ...}`）になっているバグを検出した。

### GameTest / セルフテスト

`gametest/CNTChecks` にチェック本体を置き、`CNTGameTests`（`RegisterGameTestsEvent`）と
`CNTSelfTest`（`ServerStartedEvent` + 環境変数）の両方から呼ぶ。チェックは互いに独立に走り、
失敗しても残りを実行するので 1 回の CI で最大限の情報が得られる。

主なチェック:

- 全 BlockEntity: 設置 → 生成確認 → `saveWithFullMetadata` → 新規 BE に `loadWithComponents` →
  再保存して NBT が一致するか（＝保存/読込のバグ検出）
- loot: `Block.getDrops(...)` をダイヤ工具で評価し、鉱石と機械が実際にドロップするか
- レシピ: 読み込まれた自前レシピ数と、結果が空でないか
- worldgen: configured/placed feature と biome modifier が実際にレジストリに載っているか
- Gas Centrifuge: 128 RPM で UF6 → 濃縮/劣化、8 RPM では処理しないこと
- Steam Turbine: 過熱蒸気で 128 RPM / 2048 SU、蒸気を抜くと 0 RPM
- ZIRNOX: 燃料 + 水で蒸気が出るか / シカゴパイル: 黒鉛 26 個で臨界、1 個壊すと停止
- 放射線: 加算・減算・上限・防御・フィールド・シュラビジウム所持線量
- 核爆発: 試験用の石の塊を実際に削るか

### クライアントスモークテスト

`CNT_SMOKE=1` で起動すると、タイトル画面到達後に

1. GUI テクスチャ / モデル / lang / blockstate が ResourceManager から読めるか
2. 全アイテムと全ブロックが `missing model` ではない焼成モデルを持つか

を確認して `SMOKE RESULT: PASS|FAIL` を出して JVM を終了する。CI はさらにログから
`Unable to load model` / `Missing textures in model` / `Texture ... does not exist` を grep する。

### 落とし穴メモ

`./gradlew ... 2>&1 | tee build.log` のように書くと、シェルの終了コードは `tee` のものになり、
Gradle が失敗してもステップは成功扱いになる（実例: 最初の CI は「全部緑」に見えたが実際は
`compileJava` が失敗し続けていた）。Gradle を呼ぶステップでは `set -o pipefail` を付けるか
リダイレクトのみを使うこと。`actions/upload-artifact` の `if-no-files-found: warn` も同じ種類の
偽陽性を生むので、jar の存在は別途確認する。

### CI のログ公開

Actions のログアーカイブに到達できない環境でも原因を追えるよう、各ジョブは抜粋ログを
`.ci/{build,tests,client}.log` としてブランチへ push する（コミットメッセージに `[skip ci]`）。
`bash .github/publish-log.sh <name>` が競合時に rebase リトライする。

## 検証で見つかったバグ（2026-12 の一斉点検）

検証基盤を入れた直後に、それまで「CI が緑」だった状態で **実際には一度もコンパイル・起動できていなかった**
ことが分かった。以下はすべて修正済み。

### CI / ビルド

- `./gradlew ... | tee log` のせいで Gradle の失敗が握りつぶされ、`compileJava` が失敗し続けていたのに
  ジョブは緑に見えていた（`upload-artifact` の `if-no-files-found: warn` も同様に偽陽性）。
  → `set -o pipefail` と、失敗時に抜粋ログをブランチへ push する仕組みを導入。
- NeoGradle 7 の `runs {}` DSL を NeoGradle 6 の書き方（`client()` / `type = 'gameTestServer'`）で書いていた。
  → MDK どおりの書き方 + `workingDirectory` に修正。

### コンパイル（初回コンパイルで 10 件）

| 症状 | 原因 |
| --- | --- |
| `setStackInSlot` が無い | `IItemHandler` ではなく `IItemHandlerModifiable` が必要 |
| `MobEffects.NAUSEA` が無い ×3 | 1.21.1 では `CONFUSION`（改名は 1.21.2 以降） |
| `sendParticles` が無い | 1.21.1 では `ServerLevel#sendParticles` |
| `LivingEntity` を `Player` に渡せない | 放射線 Attachment は Player のみ。`instanceof Player` で絞る |
| `CREATIVE_ORDER` に触れない | パッケージプライベートだった |
| `runningTicks()` が無い | `ReactorAlarmBlockEntity` は `BlockEntity` 直継承 |

### 実行時（サーバ / クライアント起動）

- **Mod が起動しない**: Create の slim jar は jarJar の Ponder を含まないため、
  `Mod create requires ponder 1.0.82 or above` で即クラッシュ。
  → dev ランタイムに Ponder / Registrate / Flywheel / vanillin を追加。
- **`tritium_bucket` のモデル欠落**: `gen_assets.py` の `NO_BUCKET` が `ModFluids` の bucket フラグと
  ずれていた（バケツが登録されているのにテクスチャ/モデルが無い）。
- **`gas_centrifuge` が完全にモデル欠落**: blockstate が `facing=` を使うが、`GasCentrifugeBlock` は
  `KineticBlock` で facing プロパティを持たない。→ 単純 blockstate に変更し、`tools/validate.py` に
  「facing を使う blockstate は FACING を持つクラスだけ」検査を追加。
- **`create:pressing` のレシピが読み込まれない**: 材料が `{"id": ...}`（結果の形）になっていた。
  Ingredient は `{"item": ...}` / `{"tag": ...}` / `{"type": "neoforge:single", ...}`。
- **炉がテストできない**: 反応ループが `level.getGameTime()` 依存 → BE 内カウンタに変更（挙動は同じ）。
- GameTest: NeoForge は既定でテンプレート名にクラス名を前置する（`cntgametests.cnt_empty`）ため
  ストラクチャが見つからず全滅 → `@PrefixGameTestTemplate(false)`。
  名前空間を絞らないと Create 同梱の GameTest まで走って落ちる → `neoforge.enabledGameTestNamespaces`。

## 既知の制限 / 次の一手

- ミサイルは未実装 (DESIGN §9 ロードマップ)
- カスタムレシピ型を作らないため、遠心分離の処理表はデータパックではなくコード側
- 放射線フィールドは再起動で消える (SavedData 未実装)
- Ponder シーン、JEI カテゴリ、HUD オーバーレイは未対応
