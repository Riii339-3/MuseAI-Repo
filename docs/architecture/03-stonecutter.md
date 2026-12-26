# Stonecutter 構成案（提出物 6）

仕様書 §4 への回答。`[DOC]` https://stonecutter.kikugie.dev/wiki/start/

---

## 1. Stonecutter の確認できた仕様 `[V]`

公開ドキュメントと公開テンプレートから確認した事実。

- `settings.gradle.kts` で**バージョン（ノード）を宣言**し、1 ノード = 1 サブプロジェクト
  （例 `:1.21.4-fabric`）
- `stonecutter active "<node>"` で「**編集対象のバージョン**」を切り替える
  （`./gradlew "Set active project to 1.21.4"`）。`src/` は常に 1 つのソースツリー
- バージョン分岐はコメント条件 `//? if >=1.21.11 { ... }` で書く。ビルド時に該当行が残る/消える
- `constants.match(...)` で「ローダー名」などの定数をノードから導出できる
- ノードごとに `build.gradle.kts` を持てるため、**Fabric Loom と NeoForge ModDevGradle を
  同一ビルド内の別ノードで共存**させられる（公開テンプレートで実績あり）
- 26.1 以降は**難読化解除**のため remap が不要になる（テンプレートは Loom の remap 有無を
  バージョン境界で切り替えている）
- 生成物を「配布用 jar」にするには `remapJar`（remap あり）/ `jar`（remap なし）を切り替える

---

## 2. 本プロジェクトの制約

| 制約 | 内容 |
|---|---|
| Java ツールチェーン | 17 / 21 / 25 の **3 系統** |
| ビルドツール | ForgeGradle(Forge 1.20.1) / Fabric Loom / NeoForge ModDevGradle |
| マッピング | 1.20.1・1.21.1 は remap 必要。26.x は不要 |
| 描画 API | バージョンごとに別物（`phase0/04-minecraft-platforms.md` §3.2） |

**プラグインのバージョンはビルド全体で 1 つ**という Gradle の制約がある。
Loom 1.19（26.4 系推奨）が 1.20.1 を扱えるかは未確認 `[U]`。
これがツリー分割の判断基準になる。

---

## 3. 推奨構成：2 ツリー + 共通コア

```
/  (Gradle ルートは持たない。3 つの独立ビルド)
├── core/                     # 純 Java 17。Minecraft 非依存。1 回だけビルド
│   └── build.gradle.kts      # Java 17 toolchain, JUnit 5
├── native/                   # Rust workspace（03 章の crate 群）
└── mc/
    ├── tree-legacy/          # Tree A: 1.20.1 Forge のみ
    │   ├── settings.gradle.kts
    │   └── versions/1.20.1-forge/
    └── tree-main/            # Tree B: 残り 6 ノード（計 7）
        ├── settings.gradle.kts
        ├── stonecutter.gradle.kts
        ├── src/               # ★共通ソース（Stonecutter のアクティブツリー）
        └── versions/
            ├── 1.20.1-fabric/
            ├── 1.21.1-fabric/
            ├── 1.21.1-neoforge/
            ├── 26.1.2-fabric/
            ├── 26.1.2-neoforge/
            └── 26.4.1-fabric/
            # 26.4.1-neoforge は D-07 により実装しない（将来の実装想定）
```

### 3.1 なぜ 1.20.1 Forge を分離するか

- Forge 1.20.1 は **ForgeGradle** を使う。Loom / ModDevGradle との同居は
  プラグイン競合とランタイム依存の衝突が起きやすい
- Java 17 で最も古く、Mixin のバージョンも異なる
- 1 ノードしかないため、Stonecutter で管理する利点が小さい（**単独ビルドで十分**）

### 3.2 なぜ Tree B に 6 ノードをまとめるか

- Loom / ModDevGradle は**ノード単位で適用**できるため共存可能 `[V]`
- 1.20.1 Fabric と 26.4.1 Fabric を同じ Loom で扱えるかが唯一のリスク `[U]`
  - **Phase 1 の最初に検証する。** 不可なら Tree B を
    「B1: 1.20.1/1.21.1」「B2: 26.x」に分割する（この分割は後からでも可能な構造にする）

### 3.3 共通コア（`core/`）を分ける理由

これが本構成の要である。

