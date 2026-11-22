# ビルド環境とバージョン固定の根拠（P0）

最終更新: 2026-11-22 ／ CI: `build-apk.yml`（CI 緑・署名済み APK 出力）

## 1. 固定したツールチェーン

| 項目 | 固定値 | 根拠 |
| --- | --- | --- |
| JDK | 17 (Temurin) | 設計書 §1.1（AGP 8.x の要件） |
| Gradle | 8.14.8 | 8.14 系の最新安定。`distributionSha256Sum` で配布物を検証 |
| AGP | 8.13.2 | 設計書 §1.1 ◎（変更しない） |
| Kotlin | 2.3.10 | 2.3 系の最新安定（設計書 §1.1 の「同メジャー系列の最新安定版」） |
| KSP | 2.3.14 | 2.3 系の最新安定（KSP2。Kotlin コンパイラ版に非依存） |
| compileSdk / targetSdk / minSdk | 36 / 36 / 31 | 設計書 §1.1 |

## 2. 依存ライブラリ（設計書 §1.2 △ の確定結果）

| ライブラリ | 設計書 | 固定値 | 理由 |
| --- | --- | --- | --- |
| Room | 2.8.x | 2.8.5 | 2.8 系最新安定 |
| Coroutines | 1.10.x | 1.11.0 | 1.x 最新安定 |
| Serialization JSON | 1.9.x | 1.13.0 | 1.x 最新安定（Kotlin 2.3.10 と両立） |
| WorkManager | 2.11.x | **2.10.5** | 2.11 以降は AGP 9.1 要求のため AGP 8.13.2 と両立しない |
| DataStore | 1.1.x | **1.2.1** | 1.3.0 は AGP 9.1 要求。1.2.1 が両立する最新安定 |
| Biometric | 1.1.0 | **1.4.0-rc01** | 1.1.0 は既知の不具合修正が入っておらず、1.x 最新（rc）を固定 |
| Compose BOM | 最新安定 | **2025.09.00** | 2025.10 以降の BOM は AGP 9.1 要求（material3 1.5.0 が該当） |
| Activity Compose | — | 1.12.4 | 1.x のうち AGP 8.13.2 と両立する最新安定 |
| OkHttp | 5.x | **4.12.0** | 5.5.1 は AGP 9.1 要求。設計逸脱のため要確認（下記 §3） |
| quickjs-kt | 1.0.15 | 1.0.15 | 設計書 ◎。P3 で公式 README と突合 |
| acorn | 8.x | 8.19.0 | npm 公式 tarball を無改変同梱。SHA-256 を `VENDOR_HASHES.txt` に固定 |

## 3. 設計書への変更提案（要判断）

**提案 1: OkHttp を 4.12.0 に留める（推奨）**

- 事実: `com.squareup.okhttp3:okhttp:5.5.1` は AAR メタデータで AGP 9.1.0 以上を要求し、AGP 8.13.2 では
  `checkDebugAarMetadata` が失敗する（CI run 45057938413 で実際に失敗）。
- 設計書は AGP 8.13.2 を ◎ で固定しており、AGP 9 系は「採用しない」と明記している。
- したがって依存側を 4.12.0（同一メジャーではなくなりますが、`NetworkPolicy` が使う
  `Dns` / `Interceptor` / `OkHttpClient` の API は 4.12.0 に存在し、設計どおり実装可能）に留める。
- 代替案: AGP を 9.x へ上げる（設計書 §1.1 の変更が必要・R8/Kotlin の前提も変わるため非推奨）。

**提案 2: WorkManager 2.10.5 / DataStore 1.2.1 / Compose BOM 2025.09.00**

- 「同メジャー系列の最新安定版」の原則に対して、AGP 8.13.2 と両立しない最新版を避けた結果。
  設計意図（Doze 対策・設定永続化・Compose UI）には影響しない。

## 4. CI で行っている検証

1. `acorn.js` の SHA-256 と `VENDOR_HASHES.txt` の照合（不一致で失敗）
2. `testDebugUnitTest` → `lintDebug`（`abortOnError=true`）→ `assembleRelease`
3. 失敗時は重要行を `::error::` アノテーションに束ねて出力（Gradle ログは 20,000 文字超で
   切り捨てられるため、原因の全件を確実に残す目的）
4. artifact: APK / テストレポート / lint レポート / Room スキーマ / Gradle ログ

## 5. 署名

- Secrets `KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD` があるとき本番署名。
- 未登録のときは debug 署名で release をビルドし、`::warning::` を出す（現状はこちら）。
- 署名鍵は **一度作ったら変えない**（設計書 §1.6 / §4.2 の Keystore 鍵整合のため）。
