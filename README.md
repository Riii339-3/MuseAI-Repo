# Shader Core（仮称）— Minecraft独自Shader Mod

Minecraft向け独自Shader Modの実装プロジェクト。設計書（2026-12-25）に基づき、
Phase 1として**全10ターゲットの空Mod足場**を構築した段階。描画ロジックはまだ無い
（起動時にログを1行出すだけ）。

> **modId `shadercore` / 表示名 "Shader Core" は仮称。** 設計書に名称指定が無いため
> 仮に置いた。リネーム時は `common` の `ShaderCore.MOD_ID`、各ターゲットの
> modメタデータ（`fabric.mod.json` / `mods.toml` / `neoforge.mods.toml`）、
> `build.gradle` 内の `mods { shadercore { ... } }`、パッケージ
> `io.github.riiimc.shadercore` を一括置換する。

## ターゲット表（10通り）

| Minecraft | Forge | NeoForge | Fabric | Java |
|---|---|---|---|---|
| 1.20.1 | ✅ 47.4.32 | ✅ 47.1.106（最終版） | ✅ Loader 0.20.1 | 17 |
| 1.21.1 | ✅ 52.1.22 | ✅ 21.1.268 | ✅ Loader 0.20.1 | 21 |
| 26.1.2 | 対象外 | ✅ 26.1.2.130 | ✅ Loader 0.20.1 | 25 |
| 26.4.1 | 対象外 | ✅ 26.4.1.5-beta | ✅ Loader 0.20.1 | 25 |

バージョンは全て2026-12-25時点で公式MDK／公式テンプレート／公式Mavenで確認した値
（出典は調査レポート参照）。26.xでForgeを対象外とするのは設計書1.1の対象範囲判断
（Forge 26.x自体は存在する可能性が第2報で判明している）。

## 構成

```
shader-mod/
├── common/                  # Shader Engine Core の空骨格（Minecraft/ローダー非依存）
│   └── src/main/java/io/github/riiimc/shadercore/
│       ├── ShaderCore.java          # modId等の定数（仮称）
│       ├── core/ShaderEngine.java   # ライフサイクルの骨格のみ
│       └── platform/PlatformAdapter.java  # ローダー/バージョンAdapter境界
├── targets/                 # ターゲットごとの独立Gradleプロジェクト（各々wrapper付き）
│   ├── 1.20.1-forge/  1.20.1-neoforge/  1.20.1-fabric/
│   ├── 1.21.1-forge/  1.21.1-neoforge/  1.21.1-fabric/
│   ├── 26.1.2-neoforge/  26.1.2-fabric/
│   └── 26.4.1-neoforge/  26.4.1-fabric/
└── .github/workflows/build.yml   # 10ターゲット ビルドマトリクス（fail-fast: false）
```

- 各ターゲットは `sourceSets.main.java.srcDir '../../common/src/main/java'` で
  commonを共有し、ローダー固有コードは各ターゲットのエントリポイント1クラスに閉じる
  （設計書2章のAdapter分離。MixinはPhase 1では入れていない）。
- クライアント専用宣言: Fabric=`environment: "client"`＋clientエントリポイント、
  Forge=`clientSideOnly=true`、NeoForge 1.21.1以降=`@Mod(dist = Dist.CLIENT)`、
  NeoForge 1.20.1=`displayTest="IGNORE_ALL_VERSION"`。

### 設計書7章からの逸脱と理由

- **Stonecutterは採用していない。** 設計書7.1はStonecutter 0.10.1指定だが、
  公式ドキュメントサイトが2026-12-25時点で無関係な内容を返しており、
  公式の使い方（特にマルチローダー行列の公式サポート）を確認できなかったため、
  推測で組まず、Gradleのターゲット別独立プロジェクトで同等の行列を組んだ。
  公式ドキュメントが復旧・確認できたら移行を再検討する。
- 1つのGradleマルチプロジェクトではなくターゲット別独立プロジェクトにしたのは、
  プラグイン（Loomのremap/非remap分割、ForgeGradle 7、ModDevGradle/legacyforge）・
  Gradle・Javaのバージョンがターゲットごとに異なるため。第2報推奨の
  branched形（common＋ローダー別モジュール）の変形にあたる。

## ビルド方法

ローカル（ターゲットごとにJDKを切り替える）:

```sh
cd targets/1.21.1-neoforge   # 例
./gradlew build
```

