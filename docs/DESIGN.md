# Create Nuclear Tech 設計方針書 (DESIGN)

Minecraft 1.21.1 / NeoForge 向けアドオン。**Create 6.0.10** の回転動力 (SU) を唯一のエネルギー基盤として、
HBM's Nuclear Tech Mod (NTM) の「近現代核工業」的な題材を Create の文法 (回転・流体・Basin・Mechanical Crafter) で
再解釈することを目的とする。

- Mod 名: **Create Nuclear Tech**
- ModID: `createnucleartech`
- パッケージ: `io.github.riiimc.createnucleartech`
- ライセンス: MIT
- 対象: Minecraft 1.21.1 / Java 21 / NeoForge 21.1.219 / Create 6.0.10-280 (slim, transitive=false)

> 本ドキュメントは「実装より先に確定させる設計の正本」である。実装が設計から外れる場合は
> 先にこの文書を更新する。フェーズの進捗表もここで管理する。

---

## 0. 確定版数とビルド基盤

| 要素 | 版数 | 備考 |
| --- | --- | --- |
| Minecraft | 1.21.1 | |
| Java | 21 | toolchain |
| NeoForge | 21.1.219 | NeoForge MDK-1.21.1 (NeoGradle 7.0.170, `net.neoforged.gradle.userdev`) 方式 |
| Create | 6.0.10-280 | `com.simibubi.create:create-1.21.1:6.0.10-280:slim`, `transitive = false` |
| Ponder | 1.0.82 | `net.createmod.ponder:ponder-neoforge:1.0.82+mc1.21.1` (compileOnly) |
| Flywheel | 1.0.6 |
| vanillin | 1.1.3-41 | `dev.engine-room.flywheel:flywheel-neoforge-api-1.21.1:1.0.6` (compileOnly) |
| Registrate | MC1.21-1.3.0+67 | Create の推移依存 (compileOnly) |
| Maven | `maven.createmod.net`, `maven.ithundxr.dev/snapshots` | |
| 必須依存 | Create `[6.0.10,6.1.0)` | `neoforge.mods.toml` でハード依存 |

### ビルド・登録の規約

1. **登録は `DeferredRegister` に統一する。** Registrate は Create 側の内部実装であり、本 Mod では使わない。
   - `DeferredRegister.create(Registries.BLOCK, ID)` 等のクラシック API のみを使い、バージョン間で壊れやすい
     糖衣 API (`DeferredRegister.Blocks` など) には依存しない。
2. **Create API の利用範囲は絞る。** 使うのは以下に限る。
   - `com.simibubi.create.content.kinetics.base.{KineticBlockEntity, GeneratingKineticBlockEntity, KineticBlock,
     HorizontalKineticBlock, DirectionalKineticBlock, RotatedPillarKineticBlock, IRotate}`
   - `com.simibubi.create.foundation.block.IBE` / `foundation.blockEntity.SmartBlockEntity` (tick/sync の土台)
   - 標準レシピ JSON 型 (`create:mixing`, `create:compacting`, `create:sequenced_assembly`,
     `create:mechanical_crafting`, `create:crushing`, `create:filling`, `create:emptying`)
   - それ以外 (AllBlocks / AllItems / CreateRegistrate / Ponder シーン / Flywheel visual) は**参照しない**。
     Create 側の内部リファクタで壊れるため。回転演出はブロックモデルの静止表示 + パーティクルで代替する。
3. **独自エネルギー網を持たない。** FE/HE グリッドは実装しない。発電機は SU を出す。
4. 各フェーズの実装前に、Create `mc1.21.1-6.0.10` タグのソース (GitHub) で API シグネチャを確認する。
5. CI: GitHub Actions (`.github/workflows/build.yml`) で JDK21 + Gradle により `compileJava` → `build`。
   JSON 構文チェックも CI で行う。

---

## 1. コンセプト

**「核熱 → 蒸気 (密度3段階) → Steam Turbine → SU」** の一直線。

```
[熱源]  ZIRNOX / シカゴパイル / RBMK / RTG
           │  (水を加熱)
           ▼
   steam ──► dense_steam ──► superheated_steam        (密度=圧力の3段階)
           │
           ▼
   [Steam Turbine]  ──► SU (回転動力) ──► Create の全機械
```