- Minecraft 非依存のロジック（BEE モデル、プロトコル定義、設定、Adapter インターフェース、
  ライセンスメタのデータクラス）を **`:core` に隔離**する
- `:core` は **Java 17 バイトコード** で 1 回だけビルドし、7 環境すべてが同じ jar を参照する
  - Java 21/25 の言語機能は `:core` では使えない（トレードオフとして明示的に受容）
  - これは仕様書 §4.4「可能な限り単一の実装を全環境で利用する」の最も強い形
- 各ノードは `:core` の jar を `implementation(files(...))` または composite build で参照

```
core の依存: JDK のみ + JUnit（テスト）
core が持つもの:
  - io.github.riiimc.basismc.api.*        (Adapter インターフェース)
  - io.github.riiimc.basismc.bee.model.*  (Connector/Section の DTO)
  - io.github.riiimc.basismc.license.*    (ライセンスメタ・ポリシー)
  - io.github.riiimc.basismc.config.*     (設定スキーマ)
  - io.github.riiimc.basismc.nativebridge.*(JNI 宣言)
core が持たないもの:
  - Minecraft のクラス参照（一切）
  - レンダリング・ワールド・エンティティ
```

> **`:core` に Minecraft の型が混入したら CI で落とす**（`jdeps` で `net.minecraft` 参照を検査）。

---

## 4. ソースレイアウト（Tree B の `src/`）

```
src/
├── main/java/io/github/riiimc/basismc/
│   ├── BasisMCMod.java              # 共通エントリ（Loader Adapter 経由で初期化）
│   ├── platform/                    # Version Adapter 実装
│   │   ├── v12001/ ...              # //? if <1.21
│   │   ├── v12101/ ...
│   │   └── v26x/   ...
│   ├── loader/                      # Loader Adapter 実装
│   ├── render/                      # 描画（バージョン差が最も大きい）
│   ├── avatar/                      # 意味変換・状態管理（共通）
│   └── mixin/                       # Mixin（対象クラス名がバージョンで異なる）
└── main/resources/
```

バージョン条件の例:

```java
//? if >=1.21.11 {
import net.minecraft.resources.Identifier;
//?} else {
/*import net.minecraft.resources.ResourceLocation;
*///?}
```

> Stonecutter の条件コメントは**行単位**で評価される。`/* */` によるフォールバック表記を
> 正しく扱うため、`stonecutter active` を切り替えた後は**必ずビルドして確認する**運用にする。

---

## 5. Stonecutter の限界と運用ルール

| 限界 | 運用ルール |
|---|---|
| 「アクティブバージョン」以外のソースは編集しづらい | コミット前に `Reset active project` を実行（公開テンプレートの推奨手順） |
| バージョン分岐が増えると可読性が落ちる | **分岐は Adapter 内に限定**。`render/` 以外で `//? if` を書いたらレビューで理由を確認 |
| リソース（`assets/`）の差 | `filters` で対象を絞る。生成は Gradle タスクで行う |
| 7 ノードのビルド時間 | CI で**ノード並列ビルド**。キャッシュ（`gradle/actions/setup-gradle`）を必須にする |
| 依存の解決（26.x は Modrinth/Maven の供給が薄い） | ノードごとに `gradle.properties` でバージョンを固定 |

---

## 6. バージョン定数の管理

ノードから導出する定数（`stonecutter.gradle.kts`）:

```kotlin
stonecutter parameters {
    constants.match(node.metadata.project.substringAfterLast('-'), "fabric", "neoforge", "forge")
    // 追加: MC 系列
    constants["mc_series"] = when {
        node < "1.21"  -> "\"legacy\""
        node < "26"    -> "\"modern1\""
        else           -> "\"modern2\""
    }
}
```

これにより Java 側で `//? if mc_series == "modern2"` のような読みやすい条件が使える。

---

## 7. 成果物の構成

| ノード | 成果物 | 備考 |
|---|---|---|
| 1.20.1-forge | `basismc-1.20.1-forge.jar` | ForgeGradle |
| 1.20.1-fabric | `basismc-1.20.1-fabric.jar` | remap 済み |
| 1.21.1-fabric / neoforge | 〃 | remap 済み |
| 26.1.2-fabric / neoforge | 〃 | **remap なし** |
| 26.4.1-fabric | `basismc-26.4.1-fabric.jar` | **remap なし** |
| ~~26.4.1-neoforge~~ | — | **D-07 により実装しない**（将来の実装想定） |

