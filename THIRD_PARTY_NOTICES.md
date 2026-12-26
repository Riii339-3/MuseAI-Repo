# 第三者ソフトウェアに関する記載（THIRD PARTY NOTICES）

BasisMC 自身のソースコードは **MIT**（[`LICENSE`](LICENSE)）。以下はそれとは別に扱う。

## 1. 同梱しているファイル

| ファイル | 由来 | ライセンス |
|---|---|---|
| `mc/*/gradlew`, `mc/*/gradlew.bat`, `core/gradlew` | Gradle Wrapper | Apache License 2.0 |
| `mc/*/gradle/wrapper/gradle-wrapper.jar`, `core/gradle/wrapper/gradle-wrapper.jar` | Gradle Wrapper | Apache License 2.0 |

Gradle Wrapper は Gradle プロジェクトの標準配布物で、Apache License 2.0 に基づいて同梱している。
ライセンス全文は https://www.apache.org/licenses/LICENSE-2.0 を参照。

## 2. ビルド時に取得するもの（同梱しない）

ビルド時に Maven リポジトリから取得するだけで、リポジトリには含めない。

- Stonecutter（`dev.kikugie.stonecutter`）
- Architectury Loom / Architectury Plugin / Architectury API（`dev.architectury`）
- Shadow プラグイン（`com.gradleup.shadow`）
- Fabric Loader / Fabric API、NeoForge、MinecraftForge
- Minecraft 本体（Mojang の EULA に従う）
- Rust クレート（aes / cbc / pbkdf2 / sha1 / sha2 / zeroize / base64 / crc32fast / serde_json）

## 3. ⚠ ビルドスクリプトの由来（公開前に解消する項目）

`mc/tree-main`、`mc/tree-legacy`、`mc/tree-2641` の Gradle 構成
（`settings.gradle`、`stonecutter.gradle`、`gradle/shared.gradle`、`common|fabric|neoforge|forge/build.gradle`）
は、公開リポジトリ **`OddHero/minecraft-mod-template`** を参考に作成した。

**同リポジトリにはライセンス表示が無い**（2026-12-24 時点で `license: null`）。
ライセンスが無いコードは「無許諾」と解釈されるため、**このまま公開するのは避けるべき**。

対処方針（次の作業で行う）:

1. `gradle/shared.gradle` などのビルドスクリプトを、Stonecutter / Architectury Loom の
   公開ドキュメントに基づいて**自作の表現で書き直す**（処理内容は同じでよいが、記述をコピーしない）。
2. 書き直し後、CI で 7 ノードのビルドが通ることを確認する。
3. 参考にした事実はこのファイルに残す（アイデアの出所を明示することは問題ない）。

> 補足: ビルドスクリプトは機能的な記述であり著作物性が低いという主張もあり得るが、
> 判断が分かれるため「書き直す」方を選ぶ。**公開してしまってからでは遅い**ため、
> 公開直後・最初の CI で検証できるタイミングで実施する。