- 電気は存在しない。プレイヤーは「蒸気圧」と「回転数/応力」を管理する。
- 放射線はプレイヤー個別の `RAD` 値として蓄積し、症状・防護服・除染で管理する。
- 核物質は「素材チェーン」として Create の粉砕・加熱混合・遠心・逐次組立に接続する。

### 雰囲気 (Art direction)

- Create の真鍮 (`#b98a3f`) / 銅 (`#c16f45`) を基調に、
- NTM の**オリーブドラブ** (`#6b7043`)、**ガンメタル** (`#3a3f42`)、**ハザードストライプ** (黄 `#e8c53a` / 黒 `#1c1c1c`)
  を混ぜた「1950〜70年代の原子力産業」調。
- 機械は「鋼板ケーシング + リベット + 計器盤」で統一。放射性物質は黄緑 (`#a6d84a`) の発光アクセント。
- テクスチャは `tools/gen_assets.py` で手続き生成 (16x16、パレット固定)。外部素材は使わない。

### やらないこと (Non-goals)

- 銃器・パワーアーマー・宇宙船・FTL など NTM の SF 要素
- 独自 FE/HE エネルギー網、電線、電池
- 既存 Mod「Create Nuclear」とのコード/アセット共有 (完全に独立実装)
- PWR / 加圧水型 / Watz 発電 / 核融合炉 (初版見送り → §9 ロードマップ)
- ミサイル (最終ストレッチ。初版はロードマップ記載のみ)

---

## 2. 素材チェーン

```
uranium_ore ──(Create 粉砕機)──► uranium_powder ─┐
                                                 ├─(加熱 Basin + Mixer, 硫酸)─► yellowcake
sulfur_ore ──(粉砕)──► sulfur_dust ──(加熱水混合)──► sulfuric_acid (流体) ─┘
fluorite_ore ──(粉砕)──► fluorite_dust ──┐
                                          ▼
yellowcake + fluorite_dust + sulfuric_acid ──(加熱 Basin)──► uf6 (流体)
                                                              │
                                          [Gas Centrifuge × カスケード]
                                                              ▼
                                    uf6_enriched (HEU) + uf6_depleted (DU)
                                                              │
                     ┌────────────────────────────────────────┤
                     ▼                                        ▼
              [燃料棒 組立]                            [Kinetic Centrifuge]
        natural / LEU / HEU / MOX rod                 劣化ウラン / Tc-99 回収
```

| 素材 | 形態 | 入手 |
| --- | --- | --- |
| 鋼 `steel_ingot` | インゴット/ブロック/板 | 加熱 Basin で鉄 + 炭素 (石炭粉) → 圧縮 |
| 黒鉛 `graphite` | 粉/棒/ブロック | 石炭粉を加熱圧縮 (compacting, superheated) |
| 鉛 `lead_ingot` | インゴット/ブロック/板 | 鉛鉱石→粉→溶解 (加熱 Basin) |
| 蛍石 `fluorite` | 結晶/粉 | 蛍石鉱石 |
| 硫黄 `sulfur` | 粉/ブロック | 硫黄鉱石 |
| ウラン | 粉末/インゴット/ブロック | ウラン鉱石→粉砕→(製錬) |
| 黄ケーキ `yellowcake` | 粉末アイテム | 上記化学 |
| プルトニウム `plutonium_239` | インゴット/粉 | シカゴパイル/RBMK で U-238 から育成 |
| 劣化ウラン `depleted_uranium` | インゴット/粉 | 濃縮の副産物 |
| Tc-99 `technetium_99` | 粉 | 再処理の副産物 (Kinetic Centrifuge) |
| 三重水素 `tritium` | 流体/セル | 重水の照射 |
| デッシュ `desh` | インゴット | RBMK 高照射副産物 |
| シュラビジウム `schrabidium` | 結晶/インゴット | RBMK でのみ生成 (後述) |

### 流体 (`createnucleartech` 名前空間)

| 流体 | 用途 |
| --- | --- |
| `sulfuric_acid` | 黄ケーキ/UF6 の湿式処理 |
| `uf6` | 天然 UF6 (遠心分離の原料) |
| `uf6_enriched` | 濃縮 UF6 (HEU) |
| `uf6_depleted` | 劣化 UF6 (DU) |
| `puf6` | PuF6 (MOX 原料) |
| `heavy_water` | 中性子減速材・三重水素原料 |
| `tritium` | 熱核/ブースター |
| `steam` / `dense_steam` / `superheated_steam` | 蒸気密度3段階 (タービン出力 1x/2.5x/5x) |

