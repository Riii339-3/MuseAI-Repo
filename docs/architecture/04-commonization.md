# 全バージョン・ローダー共通化方針（提出物 7）

仕様書 §4.2 の論理層を、実際のコード配置と依存規則に落とす。

---

## 1. 層構造と依存規則

```
        ┌──────────────────────────────────────────┐
        │ Loader Entry (Forge/NeoForge/Fabric)      │  ← ノード固有・極小
        ├──────────────────────────────────────────┤
        │ Loader Adapter (interface + 実装)         │  ← ノード固有
        ├──────────────────────────────────────────┤
        │ Minecraft Version Adapter (interface+実装)│  ← ノード固有
        ├──────────────────────────────────────────┤
        │ Common Minecraft 層 (Adapter 経由のみ)     │  ← ★共通ソース
        ├──────────────────────────────────────────┤
        │ core (純 Java 17、MC 非依存)               │  ← ★完全共通（1 ビルド）
        ├──────────────────────────────────────────┤
        │ Native (JNI)                              │  ← 完全共通（1 ビルド）
        └──────────────────────────────────────────┘
```

**依存規則（CI で機械的に検査する）**

| 規則 | 検査方法 |
|---|---|
| `core` は `net.minecraft` / loader API を参照しない | `jdeps` / クラス定数プール走査 |
| Common MC 層は Loader API を直接呼ばない | 禁止 import リストを gradle タスクで検査 |
| Common MC 層は Version 固有クラスを直接 import しない | 同上（`platform/v*` の import 禁止） |
| `//? if` は Adapter と Mixin 以外では書かない | 変更レビュー + lint スクリプト |

---

## 2. 各層の責務と中身

### 2.1 `core`（純 Java 17）

Minecraft を一切知らない。**全 7 環境で同一バイナリ**。

| パッケージ | 内容 |
|---|---|
| `bee.model` | Connector / Section の DTO（Native から受け取る JSON のマッピング） |
| `bee.policy` | サイズ上限、Platform 選択規則、検証（純粋関数） |
| `license` | `Authorship`、表示用メタ、警告判定 |
| `config` | 設定スキーマと既定値、バリデーション |
| `nativebridge` | `native` メソッド宣言、ハンドル型、エラーコード |
| `api` | **Adapter インターフェース定義**（下記） |

### 2.2 Adapter インターフェース（`core.api`）

```java
public interface PlatformAdapter {
    String mcVersion();               // "1.20.1" 等
    String loaderName();              // "forge" | "neoforge" | "fabric"

    EntityRenderHook entityRender();  // アバター描画フック
    PlayerStateAccess playerState();  // UUID/位置/ワールド情報
    LifecycleHooks lifecycle();       // 初期化・ワールド参加・退出
    ClientServerHooks net();          // Mod データ送受信（capability negotiation）
    ShaderCompat shaderCompat();      // Iris / Oculus / なし
}
```

`core` はこのインターフェースだけを見る。実装は各ノードの `platform/vXXX` / `loader/XXX`。

### 2.3 Common Minecraft 層

- アバターの状態機械（未ロード → 取得中 → ロード済み → 解放待ち）
- 他プレイヤーのアバター割り当て
- 設定 UI のロジック（画面自体は Version Adapter の描画 API を使う）
- BEE の取得指示とキャッシュ方針
- **描画の「何を描くか」**（頂点バッファの生成指示まで。実際の GL 呼び出しは Adapter）

### 2.4 Version Adapter

| 吸収する差分 | 例（`phase0/04-minecraft-platforms.md` §3.2） |
|---|---|
| エンティティ描画 | 1.21.2+ の render state ベース / 26.1+ の extract 分離 |
| 識別子クラス | `ResourceLocation`（〜1.21.10）→ `Identifier`（1.21.11+） |
| GUI 描画 | `GuiGraphics`（〜26.0）→ `GuiGraphicsExtractor`（26.1+） |
| 深度 | 26.2+ の反転深度 |
| レンダラ登録 | 26.4 の `BuiltInClientRegistries` |
| GameTest API | バージョンごとに差 |

### 2.5 Loader Adapter

| 吸収する差分 | Forge 1.20.1 | NeoForge 1.21.1/26.x | Fabric |
|---|---|---|---|
| Mod 初期化 | `@Mod` + FMLJavaModLoadingContext | `@Mod` + 新イベントバス | `ModInitializer` |
| ネットワーク | `SimpleChannel` | `PayloadRegistrar` | `PayloadTypeRegistry` |
| クライアントコマンド/キー | `RegisterKeyMappingsEvent` | 〃 | `KeyBindingHelper` |
| 設定画面 | `ConfigScreen` | `IConfigScreenFactory` | ModMenu（任意） |

---

## 3. 共有できないもの（正直な線引き）

以下は**共通化しない**。無理に共通化すると壊れやすい。