- すべての jar に**同一のネイティブライブラリ**（`native/` の成果物）を同梱
- jar 内の `basismc-native.version` と Rust 側 `ABI_VERSION` を一致させる（`02-java-native-bridge.md` §8）

---

## 8. 決定事項（承認済み 2026-12-24）

**D-07 承認**: 本構成（Tree A = 1.20.1 Forge 分離 / Tree B = 6 ノード / `core` 分離）。

ただし**利用者による修正**が入った。

> 26.4.1 NeoForge を将来の実装想定とし今回は実装しない。26.3 へのフォールバックも行わない。

**結果**:

| 項目 | 決定 |
|---|---|
| 実装ノード数 | **7**（Tree A: 1 + Tree B: 6） |
| 26.4.1 Fabric | ✅ 実装する |
| 26.4.1 NeoForge | 🕒 実装しない（将来の実装想定として文書化のみ） |
| 26.3（全ローダー） | ❌ 対象外。**フォールバックしない** |

**将来 26.4.1 NeoForge を追加するときの作業**（記録）:

1. Tree B に `26.4.1-neoforge` ノードを追加（ModDevGradle の 26.4 系）
2. 26.4.1 NeoForge がベータを脱したかを再評価（`26.4.1.5-beta` 時点）
3. 機能マトリクス（`04-commonization.md` §5.2）に列を追加し、全項目を検証
4. **既存 7 ノードに影響が出ないこと**を CI で確認

> この構造は「ノードを 1 つ足すだけ」で済むように設計してある（`core` 分離と Adapter 化の効果）。
> 逆に言えば、**今 26.4.1 NeoForge を作らない判断が、他の 7 ノードの安定性を守っている。**

## 9. 未解決

- `[U]` 単一 Loom バージョンで 1.20.1 Fabric と 26.4.1 Fabric を両立できるか（Phase 1 で検証）
- `[U]` ForgeGradle 5 を Java 17 以外のツールチェーンと共存させる必要が生じるか
- `[U]` 26.x の依存（Fabric API / NeoForge）の Maven 座標が確定しているか

---

## 10. 実装状況（2026-12-24 時点）

設計時の「2 ツリー案」を、実装では **3 ツリー** に分けた。理由は Stonecutter のブランチ
（`common` / `fabric` / `forge` / `neoforge`）が **全バージョンに対して同じローダープロジェクトを
作る**ためで、ローダーの集合が異なるバージョンを 1 ツリーに同居させると、
「作らないノード」が出来てしまう（D-07 の「対応を宣言しない」と衝突する）。

| ツリー | バージョン | ブランチ | Java | 理由 |
|---|---|---|---|---|
| `mc/tree-main` | 1.21.1, 26.1.2 | common / fabric / neoforge | 21 / 25 | 両ローダーが揃う 2 バージョン |
| `mc/tree-legacy` | 1.20.1 | common / fabric / forge | 17 | Forge（ForgeGradle 世代）+ 難読化あり |
| `mc/tree-2641` | 26.4.1 | common / fabric | 25 | NeoForge が beta のみのため fabric 専用 |

### 10.1 実装で得られた知見（設計に反映すべき事項）

- **Stonecutter 0.9.8 は Gradle 実行に Java 21 以上を要求する。** 1.20.1（Java 17）でも
  Gradle 自体は 21 で動かし、コンパイルは toolchain で 17 にする必要がある。
  CI では `setup-java` に 17 と 21 を入れ、`org.gradle.java.installations.fromEnv` で
  ツールチェーンを解決している。
- **`architectury {}` のプラットフォーム指定は `loom.platform=<loader>` を
  `<loader>/versions/<ver>/gradle.properties` に置く**（バージョンごと、ローダーごと）。
- 依存バージョンはメタデータから実測できる（`docs/reference/target-versions.md`）。

### 10.2 未解決（設計の見直し候補）

- 3 ツリーに **同じ `common` ソースを複製している**。Phase 1 では数ファイルなので許容したが、
  実装が増える前に `core/`（Minecraft 非依存・1 回ビルド）へ寄せる必要がある。
  本格的な共通コードを書き始める **Phase 2 着手前**に方針を確定させる。