- 実装は NeoForge 標準 (`BaseFlowingFluid` + `FluidType`)。Create の流体 API は使わない。
- 流体タンク・パイプとの接続は `Capabilities.FluidHandler.BLOCK`。

---

## 3. 機械

### 3.1 Create 機械へのマッピング (新規実装しない)

| NTM 的役割 | 本 Mod での実装 |
| --- | --- |
| シュレッダー (粉砕) | Create **Crushing Wheel** (`create:crushing` レシピ) |
| 高炉 / 加熱 | 加熱 **Basin + Mechanical Mixer** (`create:mixing`, `heat_requirement: heated/superheated`) |
| 化学プラント | **Basin 混合** (`create:mixing`) + `create:compacting` |
| 組立機 | **Mechanical Crafter** (`create:mechanical_crafting`) + 逐次組立 (`create:sequenced_assembly`: Deployer / Press / Spout) |
| 流体移送 | Create の Fluid Pipe / Pump / Spout / Item Drain |

### 3.2 新規機械

| 機械 | 形状 | 入力 | 出力 | 動力 |
| --- | --- | --- | --- | --- |
| **Kinetic Centrifuge** | 単体ブロック (横軸シャフト) | 固体 (粉末/使用済燃料) | 固体 (分離物) | SU 消費。回転数が高いほど処理速度↑ |
| **Gas Centrifuge** | 単体ブロック (縦軸) | UF6 流体 | 濃縮/劣化 UF6 | SU 消費。**カスケード前提** (1台では濃縮度僅少) |
| **Steam Turbine** | 単体ブロック (横軸出力) | 蒸気 (3段階) | **SU 生成** | 発電機 (capacity 提供) |
| **RTG** | 単体ブロック | Pu-238 ペレット | SU (小) | 熱電変換。半永久 |
| **ZIRNOX** | 3x3x3 マルチブロック | 燃料棒 + 水 | 蒸気 + 使用済燃料 | 受動 (SU 不要)。温度管理必須 |
| **シカゴパイル** | 黒鉛マルチブロック | 天然ウラン燃料棒 + 水 | 蒸気 + Pu-239 | 受動。制御棒で出力制御 |
| **RBMK** | モジュラー型マルチブロック | 燃料棒 / 照射材 | 蒸気 + シュラビジウム / デッシュ | 受動。チャンネル単位で運転 |
| **廃棄物バレル** | 単体ブロック | 放射性廃棄物 | 保管 (放射線源) | 不要 |
| **除染シャワー** | 単体ブロック | 水 (少量) | プレイヤーの RAD 減少 | 不要 |
| **リアクターアラーム** | 単体ブロック (壁付け) | — | レッドストーン信号 + 警報音 | 不要 |

#### Steam Turbine の出力設計

| 蒸気 | 速度 (RPM) | 応力容量 (SU) | 消費 |
| --- | --- | --- | --- |
| `steam` | 32 | 512 | 2 mB/t (40 mB/s) |
| `dense_steam` | 64 | 1024 | 5 mB/t (100 mB/s) |
| `superheated_steam` | 128 | 2048 | 10 mB/t (200 mB/s) |

- タービン内部タンクは 8,000 mB。蒸気が切れると 0 RPM に落ちる (残留回転は 2 秒で減衰)。
- 炉側の蒸気生成は **mB/秒** 単位 (`温度 × 0.5`)。天然ウラン 1 本 = 240℃ → 120 mB/s なので、
  低圧タービン 3 基 (各 40 mB/s) を回せる計算。
- `GeneratingKineticBlockEntity` を継承し、`getGeneratedSpeed()` / `calculateAddedStressCapacity()` を
  蒸気種別から算出する。
- **熱効率**: ZIRNOX/パイル/RBMK の「水→蒸気」変換は、加熱温度 (= 炉の運転段階) により
  低圧/中圧/過熱蒸気に振り分ける。

#### Gas Centrifuge のカスケード