| 項目 | 理由 |
|---|---|
| Mixin のターゲット指定 | クラス名・メソッド名がバージョンで変わる（26.1 で大規模改名） |
| エンティティ描画のフック | 抽象化がバージョン差を吸収しきれない |
| Shader Pack 連携 | Iris / Oculus で API が別 |
| VR 描画のフック | バージョン差 + Vulkan/OpenGL 差 |
| Screen / Widget 実装 | GUI API が変わり続けている |

これらは「Adapter インターフェースを共通化し、実装をバージョンごとに書く」。
**インターフェースは共通、実装は固有**という原則を守る。

---

## 4. Mixin の共通化戦略

```
mixin/
├── common/            # 全バージョン共通の Mixin（対象が安定しているもの）
│   ├── MinecraftMixin.java
│   └── ...
├── v1_20/             # //? if <1.21
├── v1_21/             # //? if >=1.21 && <26
└── v26/               # //? if >=26
```

- `mixins.basismc.json`（または `.json5`）を**ノードごとに生成**する Gradle タスクを置く
- 対象クラスの安定性が低いものは、そもそも Mixin を使わない設計を優先する
  （例: 描画は Mixin ではなく公式のイベント/API で差し込めないか先に検討する）

> 仕様書 §4.3「バージョン固有の Mixin やイベント処理が必要な場合も、可能な限り共通インターフェースを
> 介して利用する」に対応。Mixin は**最後の手段**とし、公式 API を優先する。

---

## 5. 機能差を作らないための定義（D-08 により確定）

仕様書 §4.4 の適用範囲は、**D-08（承認済み）**により次のとおり確定した。

> 適用範囲は **「ユーザー側」と「BasisMC の独自 API」** とする。
> ユーザー側では**制約による差分を除き**、すべてのローダー・バージョンで同じように見える。
> API も同じ。

| 層 | 要求 | 検証方法 |
|---|---|---|
| **ユーザー観測面**（表示・操作・設定項目・挙動・エラーメッセージ） | **完全一致**（制約による差分を除く） | 機能マトリクスを CI で全 ✓ |
| **BasisMC 公開 API**（`io.github.riiimc.basismc.api.*`） | **完全一致** | API 差分検査（バイトコード比較）を CI に常設 |
| 内部実装（Adapter 実装、Mixin、描画フック） | 差を許容 | — |

### 5.1 「制約による差分」の定義

次のいずれかに該当する場合のみ、差分を許容し、かつ**必ず文書化する**。

1. **対象 Mod が存在しない**（例: 1.20.1 Forge に Iris が無く Oculus + Embeddium になる）
2. **Minecraft 側に API が無い／改名された**（例: `GuiGraphics` → `GuiGraphicsExtractor`）
3. **ハードウェア／ドライバ制約**（例: Vulkan 非対応 GPU で OpenGL にフォールバック）
4. **VR Runtime が機能を提供しない**（例: Quest 3 に視線追跡ハードが無い）

これらに該当しない差分は**欠陥**として扱う。
逸脱の手続きは [`../policy/basis-fidelity.md`](../policy/basis-fidelity.md) に従う。

### 5.2 機能マトリクス（7 ノード）

D-07 により 26.4.1 NeoForge は実装対象外（将来実装想定）。**26.3 へのフォールバックもしない。**

| 機能 | 1.20.1F | 1.20.1Fg | 1.21.1F | 1.21.1NF | 26.1.2F | 26.1.2NF | 26.4.1F |
|---|---|---|---|---|---|---|---|
| BEE 取得・復号 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 |
| アバター表示 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 |
| 姿勢同期 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 |
| ライセンス情報表示 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 |
| 設定画面の全項目 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 |
| Iris 系連携 | 必須 | **Oculus**※ | 必須 | 必須 | ? | ? | 必須 |
| カスタム Core Shader | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 | 必須 |

※ 制約による差分 1（Iris の Forge ビルドが存在しない）

**8 ノード → 7 ノード（表の列は 7 ノード分）に減った理由**: D-07。26.4.1 NeoForge を対象から外したため。

「?」は**未検証**。**未検証を「対応」と宣言しない**（仕様書 §12）。
Phase 1〜4 で検証して「必須」に置き換える。

### 5.3 API 一致の検査方法

- `core` の `api` パッケージを**公開 API の唯一の定義**とする
- 各ノードのビルド成果物から `api` パッケージのクラスシグネチャを抽出し、
  ノード間で**完全一致**することを CI で検証する（`javap` の出力を正規化して比較）
- 不一致は失敗。Adapter の実装差異は `api` の外に置く

> これが「API も同じ」という D-08 の要求を機械的に担保する唯一の方法である。

---

## 6. 未解決

- `[U]` 26.1.2 の Iris 供給状況（表の「?」）
- `[A]` VR 表示のスコープ（D-06）— これが決まらないと機能マトリクスが完成しない
- `[A]` バックエンド差の許容範囲（D-08）
