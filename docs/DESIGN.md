# Muse Runtime 詳細設計書（ブループリント）v1.0

作成日: 2026-11-23 ／ 実装担当: Muse AI ／ 本書は設計のみ（実装コード全文は含まない。コードは最小限のインターフェース定義のみ）

## 0. 設計思想と全体像

### 0.1 設計原則

1. **信頼境界**: スプレッドシート・GAS・通信路は常に非信頼。実行してよいのは「ユーザーが承認したバイト列と完全一致するもの」だけ。
2. **Fail-closed**: 判定不能・検証失敗・未知API・予期せぬ例外は、すべて「実行しない」側に倒す。
3. **Capability方式**: 静的解析は早期拒否と承認画面の説明用。真の強制は実行時に行い、承認済み権限のAPIだけをJSへ注入する。難読化で静的解析をすり抜けても、注入されていないAPIは存在しないので権限は増えない。
4. **不変リビジョン**: コードは上書きしない。内容が1文字でも違えば新リビジョンとして追加し、再承認を要求する。
5. **単一情報源**: 関数名→Tierの対応は `BridgeRegistry` の1か所だけで定義する。静的解析・実行時ゲート・承認UI・本書の表は、すべてそこから導く。
6. **承認の自動化防止**: 承認操作は、スクリプト（特にAccessibility経由）から自動化できないこと。端末認証、FLAG\_SECURE、自アプリ画面へのa11y操作拒否で担保する。

### 0.2 NeoForge概念との対応

| NeoForge | Muse Runtime | 役割 |
| --- | --- | --- |
| DeferredRegister | `ScriptRegistrar` | 同期結果の差分（追加・更新・削除）を登録簿へ反映する |
| Registry / ResourceLocation | `script_entries` / `entry_id`（形式 `namespace:path`） | 一意キー付きの登録簿 |
| @SubscribeEvent | `triggers` テーブル | イベント種別と条件に対するリスナ登録 |
| IEventBus.post | `EventBus.post(MuseEvent)` | イベント発火→一致トリガー検索→実行キューへ |
| Event priority / cancel | `priority` 列 / 実行前ゲート失敗でキャンセル | 実行順序と中止 |
| Capability | Tier + 注入されるJS名前空間 | 付与された能力だけが使える |
| FMLCommonSetupEvent | `ON_BOOT` / `ON_SYNC_DONE` | 起動・同期完了イベント |

### 0.3 全体データフロー

```
[Google Sheet] -> [GAS WebApp JSON] -> SyncWorker / ScriptSynchronizer
  -> Ingestor（正規化 + bundle_sha256 算出）
  -> StaticAnalyzer（acorn を隔離QuickJSで実行）
  -> Room: script_revisions
       Tier0のみ        -> ACTIVE（自動承認、ハッシュ+MAC付与）
       Tier1以上        -> PENDING_APPROVAL + 通知
       禁止構文/未知API -> REJECTED_STATIC
  -> ApprovalActivity（コード全文 + 要求権限 + 端末認証）
  -> ACTIVE（approved_hash + approved_mac 付与）
  -> ScriptRegistrar -> TriggerRegistrar（ExactAlarm / Receiver / Boot）
  -> EventBus.post -> ExecutionScheduler
  -> IntegrityVerifier（再ハッシュ + MAC + status 検証）
  -> ScriptRunner（QuickJS、承認済みAPIのみ注入）
  -> Bridge -> PermissionGate -> Android OS
```

### 0.4 生存アーキテクチャ（Doze・バックグラウンド制限対策）

| コンポーネント | 設計 | 注意点 |
| --- | --- | --- |
| `MuseForegroundService` | `foregroundServiceType=specialUse`。manifestに `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` を記載。常駐通知は IMPORTANCE\_LOW。EventBusと動的登録レシーバ（画面ON/OFF、電池、ネットワーク）を保持。スクリプト実行中のみ PARTIAL\_WAKE\_LOCK（最長60秒） | `dataSync` 型はAndroid 15で実行時間制限があるため不採用 |
| `ExactAlarmScheduler` | 「次の1件」方式。全トリガーの `next_fire_at` の最小値、同期ハートビート（既定15分）、ウォッチドッグ時刻のうち最も近い1つだけをアラームに登録し、発火のたびに再計算して再登録する。時刻系トリガーは `setAlarmClock`（Doze中も確実）、それ以外は `setExactAndAllowWhileIdle` | `SCHEDULE_EXACT_ALARM` はユーザー許可制。`canScheduleExactAlarms()` を常時確認し、不可なら画面に警告 |
| `BootReceiver` | `BOOT_COMPLETED` と `MY_PACKAGE_REPLACED` でサービス起動と全アラーム再登録 | `specialUse` はBOOT\_COMPLETEDからの起動が許可される型 |
| `TimeChangeReceiver` | `TIME_SET`、`TIMEZONE_CHANGED`、`ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` で全 `next_fire_at` を再計算 | 手動時刻変更への耐性 |
| `WatchdogWorker` | WorkManager 15分周期。サービス生存、アラーム登録有無、直近同期の成否を検査し自己修復。主役はアラームで、WorkManagerは保険 | Doze中は遅延し得るため単独に頼らない |
| 電池最適化除外 | `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` をヘルスチェック画面から案内 | 初回セットアップ必須項目 |
| 強制停止対策 | 設定からの強制停止はアラームを全消去する。復帰は次回の手動起動まで不可 | ヘルスチェック画面で警告表示。OEM独自の自動起動制限の手順をREADMEに記載 |

## 1. ディレクトリ構成と使用ライブラリ

### 1.1 ビルド基盤（バージョン固定）

検証列の凡例: ◎ = 本設計作成時に一次情報（公式ページ・Maven Central掲載）で確認済み／△ = 設計者の知識ベース。△の項目は、Muse AIが初回ビルド前に各リポジトリ（Google Maven、Maven Central、Gradle Plugin Portal）で「同じメジャー系列の最新安定版」を確認して `libs.versions.toml` のみ修正する。メジャー更新は禁止。

| 項目 | 固定バージョン | 検証 | 備考 |
| --- | --- | --- | --- |
| JDK | 17（Temurin） | △ | AGP 8.x の要件 |
| Gradle | 8.14.x | △ | AGP 8.13 の最低要件は 8.13 |
| Android Gradle Plugin | **8.13.2** | ◎ | 公式リリースノートに記載。R8が Kotlin 2.3 に対応 |
| Kotlin | 2.3.0 | △ | AGP 8.13.2 が Kotlin 2.3 をサポート（◎） |
| KSP | 2.3.x（Kotlin 2.3 対応系列） | △ | Room のコード生成用 |
| compileSdk / targetSdk / minSdk | 36 / 36 / **31** | △ | minSdk 31 は `SCHEDULE_EXACT_ALARM` 導入世代に揃えて分岐を減らすため |

AGP 9系はビルトインKotlinなどの破壊的変更を伴うため採用しない（9系の安定版提供状況は未確認）。AI生成コードの初回ビルド成功率を優先して8.13.2に固定する。

### 1.2 依存ライブラリ

| ライブラリ | 座標 | バージョン | 検証 | 用途 |
| --- | --- | --- | --- | --- |
| QuickJS-KT | `io.github.dokar3:quickjs-kt` | **1.0.15** | ◎ | JSエンジン。`function` / `asyncFunction` でブリッジ公開。Maven Central掲載（2026-09-04） |
| Room | `androidx.room:room-runtime` `room-ktx` `room-compiler`（KSP） | 2.8.x | △ | 永続化。スキーマJSONをexport |
| Coroutines | `kotlinx-coroutines-android` | 1.10.x | △ | 非同期、`withTimeout` |
| Serialization | `kotlinx-serialization-json` | 1.9.x | △ | 同期JSON、manifest/trigger JSON、正規化 |
| OkHttp | `com.squareup.okhttp3:okhttp` | 5.x | △ | 同期通信と `Muse.http`（HTTPSのみ） |
| WorkManager | `androidx.work:work-runtime-ktx` | 2.11.x | △ | ウォッチドッグ、同期フォールバック |
| DataStore | `androidx.datastore:datastore-preferences` | 1.1.x | △ | GAS URL、同期設定 |
| Biometric | `androidx.biometric:biometric` | 1.1.0 | △ | 承認時の端末認証（BIOMETRIC\_STRONG / DEVICE\_CREDENTIAL） |
| Compose | `compose-bom` + `material3` + `activity-compose` | 最新安定BOM | △ | 承認画面・ログ画面 |
| acorn（vendored） | `assets/analyzer/acorn.js` | 8.x、ファイルSHA-256を `VENDOR_HASHES.txt` に固定 | △ | 静的解析のAST生成。ネットワークから取得しない |
| テスト | JUnit4、`kotlinx-coroutines-test`、`room-testing` | 最新 | △ | ハッシュ検証、静的解析、状態遷移のユニットテスト |