- 1 台の分離係数は小さく、`uf6` 1,000 mB → `uf6_enriched` 100 mB + `uf6_depleted` 900 mB。
  燃料棒に必要な濃縮度まで約 5 段。段数を増やすほど濃縮が進む (カスケードの醍醐味)。
- 出力の `uf6_enriched` を次段に、`uf6_depleted` の一部を再循環させることで HEU に到達する設計。
- 必要回転数: 128 RPM (FAST)。低回転では分離効率が線形に落ちる。
- レシピ JSON 型 `createnucleartech:gas_centrifuging` (流体 in/out, `min_rpm`, `time`)。

#### 再処理 (Kinetic Centrifuge)

- 使用済み燃料棒 → `uranium_powder` + `plutonium_239` + `technetium_99` + 廃棄物。
- U-235 を含む粉末は再度 UF6 ラインへ戻せる (閉鎖核燃料サイクル)。

---

## 4. 放射線システム

- プレイヤーごとに `RAD` (0〜1000, float) を NeoForge **Data Attachment** で保持。
- 発生源:
  - ブロック放射線: ブロック → 毎秒の線量 (`RadiationSource` テーブル、コード内定義)
  - アイテム放射線: 所持/インベントリ内の放射性アイテム
  - 炉: 運転中の ZIRNOX / パイル / RBMK は距離減衰付きで線量を発生
  - 事故: メルトダウン、核爆発は半径内に一時的な高線量フィールドを残す
- 防護: ハザードスーツ (ヘルメット/チェスト/レギンス/ブーツ) で部位ごとに軽減率 (計 90%)。
  シールド済み (= 4 部位すべて) なら更に軽減。
- 症状 (`RAD` 閾値):

| RAD | 症状 |
| --- | --- |
| 100+ | 嘔気 (Nausea I 断続) |
| 250+ | 虚弱 (Weakness) + 移動鈍化 |
| 450+ | 毒 (Poison) + 採掘速度低下 |
| 700+ | ウィザー + 致死的ダメージ |
| 950+ | 即死級ダメージ |

- `RadAway` で RAD を 400 回復 (副作用: Nausea 短時間)。`Geiger Counter` で現在値と周囲線量を表示。
- シュラビジウムを所持していると眩惑 (Nausea/Blindness 断続) — 「触れてはいけない」表現。

---

## 5. 兵器

| 段階 | アイテム/ブロック | 威力 (半径) | 備考 |
| --- | --- | --- | --- |
| 0 | 爆薬 (`explosive_charge`) | 小 | 通常 TNT 相当 |
| 1 | MK-I (Little Boy 型) | 中 | ガンバレル式。ウラン使用 |
| 2 | MK-II (Fat Man 型) | 大 | インプロージョン式。プルトニウム使用 |
| 3 | Custom Nuke (核) | 特大 | 段階選択式 |
| 4 | Custom Nuke (熱核) | 極大 | 三重水素ブースター |
| 5 | Custom Nuke (シュラビジウム) | 最大 | シュラビジウム段階 |

- 実装: `NukeBlock` + `NukeBlockEntity` (起爆カウントダウン、`NuclearExplosion` ユーティリティ)。
- 爆発は「球状破壊 + 熱傷 + 放射線フィールド残留 + キノコ雲パーティクル」。
- 爆破後の地形は「溶融ガラス」に置換 (NTM へのオマージュ)。

---

## 6. フェーズ計画と進捗

| Phase | 内容 | 状態 |
| --- | --- | --- |
| 0 | 基盤: Gradle/NeoGradle, mods.toml, DeferredRegister 基盤, CI, 素材パレット, アセット生成 | ✅ |
| 1 | 資源: 鋼 / 黒鉛 / 鉛 / 蛍石 / 硫黄ライン, 鉱石ワールドジェン, Crushing/Mixing レシピ | ✅ |
| 2 | 化学・濃縮: 硫酸, 黄ケーキ, UF6, Gas Centrifuge + カスケード, Kinetic Centrifuge | ✅ |
| 3 | RTG / ZIRNOX / Steam Turbine / 燃料棒 | ✅ |
| 4 | シカゴパイル, 再処理 Pu / MOX, 放射線システム, 廃棄物 / 除染 / アラーム | ✅ |
| 5 | RBMK, シュラビジウム / デッシュ, 重水・三重水素 | ✅ |
| 6 | 爆弾群, 仕上げ (lang, 進捗, バランス) | ✅ |

