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

## 既知の制限 / 次の一手

- ミサイルは未実装 (DESIGN §9 ロードマップ)
- カスタムレシピ型を作らないため、遠心分離の処理表はデータパックではなくコード側
- 放射線フィールドは再起動で消える (SavedData 未実装)
- Ponder シーン、JEI カテゴリ、HUD オーバーレイは未対応