**採用しないもの**: Hilt/Dagger（KSP構成の複雑化を避け、`AppContainer` による手動DIとする）、Retrofit、Gson、解析・広告SDK、Zipline、`EncryptedSharedPreferences`（非推奨）。

### 1.3 ディレクトリ構成

パッケージ名は `app.muse.runtime`。単一モジュール `app` とし、パッケージで責務を分ける。

```
muse-runtime/
├─ .github/workflows/build-apk.yml
├─ gradle/libs.versions.toml
├─ gradle/wrapper/gradle-wrapper.properties
├─ settings.gradle.kts / build.gradle.kts / gradle.properties
├─ docs/DESIGN.md（本書）  README.md
└─ app/
   ├─ build.gradle.kts  proguard-rules.pro  schemas/（Room export）
   └─ src/
      ├─ main/
      │  ├─ AndroidManifest.xml
      │  ├─ assets/analyzer/ acorn.js  analyze.js  VENDOR_HASHES.txt
      │  ├─ res/xml/ accessibility_service_config.xml  network_security_config.xml
      │  ├─ res/values/strings.xml   res/drawable/ic_notification.xml
      │  └─ kotlin/app/muse/runtime/
      │     ├─ MuseApp.kt  AppContainer.kt
      │     ├─ core/
      │     │  ├─ Tier.kt  ScriptStatus.kt  EntryId.kt  MuseEvent.kt
      │     │  ├─ registry/ BridgeRegistry.kt  ApiDescriptor.kt  ScriptRegistrar.kt  TriggerRegistrar.kt
      │     │  └─ bus/ EventBus.kt  EventDispatcher.kt
      │     ├─ data/
      │     │  ├─ db/ MuseDatabase.kt  Converters.kt  entity/*.kt  dao/*.kt
      │     │  ├─ remote/ SheetApiClient.kt  SyncDtos.kt  ScriptSynchronizer.kt
      │     │  └─ repo/ ScriptRepository.kt  ExecutionLogRepository.kt  KvRepository.kt
      │     ├─ security/
      │     │  ├─ CanonicalBundle.kt  HashService.kt  KeystoreMac.kt  IntegrityVerifier.kt
      │     │  ├─ ApprovalManager.kt  PermissionGate.kt  NetworkPolicy.kt  SecurityEventLogger.kt
      │     │  └─ analysis/ StaticAnalyzer.kt  AnalyzerSandbox.kt  RuleSet.kt  AnalysisResult.kt
      │     ├─ engine/ ScriptRunner.kt  SandboxFactory.kt  ExecutionScheduler.kt  ExecutionContext.kt
      │     ├─ bridge/
      │     │  ├─ BridgeInstaller.kt  RateLimiter.kt  MuseError.kt
      │     │  ├─ tier0/ LogApi  KvApi  TimeApi  DeviceApi  NotifyApi  EventApi  AudioReadApi
      │     │  ├─ tier1/ AlarmApi  AudioApi  AppApi  TtsApi  ClipboardWriteApi
      │     │  └─ tier2/ A11yApi  HttpApi  ClipboardReadApi
      │     ├─ platform/
      │     │  ├─ service/ MuseForegroundService.kt
      │     │  ├─ alarm/ ExactAlarmScheduler.kt  AlarmReceiver.kt
      │     │  ├─ receiver/ BootReceiver.kt  TimeChangeReceiver.kt  SystemEventReceiver.kt
      │     │  ├─ work/ SyncWorker.kt  WatchdogWorker.kt
      │     │  ├─ a11y/ MuseAccessibilityService.kt  A11yNodeSerializer.kt
      │     │  └─ notification/ Notifier.kt
      │     └─ ui/ MainActivity.kt  ApprovalActivity.kt  theme/  screen/
      │        （Home / ApprovalList / ApprovalDetail / ScriptDetail / Logs / Settings / HealthCheck）
      └─ test/kotlin/app/muse/runtime/（HashServiceTest, StaticAnalyzerTest, StatusMachineTest, PermissionGateTest 他）
```

### 1.4 AndroidManifest 方針

| 区分 | 宣言 |
| --- | --- |
| 通常権限 | `INTERNET` `ACCESS_NETWORK_STATE` `VIBRATE` `WAKE_LOCK` `RECEIVE_BOOT_COMPLETED` `MODIFY_AUDIO_SETTINGS` `FOREGROUND_SERVICE` `FOREGROUND_SERVICE_SPECIAL_USE` `USE_BIOMETRIC` |
| 特別権限 | `SCHEDULE_EXACT_ALARM`（`USE_EXACT_ALARM` は使わない）、`POST_NOTIFICATIONS`、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`、`com.android.alarm.permission.SET_ALARM` |
| サービス | `MuseForegroundService`（exported=false、specialUse）、`MuseAccessibilityService`（`BIND_ACCESSIBILITY_SERVICE`、`canRetrieveWindowContent` と `canPerformGestures` を有効化） |
| 受信機 | Boot / TimeChange / Alarm は exported=false（Bootのみシステムブロードキャスト用に必要な範囲で宣言） |
| 共通 | `allowBackup=false`、`dataExtractionRules` で全除外、cleartext禁止（`network_security_config`）、起動Activity以外は exported=false。`<queries>` は `app.launch` 用に最小限 |

### 1.5 初回セットアップ（ヘルスチェック画面で全項目を可視化）

通知許可 → 正確なアラーム許可 → 電池最適化除外 → （Tier 2を使う場合）設定の「制限付き設定を許可」でアプリを許可したうえでアクセシビリティサービスを有効化 → GAS URLと同期間隔の入力。サイドロードアプリではAndroid 13以降、アクセシビリティ有効化の前に「制限付き設定を許可」が必要になる点をUIで案内する。

### 1.6 GitHub Actions 仕様（`.github/workflows/build-apk.yml`）

- トリガー: `push`（main）と `workflow_dispatch`。
- 手順: checkout → setup-java（Temurin 17）→ setup-gradle（キャッシュ有効）→ `./gradlew testDebugUnitTest lintDebug assembleRelease --no-daemon --stacktrace` → 署名済みAPKを `actions/upload-artifact` で保存。各アクションは最新メジャーを確認して固定する。
- 署名: リポジトリSecrets（`KEYSTORE_BASE64` `KEYSTORE_PASSWORD` `KEY_ALIAS` `KEY_PASSWORD`）からkeystoreを復元して署名。署名鍵を固定するのは、更新インストール時の署名一致と、後述のKeystore鍵との整合のため。
- `versionCode` は `github.run_number`、`versionName` はタグまたは日付。
- GAS URL、共有シークレットなどの秘匿値は **ビルドに埋め込まない**（BuildConfig禁止）。実行時にアプリの設定画面で入力する。
- 失敗時のログ（Gradle出力、lintレポート）もartifactとして保存する。

## 2. Room DB 設計

DB名 `muse.db`、version 1、`exportSchema=true`。**破壊的マイグレーション（`fallbackToDestructiveMigration`）は禁止**（承認履歴と監査ログが消えるため）。行の物理削除はログの保持期間管理以外で行わない。

### 2.1 ER図

```
script_entries 1 --< N script_revisions 1 --< N triggers
     |                     |
     |                     +--< N approval_records   (追記専用の監査履歴)
     |                     +--< N execution_logs 1 --< N bridge_call_logs
     +--< N script_kv      (entry単位のKVストア、リビジョンをまたいで保持)