> 状態はフェーズ完了時に更新する。`docs/PHASES.md` に各フェーズの実装メモと検証ログを残す。

---

## 7. 技術アーキテクチャ

```
io.github.riiimc.createnucleartech
├─ CreateNuclearTech.java        @Mod エントリ, レジストリ初期化
├─ CNT.java                      定数 / ResourceLocation ヘルパ
├─ registry/
│   ├─ ModBlocks / ModItems / ModBlockEntities
│   ├─ ModFluids / ModFluidTypes / ModEffects / ModAttachments
│   ├─ ModRecipeTypes / ModMenuTypes / ModCreativeTabs
├─ machine/
│   ├─ IMachineHost               GUI/自動化が要求する共通インタフェース
│   ├─ MachineBlockEntity         非kinetic機械の基底 (ItemHandler + FluidTank + progress)
│   ├─ kinetic/KineticMachineBlockEntity  Create KineticBlockEntity 基底
│   └─ menu/MachineMenu, client/MachineScreen (全機械共通 GUI)
├─ content/
│   ├─ centrifuge/               Kinetic / Gas Centrifuge
│   ├─ turbine/                  Steam Turbine
│   ├─ reactor/                  RTG, ZIRNOX, Chicago Pile, RBMK
│   ├─ waste/                    Waste Barrel, Decontamination Shower, Reactor Alarm
│   └─ bomb/                     Nuke blocks + NuclearExplosion
├─ radiation/                    RadiationManager, 症状, Geiger, RadAway, Hazmat
├─ recipe/                       カスタムレシピ型 (gas_centrifuging, kinetic_centrifuging)
└─ util/                         CNTUtil, コンテナ/タンクのヘルパ
```

### 非同期・同期の原則

- Kinetic 機械は Create の `SmartBlockEntity` を継承し、`write/read(tag, registries, clientPacket)` で同期。
- 非 Kinetic 機械は素の `BlockEntity` + `getUpdateTag`/`getUpdatePacket` を自前実装。
- GUI の数値 (進捗・温度・タンク) は `ContainerData` (int) で同期する。流体は
  `BuiltInRegistries.FLUID` の int id にエンコードして同期する (セッション内で安定)。
- クライアント専用コードは `client/` パッケージ + `DistExecutor`/`@EventBusSubscriber(Dist.CLIENT)` に隔離。

### 安全策

- 放射線・爆発は**サーバー側でのみ**判定する。
- マルチブロックは `StructureTracker` (controller が lazyTick でスキャン) で判定し、
  NBT に組み立て状態を保存。破壊時は全構成ブロックを撤去。
- メルトダウンは「炉の温度 > 閾値」かつ「冷却不足」の AND 条件でのみ発生させる。

---

## 8. アセット方針

- テクスチャは `tools/gen_assets.py` (Pillow) で 16x16 PNG を手続き生成。
  - パレット: brass, copper, olive, gunmetal, steel, lead, uranium, hazard yellow/black, graphite。
  - 種類: `ingot`, `nugget`, `dust`, `plate`, `rod`, `gem`, `block`, `casing`, `ore`, `fluid_still/flow`。
- モデル / blockstate / レシピ JSON も同スクリプトで生成し、`src/main/resources` にコミットする
  (生成器と出力の両方をバージョン管理し、レビュー可能にする)。
- 言語ファイル: `en_us.json` と `ja_jp.json` を必ず両方用意する。

---

## 9. ロードマップ (初版見送り)

1. PWR / 加圧水型炉、Watz 発電 (蒸気タービンの多段化)
2. 核融合炉 (シュラビジウムプラズマ)
3. ミサイル (弾道 / 巡航、目標座標指定、迎撃)
4. 防護服のアップグレード (Desh 製)
5. Ponder シーン (Create の教則システム)
6. JEI/EMI 連携 (カスタムレシピ型のカテゴリ表示)

---

## 10. ライセンス・帰属

- 本 Mod のコードとアセットは MIT。`LICENSE` を参照。
- HBM's Nuclear Tech Mod は**題材のオマージュ**であり、コード・テクスチャ・名称の流用は行わない。
- 「Create Nuclear」は別作者の別 Mod であり、本 Mod とは無関係。コード・資産の流用は一切ない。
