# 対象 Minecraft／ローダー／Mod 互換の実測（2026-12-24 時点）

仕様書 §2.1 の対象環境を、**実際に配布されているもの**として確認した結果。
Minecraft 26.x 系は変動が速いため、**すべてに日付を付ける**。実装着手時に必ず再確認すること。

---

## 1. バージョン体系の変更（重要な前提）

`[REL]` Minecraft 公式（2025-12-02 発表）および Minecraft Wiki

- 2026 年以降、Java Edition は **`年.ドロップ番号.ホットフィックス`** 形式
- **`1.22` は存在しない。** 旧体系の最後は `1.21.11`（2025-12-09）
- Java のホットフィックスは 3 桁目（`26.1.1`, `26.1.2`, `26.4.1`）

| ドロップ | Java | リリース日 | 主な変更 |
|---|---|---|---|
| Tiny Takeover | 26.1 / 26.1.1 / 26.1.2 | 2026-03-24 / 04-01 / 04-09 | **Java 25 必須**、**難読化解除**、`GuiGraphics`→`GuiGraphicsExtractor` |
| Chaos Cubed | 26.2 | 2026-06-16 | **実験的 Vulkan レンダラ**、反転深度バッファ、フレンドリスト |
| Wilderness Bound | 26.3 | 2026-09-15 | Vulkan の性能修正 |
| Deep Freeze | 26.4 / 26.4.1 | 2026-12-08 / 12-17 | **Vulkan を既定にする方針** |

→ 仕様書の対象 `26.1.2` と `26.4.1` は、いずれも**実在する正式リリース**である [V]。

---

## 2. 対象マトリクス

| # | Minecraft | ローダー | Java | リリース状況 | マッピング | 備考 |
|---|---|---|---|---|---|---|
| 1 | 1.20.1 | Forge | **17** | 安定（Forge 47.x 系） | Mojang mappings + remap | 最古。Iris 非対応 |
| 2 | 1.20.1 | Fabric | **17** | 安定 | intermediary + remap | |
| 3 | 1.21.1 | NeoForge | **21** | 安定（21.1.x） | Mojang mappings + remap | Mod 最大勢力の LTS |
| 4 | 1.21.1 | Fabric | **21** | 安定 | intermediary + remap | |
| 5 | 26.1.2 | NeoForge | **25** | Architectury 20.x が 26.1.2 要求 | **難読化解除（remap 不要）** | 26.1/26.1.1 は対象外とされる |
| 6 | 26.1.2 | Fabric | **25** | 安定 | **Mojang 名（remap 不要）** | |
| 7 | 26.4.1 | NeoForge | **25** | **ベータ**（26.4.1.0 〜 26.4.1.5-beta） | 難読化解除 | ❌ **実装対象外**（D-07）。26.3 代替もしない |
| 8 | 26.4.1 | Fabric | **25** | 安定（loader 0.20.1 / Fabric API 0.170.1+26.4.1） | 難読化解除 | |

### 2.1 確認できた事実

- `[V]` Java 要件: 1.20.1=17 / 1.21.x=21 / 26.x=25。**1.20.1 と 26.x で 8 世代差**
- `[V]` 26.1 以降は**難読化解除された jar** が出荷される（Yarn / Parchment は 26.x に存在しない）
- `[REL]` 26.4.1 の NeoForge はベータ表記（`-beta` は「破壊的変更がまだ許される」の意味）
- `[REL]` 26.4 系の推奨ビルド環境: Fabric は Loom 1.19 + Gradle 9.8.0、NeoForge は ModDevGradle 2.0.150 + Gradle 9.2.1
- `[P]` Forge 1.20.1 の正確な推奨ビルド番号（47.3.x 系と記憶しているが**本調査で一次確認していない**）

### 2.2 未確認

- `[U]` 26.1.2 向け Iris/Sodium の有無
- `[U]` Forge 1.20.1 + Stonecutter の組み合わせ実績（公開例はあるが、本件の構成では未検証）
- `[U]` 各バージョンで GameTest / Client Smoke Test を CI 上で実行できるか

---

## 3. 描画環境の変動（非常に重要）

### 3.1 Vulkan 化

`[REL]` 26.2 公式リリースノート / 26.4 Snapshot 情報

| 項目 | 内容 |
|---|---|
| 26.2 | Vulkan バックエンドが**実験的**に搭乗。Vulkan 1.2 + dynamic rendering + push descriptors が要件 |
| 設定 | Options → Video Settings → **Graphics API**（Default / Prefer Vulkan / Prefer OpenGL） |
| 26.4 | **Vulkan を既定にする方針**（Snapshot 9 で「実験的」表記を外す） |
| 深度 | 26.2 で**反転深度バッファ**（reversed-Z）に変更 |
| macOS | MoltenVK 経由で Metal に変換 |
| 影響 | 「OpenGL で描画する Mod は影響を受ける」と Mojang が明記 |

**BasisMC への意味**:
- 1.20.1 / 1.21.1 = OpenGL 前提
- 26.1.2 = OpenGL が既定（Vulkan はまだ実験的）
- 26.4.1 = **Vulkan が既定になり得る**
→ 単一の描画実装で 7 環境を賄うことは不可能。**描画バックエンドを Adapter 化する設計が必須**（D-04）。