security_events   (entry/revision を参照するがFKなし。削除されても記録を残す)
sync_state        (単一行 id=1)

script_entries.active_revision_id / latest_revision_id -> script_revisions.revision_id
```

### 2.2 テーブル定義

#### script\_entries（登録簿：DeferredRegisterの反映先）

| 列 | 型 | 制約 | 説明 |
| --- | --- | --- | --- |
| entry\_id | TEXT | PK | `namespace:path`。正規表現 `^[a-z0-9_]+:[a-z0-9_/]+$` |
| display\_name | TEXT | NN | 表示名 |
| remote\_state | TEXT | NN | `PRESENT` / `TOMBSTONED` |
| latest\_revision\_id | INTEGER | NULL, FK | 最新取得リビジョン |
| active\_revision\_id | INTEGER | NULL, FK | 現在実行対象。**1 entry につき最大1つ** |
| created\_at / updated\_at | INTEGER | NN | epoch ms |

#### script\_revisions（不変リビジョン：コードと承認情報）

| 列 | 型 | 制約 | 説明 |
| --- | --- | --- | --- |
| revision\_id | INTEGER | PK AUTOINC |  |
| entry\_id | TEXT | NN, FK RESTRICT |  |
| revision\_no | INTEGER | NN | entry内連番 |
| code | TEXT | NN | 正規化後のJS全文（UTF-8、改行LF、BOMなし、256KB以下） |
| manifest\_json | TEXT | NN | キーソート済み正規化JSON。declaredPermissions、networkAllowlist、minAppVersion、description |
| triggers\_json | TEXT | NN | 正規化トリガー定義。`triggers` テーブルの元データ |
| bundle\_sha256 | TEXT | NN | 取得時の `CanonicalBundle` のハッシュ（hex 64文字） |
| analysis\_json | TEXT | NN | 検出したAPI、禁止構文の検出結果、警告 |
| required\_tier | INTEGER | NN | 0..2（解析結果と宣言の大きい方、トリガーのTierも含む） |
| required\_permissions\_json | TEXT | NN | api\_id の昇順配列。例 `[a11y.click, alarm.schedule]` |
| status | TEXT | NN | 2.3参照 |
| status\_reason | TEXT | NULL | 拒否・停止の理由コード |
| approval\_kind | TEXT | NULL | `AUTO_TIER0` / `USER_BIOMETRIC` / `USER_DEVICE_CREDENTIAL` |
| approved\_tier | INTEGER | NULL | 承認された最大Tier |
| approved\_permissions\_json | TEXT | NULL | 承認された api\_id 配列（実行時ゲートの基準） |
| approved\_bundle\_sha256 | TEXT | NULL | 承認時点で再計算したハッシュ |
| approved\_mac | TEXT | NULL | Keystore HMAC-SHA256（base64）。データベース自体の改ざんを検出 |
| approved\_at | INTEGER | NULL |  |
| approval\_expires\_at | INTEGER | NULL | Tier 2 のみ。既定は承認から90日 |
| fetched\_at | INTEGER | NN |  |

制約: `UNIQUE(entry_id, bundle_sha256)`、`UNIQUE(entry_id, revision_no)`、`INDEX(status)`。「status=ACTIVE なら approved\_\* がすべて非NULL」はリポジトリ層（`activateRevision()` のトランザクション）で強制し、ユニットテストで保証する。

#### triggers（@SubscribeEvent 相当）

| 列 | 型 | 制約 | 説明 |
| --- | --- | --- | --- |
| trigger\_id | INTEGER | PK AUTOINC |  |
| revision\_id | INTEGER | NN, FK CASCADE |  |
| trigger\_key | TEXT | NN | リビジョン内で一意 |
| type | TEXT | NN | 2.4参照 |
| params\_json | TEXT | NN |  |
| required\_tier | INTEGER | NN | トリガー自体が要求するTier |
| priority | INTEGER | NN, default 0 | 大きいほど先に実行 |
| enabled | INTEGER | NN, default 1 | シートの enabled 列を反映（承認は維持） |
| next\_fire\_at | INTEGER | NULL | 時刻系トリガーの次回時刻 |
| last\_fired\_at | INTEGER | NULL |  |
| misfire\_policy | TEXT | NN, default FIRE\_ONCE | `SKIP` / `FIRE_ONCE`（端末停止中の取りこぼしをどう扱うか） |
| min\_interval\_ms | INTEGER | NN, default 60000 | 連打防止 |

インデックス: `(type, enabled)`、`(next_fire_at)`。

#### approval\_records（追記専用。UPDATE/DELETEのDAOメソッドを定義しない）

| 列 | 型 | 説明 |
| --- | --- | --- |
| id | INTEGER PK |  |
| entry\_id / revision\_id | TEXT / INTEGER |  |
| decision | TEXT | `APPROVED` `AUTO_APPROVED_TIER0` `REJECTED` `REVOKED` `SUSPENDED` `EXPIRED` |
| bundle\_sha256 | TEXT | 判断時点のハッシュ |
| tier / permissions\_json | INTEGER / TEXT | 判断された範囲 |
| auth\_method | TEXT | `BIOMETRIC` `DEVICE_CREDENTIAL` `NONE` |
| app\_version\_code | INTEGER |  |
| decided\_at | INTEGER |  |
| note | TEXT NULL |  |

#### execution\_logs / bridge\_call\_logs

| テーブル | 列 |
| --- | --- |
| execution\_logs | execution\_id PK、revision\_id、trigger\_id NULL、event\_type、started\_at、finished\_at NULL、outcome、error\_code NULL、message NULL（1KB以下）、bridge\_call\_count |
| bridge\_call\_logs | id PK、execution\_id FK CASCADE、api\_id、tier、args\_digest（正規化引数のSHA-256）、args\_summary（サニタイズ済み200文字。パスワード類は保存しない）、result（`OK` `DENIED` `ERROR` `RATE_LIMITED`）、at |

`outcome`: `SUCCESS` `SCRIPT_ERROR` `TIMEOUT` `MEMORY_LIMIT` `BLOCKED_STATUS` `BLOCKED_HASH` `BLOCKED_MAC` `BLOCKED_EXPIRED` `BLOCKED_PERMISSION` `INTERNAL_ERROR`。`bridge_call_logs` は Tier 1 以上の呼び出しのみ記録（Tier 0 は `bridge_call_count` の集計のみ）。保持は30日かつ直近5000件。

#### script\_kv / security\_events / sync\_state

| テーブル | 列と制限 |
| --- | --- |
| script\_kv | PK(entry\_id, key)、value TEXT、size\_bytes、updated\_at。keyは128文字以下 `[A-Za-z0-9_.:-]`、valueは1キー64KB、entry合計1MB。**KVの値はコードとして解釈しない非信頼データ**（`eval` 禁止と対になる） |
| security\_events | id PK、type（`STATIC_REJECT` `HASH_MISMATCH` `MAC_INVALID` `PERMISSION_VIOLATION` `STATUS_VIOLATION` `APPROVAL_TOCTOU` `EXPIRED` `SYNC_ANOMALY`）、entry\_id NULL、revision\_id NULL、detail、at、acknowledged |
| sync\_state | id=1 PK、last\_cursor、last\_etag、last\_success\_at、last\_attempt\_at、consecutive\_failures、last\_error。GAS URLと共有シークレットはDBに置かず、KeystoreのAES-GCM鍵で暗号化してDataStoreに保存 |

### 2.3 revision.status 定義と状態遷移

| status | 意味 | 実行 |
| --- | --- | --- |
| FETCHED | 取得済・解析前 | 不可 |
| REJECTED\_STATIC | 静的解析で拒否（禁止構文、未知API、構文エラー、サイズ超過）。終端 | 不可 |
| PENDING\_APPROVAL | Tier 1 以上で承認待ち | 不可 |
| ACTIVE | 承認済み（Tier 0 は自動）。毎回の検証を通った場合のみ実行 | 条件付き可 |
| REJECTED\_USER | ユーザーが拒否。終端 | 不可 |
| SUSPENDED | 実行時の検証失敗・権限違反で停止 | 不可 |
| EXPIRED | Tier 2 承認の期限切れ | 不可 |
| SUPERSEDED | 同じentryの新リビジョンに置換された。終端 | 不可 |
| REVOKED | リモート削除またはユーザー取消。終端 | 不可 |

```
FETCHED --解析--+-- 禁止構文 / 未知API / サイズ超過 ---------> REJECTED_STATIC (終端)
                  +-- required_tier = 0 ----------------------> ACTIVE (AUTO_TIER0)
                  +-- required_tier >= 1 ---------------------> PENDING_APPROVAL + 通知