CI: GitHub Actions（`.github/workflows/build.yml`）が10ターゲットを
Java 17/21/25・ターゲット別Gradleで並行ビルドする。1ターゲットの失敗が
他を止めないよう `fail-fast: false`。配布jarは各ジョブのartifactに上がる
（Forge 1.20.1は `renameJar` 出力が配布物、Fabric旧2ターゲットは `remapJar` 出力）。

注意: このリポジトリのスナップショットpushではバイナリを送れないため、
`gradle/wrapper/gradle-wrapper.jar` は含まれていない場合がある。その場合は
`gradle wrapper --gradle-version <各ターゲットのwrapper properties参照>` で再生成するか、
CIと同様にGradleを直接使う。source.zip配布版にはwrapper jarを含む。

## ターゲット別ビルド設定の要点

| ターゲット | プラグイン | Gradle | 備考 |
|---|---|---|---|
| 1.20.1-forge | ForgeGradle `[7.0,8)`＋Renamer `1.1.8+` | 9.8.2 | MDK同梱値。SRG実行時名のためRenamer必須、配布物はrenameJar |
| 1.21.1-forge | ForgeGradle `[7.0.3,8)` | 9.3.1 | MDK同梱値。再難読化なし |
| 1.20.1-neoforge | ModDevGradle legacyforge 2.0.151 | 9.2.1 | 通常MDGは21.0.x超のみ対応。NeoForge最終版47.1.106 |
| 1.21.1-neoforge | ModDevGradle 2.0.151 | 9.2.1 | NeoForge 21.1.268（stable最新） |
| 26.1.2-neoforge | ModDevGradle 2.0.151 | 9.2.1 | Gradle 9.1.0以上必須（公式）。非難読化、Parchment不要 |
| 26.4.1-neoforge | ModDevGradle 2.0.151 | 9.2.1 | NeoForgeはbetaのみ（26.4.1.5-beta）。破壊的変更あり得る |
| Fabric旧2 | Loom remap `1.20-SNAPSHOT` | 9.9.4 | Mojang公式マッピング。配布物はremapJar |
| Fabric新2 | Loom `1.20-SNAPSHOT` | 9.9.4 | 非難読化、mappings行なし、`implementation`記法 |

Fabric APIは空Modに必須ではない（公式テンプレート明記）ためPhase 1では入れていない。
描画イベントを使うPhase 2以降で追加する（バージョン候補は各 `gradle.properties` の
`fabric_api_version` に記録済み）。

## 未確認・保留事項（推測で埋めていないもの）

1. **NeoForge系のGradle wrapperピン**（9.2.1）はMDK生成物の実値未確認。
   26.1の「9.1.0以上必須」は公式確認済み。CIビルドが実証になる。
2. **legacyForgeでNeoForged版アーティファクト `1.20.1-47.1.106` を指定できるか**未確認
   （公式例はMinecraftForge版）。CIで失敗したらForge 47.4.32指定への切替か、
   公式MDK方式への変更を判断する。
3. **Fabric Loom `1.20-SNAPSHOT`** は公式テンプレート現行値だがSNAPSHOTのため
   内容が変わりうる。CIで解決された実バージョンを記録して固定を検討する。
   1.21.1／26.1.2 Fabricのwrapper 9.9.4は両端ターゲットでのみ直接確認済み。
4. ForgeGradle／Renamerの範囲指定（`[7.0,8)` 等）はMDK原文通りだが、
   ビルド時点の最新に解決される。再現性が必要なら実測値を固定する。
5. `@Mod` 等のimportパッケージは第三者情報で一貫しているが公式ソースでの
   直接確認が一部未了（NeoForge系）。コンパイルが実証になる。
6. 旧FabricターゲットでGradle JVM自体に必要なJava（コンパイルrelease 17/21とは別）は
   未確認。CIはターゲット別Javaで回すため、失敗したらJDK切替方針を見直す。
7. 起動・描画テストは未実施（Phase 1はビルド足場まで）。各ターゲットの
   `runClient` 起動確認は次工程。

## 調査レポート

設計書と調査結果はプロジェクト外の `research_notes/shader-mod/` にある
（設計書 `DESIGN-2026-12-25.md`、第2報 `RESEARCH2-2026-12-25.md`、
Phase 1バージョン確定 `phase1-versions-{fabric,neoforge,forge}.md`）。