### 3.2 描画 API の継続的変更

`[REL]` Stonecutter のバージョン別変更一覧

- 1.21.2/1.21.3: エンティティ描画が「抽出された state」ベースに変更
- 1.21.6〜1.21.8: GUI/HUD/チャンクで extract→draw 分離
- 1.21.9/1.21.10: World/BlockEntity/Entity/Particle 描画が render state ベースに
- 1.21.11: `ResourceLocation` → `Identifier` 改名、描画パイプラインの更なる変更
- 26.1: `GuiGraphics` → `GuiGraphicsExtractor`、`render` → `extract` 系への改名
- 26.4: クライアントレジストリ（`BuiltInClientRegistries`）でレンダラ登録

→ **エンティティ描画フックの実装はバージョンごとに別物**になる。ここは Version Adapter に閉じ込める
（`architecture/04-commonization.md`）。

---

## 4. 互換対象 Mod の実測

### 4.1 Iris / Sodium

| MC | Iris | Sodium | 備考 |
|---|---|---|---|
| 1.20.1 Fabric | Iris（Fabric 版が存在） | Sodium 0.6.x 系 | `[P]` |
| 1.20.1 **Forge** | **Iris 非対応。Oculus を使用** | **Embeddium** | Iris と Embeddium は併用不可 `[REL]` |
| 1.21.1 Fabric/NeoForge | Iris 1.8.14-beta.1 | Sodium 0.8.13 | `[REL]` |
| 26.3 | Iris 1.12.3 | Sodium 0.9.3 | `[REL]` |
| **26.4 / 26.4.1** | **Iris 1.12.5** | **Sodium 0.9.4** | `[REL]` |

**決定的な事実** `[REL]`: **Iris は Vulkan 非対応**（26.2 対応時に「Vulkan is not supported」と明記）。
Sodium 0.9.0 が Vulkan の実験的対応を持つが、Iris 側が追随していない。

→ **「Iris 互換」と「Vulkan 描画」は現時点で排他**。26.4.1 で Vulkan が既定になると、
シェーダーパック利用者は OpenGL に固定することになる。BasisMC は両方に同時対応できない。

### 4.2 その他の対象 Mod

| Mod | 状態 |
|---|---|
| Embeddium | 1.20.1 Forge 系。Iris(NeoForge) と併用不可 `[REL]` |
| Oculus | 1.20.1 Forge の Iris 移植。1.20.1 以降のビルドは無い `[REL]` |
| VulkanMod | **未調査** `[U]`。26.x の公式 Vulkan と競合する可能性が高い |
| Voxy / Roxy / Super Resolution | **未調査** `[U]` |
| VR 関連 Mod（Vivecraft 等） | **未調査** `[U]`。仕様書どおり必須依存にしない |

---

## 5. バージョン間の機能差について（仕様書 §4.4 との衝突）

仕様書 §4.4 は「バージョン間で機能差を作らない」を目標に掲げる。しかし実測の結果、
**次の差は避けられない**。

| 差 | 理由 | 対応 |
|---|---|---|
| 描画バックエンド | 26.4.1 で Vulkan が既定 | Adapter 化。機能（＝アバターが出る）は同じ、実装経路が違う |
| Shader Pack 連携先 | 1.20.1 Forge は Oculus 系のみ | Adapter 化。**「Iris 互換」の定義をバージョンごとに明記** |
| VR 描画 | 1.20.1 と 26.4.1 で描画フックが別物 | Adapter 化 |
| ローダー API | Forge 47.x と NeoForge 26.x は別 API | Loader Adapter |

→ **「ユーザーから見た機能」は同一に保ち、「実装経路」は Adapter で吸収する**という解釈で §4.4 を満たす。
この解釈の承認を **D-08** で求める。

---

## 6. 26.4.1 NeoForge ベータの扱い — 決定済み（D-07）

- `[REL]` 2026-12-24 時点で NeoForge 26.4.1 は **ベータ**（`26.4.1.5-beta`）
- 仕様書は 26.4.1 NeoForge を対象に含めている

**決定（利用者指示 / 2026-12-24）**:

> 26.4.1 NeoForge を**将来の実装想定**とし今回は実装しない。**26.3 へのフォールバックも行わない。**

| 対象 | 状態 |
|---|---|
| 26.4.1 Fabric | ✅ 実装する |
| 26.4.1 NeoForge | 🕒 実装しない（将来の実装想定） |
| 26.3（全ローダー） | ❌ 対象外 |

**運用上の義務**: 26.4.1 NeoForge が使えないことを **README とリリースノートに明記**する。
「対応していない」ことを黙っていると、利用者は対応済みと誤認する（仕様書 §12 の趣旨）。

**将来実装する場合の前提**: ベータを脱していること、既存 7 ノードに影響しないこと。
手順は `architecture/03-stonecutter.md` §8 に記録済み。

---

## 7. 残っている課題

- `[U]` 7 環境すべてでの実ビルド検証（Phase 1 の最初の作業）
- `[U]` VR 関連 Mod の現状（Vivecraft の対応バージョン、OpenXR 対応 Mod の有無）
- `[U]` VulkanMod と公式 Vulkan の関係（26.x では不要になる可能性）
- `[U]` 26.1.2 の Iris/Sodium 供給状況