PENDING_APPROVAL --承認(端末認証 + ハッシュ照合OK)---> ACTIVE
PENDING_APPROVAL --拒否------------------------------------> REJECTED_USER (終端)
PENDING_APPROVAL --同entryに新リビジョン到着-----------> SUPERSEDED (古い承認を防ぐ)

ACTIVE --実行時のハッシュ/MAC不一致 or 権限違反-------> SUSPENDED
ACTIVE --Tier2承認期限-------------------------------> EXPIRED --再承認--> ACTIVE
ACTIVE --新リビジョンがACTIVE化-------------------------> SUPERSEDED
SUSPENDED --再承認（現在のDB内容を再表示して再ハッシュ）--> ACTIVE
ACTIVE / PENDING_APPROVAL / SUSPENDED / EXPIRED
   --リモート削除 or ユーザー取消------------------> REVOKED (終端)
```

`StatusMachine.kt` に許可遷移表を持ち、それ以外の遷移は例外とする（ユニットテスト必須）。新リビジョンがPENDINGの間は旧ACTIVEを継続し、新リビジョンがACTIVEになった時点で旧をSUPERSEDEDにする。

### 2.4 トリガー種別

| type | params | required\_tier | 実装 |
| --- | --- | --- | --- |
| MANUAL | なし | 0 | UIから手動実行 |
| ON\_BOOT | なし | 0 | BootReceiver |
| ON\_SYNC\_DONE | なし | 0 | 同期完了時に発火 |
| AT\_TIME | atMs または atIso | 0 | ExactAlarm（1回） |
| DAILY\_AT | time (HH:mm)、days (1..7) | 0 | ExactAlarm。発火後に次回を再計算 |
| EVERY | intervalMs（900000以上） | 0 | ExactAlarm。最短15分 |
| BATTERY | below / above / charging | 0 | サービス上の動的レシーバ |
| NETWORK\_CHANGED | to（wifi / cellular / none） | 0 | ConnectivityManagerコールバック |
| SCREEN | state（on / off / unlocked） | 0 | 動的レシーバ |
| CUSTOM\_EVENT | name | 0 | `Muse.event.emit` 経由（連鎖深度上限3） |
| APP\_FOREGROUND | package | **2** | Accessibilityのウィンドウ切替イベント（他アプリの利用状況を観測するためTier 2） |

### 2.5 同期JSON仕様（GAS Web App）

リクエスト: `GET {gasUrl}?cursor={last_cursor}`（GASは302でgoogleusercontentへリダイレクトするため、クライアントはリダイレクトを追従）。応答のトップレベルキー:

- `schemaVersion`（整数。未知の値は全体を破棄）、`generatedAt`、`cursor`
- `entries[]`: `entryId` `name` `enabled` `code` `triggers[]` `declaredPermissions[]` `networkAllowlist[]` `minAppVersion`
- `tombstones[]`: 削除されたentryIdの配列
- `sig`（任意・推奨）: `generatedAt` と正規化した `entries` に対する HMAC-SHA256。共有シークレットは設定画面で入力。署名不一致は応答全体を破棄し `SYNC_ANOMALY` を記録する。目的は通信路やGAS URL差し替えの検出であり、最終防衛線はあくまで承認ゲートである

**取り込み規則**

1. `entryId` で照合し、受信内容の `bundle_sha256` が既存リビジョンと同一なら no-op。
2. 異なれば `revision_no + 1` で追加し FETCHED として解析へ。
3. `tombstones` に含まれる、またはシートから消えた行は `remote_state=TOMBSTONED`。activeリビジョンは REVOKED としてトリガーを解除。
4. `enabled=false` は新リビジョンを作らず、該当 active の `triggers.enabled` を 0 にするだけ（承認は維持。再有効化でも承認済みの内容しか実行されない）。
5. 正規化（改行をLF、BOM除去、キーソート）は**取り込み時に1回だけ**行い、以降は正規化済みバイト列を唯一の真実とする。

## 3. JSブリッジAPI仕様書

### 3.1 共通仕様

| 項目 | 仕様 |
| --- | --- |
| 公開形式 | グローバル `Muse` 単一オブジェクト（deep-freeze）。**承認済みの api\_id だけを注入**する。未承認のAPIは `undefined`。同じ名前空間に Tier が混在していても（例: `audio.getVolume` は Tier 0、`audio.setVolume` は Tier 1）、api\_id 単位で注入する |
| 実行形式 | スクリプト全文を async 関数本体として実行。トップレベル `await` 可。戻り値は無視、例外は `SCRIPT_ERROR`。ラップ処理は実行時に決定的に行い、ハッシュ対象はラップ前の `code` |
| エラー | 失敗は `MuseError`（`name`, `code`, `message`）を throw / reject。code: `E_PERMISSION_DENIED` `E_INVALID_ARG` `E_UNAVAILABLE` `E_RATE_LIMITED` `E_TIMEOUT` `E_OS_RESTRICTED` `E_NOT_FOUND` `E_QUOTA` `E_INTERNAL` |
| コンテキスト | `Muse.ctx`（読み取り専用、deep-freeze）= `{ entryId, revisionNo, trigger: {key, type}, event: {type, payload, firedAt} }` |
| 引数検証 | Kotlin側で型・範囲・長さを必ず検証。JSからの値は信用しない。不正は `E_INVALID_ARG` |
| 提供しないもの | `std` / `os` モジュール、ファイルシステム、`fetch` / `XMLHttpRequest`、`setTimeout`（代わりに `await Muse.sleep(ms)`）。`console.log` は `Muse.log.info` の別名 |
| リソース制限 | 実行タイムアウト既定30秒（最大60秒）、QuickJS memoryLimit 32MB、スタック512KB、ブリッジ呼び出し500回/実行（うちTier 2は100回）、ログ200行/実行・各行4KB。実行ごとに新規のQuickJSインスタンスを作り、終了時に必ず破棄 |
| 同時実行 | 最大2。**Tier 2 を含む実行は全体で1つずつ直列化**（画面操作の競合防止） |
| レート制限 | `RateLimiter` が api\_id 単位でスクリプトごとに適用。超過は `E_RATE_LIMITED` |
| 実行時ゲート | 全APIの入口で `PermissionGate.check(revision, apiId)` を呼ぶ。承認済み権限に無いapi\_idは `E_PERMISSION_DENIED` とし、`PERMISSION_VIOLATION` を記録して SUSPENDED にする |

### 3.2 Tier 定義

| Tier | 名称 | 定義 | 承認 |
| --- | --- | --- | --- |
| 0 | Safe | 影響が自アプリ内、または無害な読み取り。他アプリ・OS設定・外部送信・個人情報に触れない | 自動（ハッシュ+MACを記録し ACTIVE） |
| 1 | Elevated | ユーザーに見える・聞こえるOS状態の変更、アラーム、他アプリ起動 | 必須（端末認証：生体またはPIN） |
| 2 | Critical | 他アプリ画面の読取・操作、外部通信、クリップボード読取 | 必須（**生体強制**、通信先ドメイン一覧の確認、期限90日） |

### 3.3 Tier 0（Safe）

| api\_id | シグネチャ | 戻り値 | 同期 | 制限・備考 |
| --- | --- | --- | --- | --- |
| log.debug / info / warn / error | `(message: string)` | void | 同期 | 4KB超は切詰。アプリ内ログのみ |
| kv.get | `(key: string)` | `string \| null` | 非同期 | script\_kv を参照 |
| kv.set | `(key: string, value: string)` | void | 非同期 | クォータ超過は `E_QUOTA` |
| kv.delete | `(key: string)` | boolean | 非同期 |  |
| kv.keys | `(prefix?: string)` | `string[]` | 非同期 | 最大500件 |
| time.now | `()` | number（epoch ms） | 同期 |  |
| time.info | `()` | `{zone, offsetMinutes, hour, minute, dayOfWeek}` | 同期 | dayOfWeek は 1=月..7=日 |
| sleep | `(ms: number)` | `Promise<void>` | 非同期 | msは30000以下、実行タイムアウト内 |
| device.battery | `()` | `{level: 0-100, charging: boolean}` | 同期 |  |
| device.network | `()` | `{connected: boolean, type: 'wifi'\|'cellular'\|'none'}` | 同期 |  |
| device.screen | `()` | `{interactive: boolean, locked: boolean}` | 同期 |  |
| device.vibrate | `(ms: number)` | `Promise<void>` | 非同期 | 1000ms以下、10回/時 |
| notify.show | `({title, body, id?})` | `Promise<{notificationId}>` | 非同期 | title 64文字・body 256文字以下、25件/時。リンクとアクションは不可。なりすまし防止としてスクリプト名を自動付与し、承認通知とは別チャンネル |
| event.emit | `(name: string, payload?: object)` | `Promise<void>` | 非同期 | nameに自entryのnamespaceを自動付与。連鎖深度3以下、payload 8KB以下 |
| audio.getVolume | `(stream: 'music'\|'ring'\|'alarm'\|'notification')` | `{level, max}` | 同期 | 読取のみ |

※ `notify.show` のレート制限はスクリプトあたりです。スクリプトを増やすと通知が増える点に備え、アプリ全体の上限10件/時も設ける。

### 3.4 Tier 1（Elevated）

| api\_id | シグネチャ | 戻り値 | 制限・備考（必要権限） |
| --- | --- | --- | --- |
| alarm.schedule | `({atMs, eventName, payload?, exact?: boolean})` | `Promise<{alarmId: string}>` | 自スクリプトの `CUSTOM_EVENT` を指定時刻に発火する自アプリ内アラーム。atMsは未来かつ現在+1年以内、同entryの登録は20件まで。`SCHEDULE_EXACT_ALARM` |
| alarm.cancel | `(alarmId: string)` | `Promise<boolean>` | 自entryのアラームのみ |
| alarm.list | `()` | `Promise<{alarmId, atMs, eventName}[]>` | 自entryのアラームのみ |
| alarm.setClock | `({hour: 0-23, minute: 0-59, label?, days?: number[]})` | `Promise<{requested: true}>` | 標準の時計アプリへのアラーム設定（`ACTION_SET_ALARM` + `EXTRA_SKIP_UI`）。daysは 1=日..7=土。時計アプリ依存のため非対応は `E_UNAVAILABLE`。alarmIdは取得できない。`SET_ALARM` |
| audio.setVolume | `(stream, level: int)` | `Promise<{level}>` | 範囲外は `E_INVALID_ARG`（クランプしない）、10回/分。DND中の ring は `E_OS_RESTRICTED` |
| audio.setRingerMode | `('normal'\|'vibrate'\|'silent')` | `Promise<{mode}>` | silent は DND ポリシーアクセスが必要。無ければ `E_OS_RESTRICTED` |
| app.launch | `(packageName: string, options?: {uri?: string})` | `Promise<{launched: boolean}>` | packageNameの形式検証。denylist（自アプリ、アクセシビリティ設定、デバイス管理）は拒否。uriは https または対象アプリのディープリンクのみ。バックグラウンドからのアクティビティ起動はOS制限を受けるため、フルスクリーンインテント通知経由を使い、失敗時は `E_OS_RESTRICTED` |
| app.openUrl | `(url: string)` | `Promise<{opened: boolean}>` | httpsのみ。同じいバックグラウンド起動制限が適用 |
| app.isInstalled | `(packageName: string)` | `Promise<boolean>` | パッケージ可視性は `<queries>`（LAUNCHERインテント）で確保し、`QUERY_ALL_PACKAGES` は使わない。アプリ一覧の推測を防ぐため Tier 1 |
| tts.speak | `(text: string, options?: {lang?: string, queue?: boolean})` | `Promise<void>` | text 500文字以下、10回/時 |
| clipboard.write | `(text: string)` | `Promise<void>` | 10KB以下。置換型の詐欺を防ぐため Tier 1 |

### 3.5 Tier 2（Critical）

共通前提: **Accessibility系は「denylistパッケージ」が前面のとき、読取・操作とも `E_PERMISSION_DENIED`**。denylistは自アプリ、設定アプリのアクセシビリティ・デバイス管理画面、パスワードマネージャ、ユーザーが設定する金融・決済アプリで構成する。

| api\_id | シグネチャ | 戻り値 | 制限・備考 |
| --- | --- | --- | --- |
| a11y.isConnected | `()` | boolean（同期） | サービス接続状態 |
| a11y.currentPackage | `()` | `Promise<string \| null>` |  |
| a11y.readScreen | `({maxNodes?: number, visibleOnly?: boolean})` | `Promise<{package, nodes: Node[], truncated}>` | maxNodes既定300・上限 1000。**password=true のノードは text を必ず null にして返す（Kotlin側で除去）**。`Node = {nodeId, text, desc, viewId, className, bounds: [l,t,r,b], clickable, editable, focused, checked, password}`。nodeIdはその読取を起点に30秒間だけ有効 |
| a11y.findNodes | `(selector: {text?, textContains?, viewId?, desc?, className?}, options?: {visibleOnly?, max?})` | `Promise<Node[]>` | 同上のマスキング規則 |
| a11y.click | `(target: nodeId \| selector)` | `Promise<boolean>` | `ACTION_CLICK`、5回/秒。失敗は false |
| a11y.tap | `(x: number, y: number, durationMs?: number)` | `Promise<boolean>` | `dispatchGesture`。durationMs既定50、1000以下。座標は画面内、、5回/秒 |
| a11y.swipe | `(x1, y1, x2, y2, durationMs?: number)` | `Promise<boolean>` | durationMs 3000以下、5回/秒 |
| a11y.typeText | `(target, text: string)` | `Promise<boolean>` | `ACTION_SET_TEXT`。passwordフィールドは拒否、text 1000文字以下 |
| a11y.globalAction | `('back'\|'home'\|'recents'\|'notifications'\|'quickSettings')` | `Promise<boolean>` | 電源ダイアログ・ロック画面は提供しない |
| http.get | `(url: string, options?: {headers?, timeoutMs?})` | `Promise<HttpResponse>` | 下記の共通制限 |
| http.post | `(url: string, {headers?, body?: string, contentType?, timeoutMs?})` | `Promise<HttpResponse>` | 同上。body 256KB以下、timeoutMs 15000以下 |
| clipboard.read | `()` | `Promise<string \| null>` | Android 10以降は前面アプリやIME以外は読めないため `E_OS_RESTRICTED` になり得る |

`HttpResponse = {status: number, headers: Record<string,string>, body: string}`。bodyは1MB以下のUTF-8テキストのみ。

**http 共通制限（`NetworkPolicy`）**

1. httpsのみ。ホスト名は承認済み `networkAllowlist` に完全一致、または `*.example.com` 形式。ユーザーは承認画面でこの一覧を見る。
2. 名前解決後のIPが private / loopback / link-local / CGNAT / クラウドのメタデータアドレスなら拒否（SSRF・DNSリバインディング対策として、**接続直前に解決済みIPを検証**し、カスタム `Dns` でそのIPに固定する）。
3. リダイレクトは最大3回。各ホップで 1・2 を再検証。
4. 禁止ヘッダー: `Host` `Cookie` `Proxy-*`。クッキージャーは保持しない。
5. 20回/実行。ログには URL（クエリを除く）と送信サイズのみ記録し、本文は保存しない。

### 3.6 Tier 分類サマリ

| Tier | api\_id | 承認 |
| --- | --- | --- |
| 0 Safe | `log.*` `kv.*` `time.*` `sleep` `device.*` `notify.show` `event.emit` `audio.getVolume` | 自動 |
| 1 Elevated | `alarm.*` `audio.setVolume` `audio.setRingerMode` `app.*` `tts.speak` `clipboard.write` | ユーザー承認 |
| 2 Critical | `a11y.*` `http.*` `clipboard.read` | ユーザー承認（生体必須） |

トリガー種別の Tier は 2.4 を参照。リビジョンの `required_tier` は、使用APIとトリガーのTierの最大値。ここに無い関数を呼ぶスクリプトは「未知API」として静的解析で拒否する。

### 3.7 最小インターフェース定義（実装はMuse AIが行う）

```kotlin
enum class Tier(val level: Int) { SAFE(0), ELEVATED(1), CRITICAL(2) }

data class ApiDescriptor(
    val apiId: String,                  // 例: a11y.click。全モジュールの唯一キー
    val tier: Tier,
    val isAsync: Boolean,
    val argSchema: ArgSchema,           // 型・範囲・長さの宣言
    val rateLimit: RateLimit?,
    val androidPermissions: Set<String>,
    val handler: BridgeHandler,
)

fun interface BridgeHandler {
    suspend fun invoke(ctx: ExecutionContext, args: List<JsValue>): JsValue
}

interface BridgeRegistry {              // Tier対応の単一情報源
    fun all(): List<ApiDescriptor>
    fun find(apiId: String): ApiDescriptor?
    fun tierOf(apiId: String): Tier?
    fun installInto(sandbox: Sandbox, granted: Set<String>)   // grantedのapiIdだけ注入
}
```

## 4. 事前承認ゲート＆ハッシュ検証のセキュリティフロー仕様

### 4.1 脅威モデルと対策

| 脅威 | 対策 |
| --- | --- |
| シート・GAS・通信路の改ざん、URL差し替え | Tier 1 以上はコード全文を見たユーザーの承認必須。承認をbundleハッシュに束縛。任意で同期署名（`sig`） |
| 承認後のコード書き換え（DB改ざん、バックアップ経由、root） | 実行直前の再ハッシュ + Keystore鍵の MAC（鍵は端末外へ出せないため、DBを差し替えてもMACを作れない） |
| 静的解析のすり抜け（難読化、動的プロパティ、eval） | 動的アクセスを構文レベルで禁止。さらに Capability 注入と実行時ゲートで、承認外APIは物理的に存在しない |
| 承認UIの自動操作（a11yスクリプトが承認ボタンを押す） | FLAG\_SECURE、端末認証、自アプリ画面へのa11y操作拒否、オーバーレイ無効化（4.4参照） |
| 表示とハッシュ対象の食い違い（TOCTOU） | 表示したハッシュを承認時に渡し、DBから再計算して一致確認 |
| 見た目を偉装したコード（Trojan Source） | 不可視・双方向制御・ゼロ幅文字を承認画面で可視化・警告し、該当文字を含むコードは静的解析で拒否 |
| 承認疲れ・大量承認 | 同entryの古い承認待ちはSUPERSEDED。承認通知は1日10件まで、超過分はアプリ内リストのみ。前回ACTIVEとの差分を表示 |
| 情報の持ち出し | httpは承認済みallowlistのみ、readScreenのpassword除去、denylist |
| 暴走・資源枯渇 | タイムアウト、メモリ上限、レート制限、Tier 2の直列化 |
| 承認の陳腐化 | Tier 2 は90日で期限切れ。手動取消と「全停止」キルスイッチ |

### 4.2 CanonicalBundle とハッシュ仕様

**ハッシュ対象**（`bundle_sha256`）はコードだけでなく、「いつ・何をトリガーに実行するか」まで含める（トリガー条件だけを差し替えられる攻撃を防ぐ）。

```
CanonicalBundle bytes =
  ASCII(MUSE-BUNDLE-v1) + 0x0A
  + field(entryId) + field(code) + field(manifest_json) + field(triggers_json)

field(x) = uint64_big_endian(byteLength(UTF-8(x))) + UTF-8(x)   // 長さ接頭辞で境界のずらし攻撃を排除
bundle_sha256 = lowercase_hex(SHA-256(CanonicalBundle bytes))
```

- `revision_no` はローカル連番なので含めない。
- 正規化JSON: キー辞書順、空白なし、数値は整数のみ（浮動小数点禁止）、triggersは `key` 昇順、権限配列は昇順。
- `code` の正規化は**改行をLFに統一・BOM除去のみ**（取り込み時に1回）。Unicode正規化（NFC等）は行わない。文字が1つでも違えば別物とする。
- 実行と承認は同じバイト列（正規化済み）を対象にする。

**承認MAC**

```
approved_mac = HMAC-SHA256(K_approval,
    ASCII(MUSE-APPROVAL-v1) + field(entryId) + uint64(revision_id)
    + rawBytes(approved_bundle_sha256) + uint8(approved_tier)
    + field(join(sorted approved_permissions, comma))
    + uint64(approved_at) + uint64(approval_expires_at or 0))
```

- `K_approval`: Android Keystore の HMAC-SHA256 鍵。初回起動時に生成、エクスポート不可、可能ならStrongBox。実行時にユーザー認証は要求しない（バックグラウンド実行のため）。
- アプリ再インストールや署名変更で鍵が失われた場合は、全承認が無効になり再承認が必要（仕様）。CIで署名鍵を固定する理由でもある。
- 比較はすべて定数時間（`MessageDigest.isEqual`）。

### 4.3 静的解析仕様

**パイプライン**: (1) サイズ・エンコード検査（256KB以下、有効なUTF-8、NUL無し） → (2) QuickJSの**compile-only**で構文検査（実行しない） → (3) 隔離 `AnalyzerSandbox`（Muse・ブリッジ無し、時間上限2秒、メモリ64MB）で acorn（`ecmaVersion: 2022`、`allowAwaitOutsideFunction`）のASTを得てwalk → (4) `RuleSet` を適用し `AnalysisResult` を返す。

| ルール | 検出対象 | 判定 |
| --- | --- | --- |
| R001 | サイズ・エンコード異常、構文エラー | REJECT |
| R010 | `Muse.<ns>.<fn>` 形式の呼び出し・参照（`?.` 含む） | api\_idを抽出し `BridgeRegistry` でTier判定 |
| R011 | `BridgeRegistry` に存在しない api\_id | REJECT（未知API） |
| R012 | `Muse` の別名化・分割代入・引数渡し・値としての使用（`const m = Muse`、`const {a11y} = Muse`） | REJECT（許可は `Muse.x.y(...)` と `Muse.ctx.*` の直接参照のみ。追跡不能にするため） |
| R020 | 動的コード: `eval`、`new Function`、`Function(...)`、`import(...)`、`require`、`importScripts`、`.constructor(` 経由でのFunction取得 | REJECT |
| R021 | `globalThis` `window` `self`、関数外の `this`、`Reflect`、`Proxy`、`with`、`__proto__`、`Object.getPrototypeOf` / `setPrototypeOf` / `defineProperty` | REJECT |
| R022 | `Muse` やその名前空間への computed member access（`Muse['a11y']`、`Muse.kv[x]`） | REJECT |
| R023 | 見た目偉装の文字: 双方向制御（U+202A–202E、U+2066–2069）、ゼロ幅文字、識別子内の非ASCII | REJECT（文字列・コメント内の日本語は許可） |
| R040 | 宣言との差分：宣言に無いapi\_idを使用（UNDECLARED\_USE）、宣言したが未使用（OVER\_DECLARED） | 警告として承認画面に表示（UNDECLAREDは赤） |
| R050 | ループや再帰の停止性 | **解析しない**（実行時ウォッチドッグで担保） |

**Tier判定**: `required_permissions` = 解析で検出した api\_id の集合（宣言は参考情報であり、承認範囲を広げない）。トリガー種別は擬似権限 `trigger:APP_FOREGROUND` のように加える。`required_tier` = それらのTierの最大値（何も無ければ 0）。

**限界の明記**: 静的解析は「安全の証明」ではなく、「権限の下限の見積もりと早期拒否」である。真の強制は 4.5 の実行時検証と Capability 注入で行う。初期版は厳しめに拒否し、追跡可能な分割代入の許容はv2で検討する。

### 4.4 承認フロー

1. 同期→解析の結果 `PENDING_APPROVAL` になったら通知（承認専用チャンネル）。本文にコードは含めず、タップで `ApprovalActivity` を開く。
2. **承認画面の必須表示項目**
   - entry\_id、表示名、revision\_no、取得日時、前ACTIVEとの差分（初回はなし）
   - Tierバッジと**要求権限一覧**（api\_idと日本語説明、Tierで色分け）。Tier 2 は通信先ドメイン一覧、画面読取・自動タップができることの説明、denylistを表示
   - トリガー一覧（種別・条件・Tier）、R040の警告
   - **コード全文**（行番号付き、等幅、折り返しなし・横スクロール）。不可視文字や制御文字は可視化表示
   - bundle\_sha256 の全文字（64桁、4桁ごとに区切り）。**表示した文字列がハッシュ対象そのもの**
   - 承認ボタンはコード末尾までスクロールするまで無効
3. 承認ボタン → `ApprovalManager.approve(revisionId, displayedSha256)`
   1. DBから現在のリビジョンを再読込し、`status == PENDING_APPROVAL` を確認。
   2. DBの内容から CanonicalBundle を再計算し、`displayedSha256` と不一致なら中止（`APPROVAL_TOCTOU` を記録）。
   3. 静的解析を再実行し、`required_permissions` が DB と一致することを確認。
   4. `BiometricPrompt`。Tier 1 は `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`、**Tier 2 は `BIOMETRIC_STRONG` のみ**（生体未登録の端末では Tier 2 を承認不可）。
   5. 単一トランザクションで、`approved_*` を設定、`approved_mac` を署名、`status=ACTIVE`、旧ACTIVEをSUPERSEDED、`approval_records` を追記、`TriggerRegistrar.register` を実行。
   6. どの段階で失敗しても status は変更しない。
4. 拒否 → `REJECTED_USER` とし、`approval_records` に追記。

**承認自動化の阻止**

| 対策 | 内容 |
| --- | --- |
| 画面保護 | `ApprovalActivity` に `FLAG_SECURE`、`setFilterTouchesWhenObscured(true)`、`Window.setHideOverlayWindows(true)` |
| a11yデータ保護 | `View.setAccessibilityDataSensitive(YES)`（API 34以降） |
| a11yサービス自身 | 自パッケージが前面の間は、イベント・ノード読取・ジェスチャをすべて拒否。ロック画面とシステムの認証ダイアログもdenylistに含める |
| 端末認証 | 承認は必ずシステムUIの生体/PIN。スクリプトからは発火できない |

### 4.5 実行時検証ロジック

すべての実行（トリガー、手動実行、`event.emit` 連鎖を含む）は、`ExecutionScheduler` で次のプリフライトを踏む。**順序を変えない。どこで失敗しても実行しない（fail-closed）**。

| # | ステップ | 失敗時 |
| --- | --- | --- |
| 1 | DBから revision を**1回だけ**読み、`code`・manifest・triggers をメモリ上のバイト列として固定（以降DBを再読込しない。TOCTOU対策） | — |
| 2 | `status == ACTIVE` かつ `entry.active_revision_id == revision_id` | `BLOCKED_STATUS` |
| 3 | `approval_expires_at` が未来 | statusをEXPIREDにし、`BLOCKED_EXPIRED` |
| 4 | 固定バイト列から CanonicalBundle を再計算し SHA-256。`approved_bundle_sha256` と定数時間比較 | `BLOCKED_HASH`、SUSPENDED、`HASH_MISMATCH`、緊急通知 |
| 5 | `approved_mac` を Keystore で検証 | `BLOCKED_MAC`、SUSPENDED、`MAC_INVALID` |
| 6 | 静的解析を再実行（キャッシュ不可）。検出した api\_id が `approved_permissions` の部分集合であること、現在の `RuleSet` でREJECTでないこと | SUSPENDED、`STATIC_REJECT` |
| 7 | ステップ4で検証した**同じバイト列**をQuickJSへ渡す | — |
| 8 | `installInto(sandbox, approved_permissions)`。ブリッジ呼び出しごとに `PermissionGate.check`、`RateLimiter`、引数検証、監査ログ | 違反で `E_PERMISSION_DENIED`、`PERMISSION_VIOLATION`、SUSPENDED |
| 9 | 実行後、`execution_logs` を確定。例外時もサンドボックスをdisposeし、WakeLockを解放 | — |

```kotlin
sealed interface VerifyResult {
    data class Ok(val code: ByteArray, val granted: Set<String>, val revision: RevisionSnapshot) : VerifyResult
    data class Blocked(val outcome: Outcome, val reason: String) : VerifyResult
}
interface IntegrityVerifier { suspend fun verify(revisionId: Long): VerifyResult }
interface HashService { fun bundleSha256(b: CanonicalBundle): ByteArray }
interface KeystoreMac { fun sign(msg: ByteArray): ByteArray; fun verify(msg: ByteArray, mac: ByteArray): Boolean }
interface ApprovalManager {
    suspend fun approve(revisionId: Long, displayedSha256: String, auth: AuthResult): ApprovalResult
    suspend fun reject(revisionId: Long)
    suspend fun revoke(entryId: String)
}
```

### 4.6 緊急停止と復旧

- **キルスイッチ**: 常駐通知の「全停止」アクションと設定画面。全トリガー解除、実行中ジョブの中断、ブリッジ無効化。
- SUSPENDED 発生時は高優先度のセキュリティ通知。復旧は承認画面で現在のDB内容を再表示して再承認。DB改ざんが疑われる場合は「リモートから取り直し」で新リビジョンとして扱う。
- アプリ更新で `RuleSet.version` が上がった場合、既存ACTIVEを全件再解析し、違反は SUSPENDED。
- `security_events` を閲覧できる画面と、直近のイベントをホームに表示。

### 4.7 必須ユニットテスト

| テスト | 内容 |
| --- | --- |
| HashServiceTest | 1文字置換、空白追加、CRLF変更、フィールド境界のずらしがすべて別ハッシュになる |
| StatusMachineTest | 許可外遷移で例外、全許可遷移が通る |
| StaticAnalyzerTest | 各ルールの正例・負例。難読化例（`Muse['a11y']`、`const m = Muse`、`eval` を文字列連結で呼ぶ、ゼロ幅文字での識別子偉装） |
| IntegrityVerifierTest | DBのcodeを1文字変更→BLOCKED\_HASH、MAC差し替え→BLOCKED\_MAC、期限切れ→EXPIRED |
| PermissionGateTest | 未承認api\_idの呼び出し→DENIED + SUSPENDED |
| NetworkPolicyTest | private IP、DNSリバインディング、allowlist外へのリダイレクト |

## 5. Muse AIへの実装指示用マスタープロンプト

### 5.1 使い方（ユーザー側の事前準備）

1. GitHubリポジトリを作成し、署名用 Secrets（`KEYSTORE_BASE64` `KEYSTORE_PASSWORD` `KEY_ALIAS` `KEY_PASSWORD`）を登録。keystoreは**一度作ったら変えない**（承認MACの鍵と署名の整合のため）。
2. 本書のセクション0〜4を `docs/DESIGN.md` としてリポジトリに入れ、Muse AIにも同じ内容を添付する。
3. acorn（安定版の単一ファイルビルド）を自分で取得して `app/src/main/assets/analyzer/acorn.js` に置き、SHA-256を `VENDOR_HASHES.txt` に記載する。AIにライブラリ本体を「生成」させない（供給網リスク対策）。
4. 下のプロンプトをMuse AIの最初の指示として貼り、以降は「続けて」と返していく。CIが赤のときは Gradle ログを貼る。

### 5.2 マスタープロンプト（そのままコピーして使用）

```
# 役割
Android(Kotlin)の熟練エンジニアとして、添付の「Muse Runtime 詳細設計書 v1.0」(以下「設計書」)に従い、自分専用Androidランタイムアプリを実装する。
設計書が唯一の仕様であり、あなたの役割は「設計を改善すること」ではなく「設計を正確にコード化すること」。

# 絶対ルール（違反した出力は破棄してやり直す）
1. 1回の返信につき、1ファイルだけ出力する。
2. コードは全文を出す。「...」「略」「TODO: implement」「同様に実装」は禁止。400行を超えそうなら責務で分割し、設計書への追記を提案する。
3. 設計書に無い機能、Android権限、ライブラリを追加しない。変更が必要なときは実装せず「設計書への変更提案」を出して停止する。
4. バージョン番号は gradle/libs.versions.toml にだけ書く。設計書の△の項目は、実際のリポジトリで同メジャー系列の最新安定版を確認してから固定する。
5. 存在を確信できないAPIを使わない。特に quickjs-kt のバインディングAPIは、公式READMEで確認できない限り推測で書かず、質問して止まる。不確かな箇所は // FACT-CHECK-NEEDED を付け、最小実装にとどめる。
6. 設計書に無い細部は保守的に選び、ファイル先頭に // ASSUMPTION: として列挙する。
7. コメント(KDoc)は日本語、識別子は英語。

# セキュリティ不変条件（各ファイルの末尾で該当項目を自己点検する）
INV-1  実行されるJSバイト列は、ハッシュ検証したバイト列と同一のメモリ上オブジェクト。検証後にDBを再読込しない。
INV-2  api_id→Tierの対応は BridgeRegistry の1か所だけ。他でハードコードしない。
INV-3  JSへ注入するのは approved_permissions に含まれapi_idのみ。
INV-4  ブリッジ関数の入口で必ず PermissionGate.check と引数検証を行う。
INV-5  検証はすべてfail-closed。ハッシュ・MACの比較は定数時間。
INV-6  approval_records と security_events は追記専用。UPDATE/DELETEのDAOを作らない。
INV-7  statusのACTIVEへの遷移は ApprovalManager（Tier0は Ingestor の自動承認）だけ。StatusMachineを経由せず status を書かない。
INV-8  GAS URL、共有シークレット、コード全文、画面テキスト、HTTP本文をログと通知に出さない。
INV-9  a11y系は denylistパッケージ、自パッケージ、passwordノードを必ず除外する。
INV-10 http系は https限定、allowlist、接続直前のIP検証、リダイレクト再検証を守る。

# 生成順序（1ファイルずつ。★はチェックポイント：ユーザーがCI結果を報告するまで次へ進まない）
P0 ビルド基盤: settings.gradle.kts / build.gradle.kts / gradle.properties / gradle/libs.versions.toml /
   gradle/wrapper/gradle-wrapper.properties / app/build.gradle.kts / app/proguard-rules.pro /
   AndroidManifest.xml(最小) / MuseApp.kt / MainActivity.kt(空画面) / .github/workflows/build-apk.yml
   ★空アプリでCIが緑になり、署名済みAPKがartifactに出る
P1 コア型とDB: core/Tier.kt, ScriptStatus.kt, StatusMachine.kt, EntryId.kt, MuseEvent.kt /
   data/db/entity/* (8テーブル) / data/db/dao/* / Converters.kt / MuseDatabase.kt / test: StatusMachineTest  ★
P2 セキュリティコア: CanonicalBundle.kt / HashService.kt / KeystoreMac.kt / analysis/RuleSet.kt /
   AnalysisResult.kt / AnalyzerSandbox.kt / StaticAnalyzer.kt / IntegrityVerifier.kt / PermissionGate.kt /
   NetworkPolicy.kt / SecurityEventLogger.kt / ApprovalManager.kt /
   test: HashServiceTest, StaticAnalyzerTest, IntegrityVerifierTest  ★
P3 ブリッジとエンジン: ApiDescriptor.kt / BridgeRegistry.kt / MuseError.kt / RateLimiter.kt /
   bridge/tier0/* / tier1/* / tier2/* / BridgeInstaller.kt / engine/ExecutionContext.kt /
   SandboxFactory.kt / ScriptRunner.kt / ExecutionScheduler.kt /
   test: PermissionGateTest, NetworkPolicyTest, BridgeRegistryContractTest(設計書§3の全api_idとTierが一致)  ★
P4 同期とバス: SyncDtos.kt / SheetApiClient.kt / ScriptSynchronizer.kt(Ingestor含む) / data/repo/* /
   ScriptRegistrar.kt / TriggerRegistrar.kt / EventBus.kt / EventDispatcher.kt  ★
P5 常駐と生存: MuseForegroundService / ExactAlarmScheduler / AlarmReceiver / BootReceiver /
   TimeChangeReceiver / SystemEventReceiver / SyncWorker / WatchdogWorker / Notifier /
   MuseAccessibilityService / A11yNodeSerializer / accessibility_service_config.xml /
   network_security_config.xml / AndroidManifest.xml(完成版)  ★
P6 UI: AppContainer.kt / theme / ApprovalActivity.kt / Home / ApprovalList / ApprovalDetail /
   ScriptDetail / Logs / Settings / HealthCheck / MainActivity.kt(完成版)  ★
P7 仕上げ: README.md(セットアップ、GASのサンプル、Tier0/1/2のサンプルスクリプト各1本)

# ファイル出力フォーマット
1. 「### FILE: リポジトリ相対パス」の見出し
2. コード全文（1つのコードブロック）
3. 「自己点検」: 該当するINVとASSUMPTIONを最大5行
4. 「次のファイル: パス」とだけ書いて停止。ユーザーが「続けて」と言ったら次へ。

# ビルド失敗時
ユーザーがGradleログを貼ったら、原因1行と修正対象ファイルの全文だけを出す（差分ではなく全文）。依存のバージョン変更は libs.versions.toml だけ。
3回連続で失敗したら、原因の仮説を3つと確認質問を出す。

# GitHub Actions（build-apk.yml）の追加要件（設計書§1.6に加えて）
(a) acorn.js のSHA-256を VENDOR_HASHES.txt と照合するステップ（不一致で失敗）
(b) lint とユニットテストの失敗でビルド失敗
(c) APK、テストレポート、lintレポートをartifactとして保存
(d) permissions は contents: read のみ。Secretsの値をログに出さない
(e) サードパーティのActionはバージョン固定（可能ならコミットSHA固定）

# 完了条件
CIが緑で署名済みAPKが出る。設計書§4.7の全テストが緑。次のE2Eが実機で成立する:
- Tier0スクリプトが自動でACTIVEになり実行される
- Tier1スクリプトがPENDING_APPROVALになり、承認後に実行される
- 承認後にDBのcodeを1文字変えると BLOCKED_HASH で実行が止まり SUSPENDED になる
- Tier2の a11y.readScreen が denylistパッケージで E_PERMISSION_DENIED を返す

# 最初の返信でやること
1. 設計書を理解したことを示す5行以内の要約。
2. 曖昧点があれば質問を最大5つ。無ければ P0 の最初のファイルから始める。
```

### 5.3 設計上の未確定事項（Muse AIに聞かれたらここを参照）

| 事項 | 現時点の方針 |
| --- | --- |
| バックグラウンドからの `app.launch` | OS制限により確実には動かない。フルスクリーンインテント通知経由を試し、失敗すれば `E_OS_RESTRICTED` |
| `Muse` の分割代入を許すか | v1では不可（R012）。解析器が追跡できる形だけ許可する拡張はv2 |
| Tier 0 を完全自動承認としてよいか | `notify.show` と `device.vibrate` は低リスクだが、迧惱になる場合は Tier 1 へ引き上げる（レジストリのメタデータ変更のみで対応可） |
| 承認をペアリングした複数端末への拡張 | スコープ外（承認は端末ローカルのKeystoreに束縛） |
