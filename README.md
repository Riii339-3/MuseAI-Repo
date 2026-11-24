# Muse Runtime

自分専用の Android スクリプト・ランタイム。設計書 [`docs/DESIGN.md`](docs/DESIGN.md) が唯一の仕様です。

- スプレッドシート / GAS / 通信路は非信頼。**承認済みバイト列と完全一致する JS だけを実行**します。
- `api_id → Tier` は `BridgeRegistry` が唯一の情報源。承認済み API だけを `Muse` に注入します。
- Tier 0 は自動承認、Tier 1/2 は端末認証による承認、実行直前にハッシュ + Keystore MAC を再検証します。

## 実装状況

| フェーズ | 内容 | 状態 |
| --- | --- | --- |
| P0 | ビルド基盤・CI・署名済み APK | ✅ |
| P1 | コア型と Room DB（9 テーブル・状態機械） | ✅ |
| P2 | セキュリティコア（ハッシュ・MAC・静的解析・承認） | ✅ |
| P3 | ブリッジ 41 API とエンジン（QuickJS サンドボックス） | ✅ |
| P4 | 同期（GAS・HMAC）とイベントバス | ✅ |
| P5 | 常駐と生存（FGS・正確アラーム・受信機・a11y） | ✅ |
| P6 | UI（承認画面・設定・ヘルスチェック）と AppContainer | ✅ |
| P7 | README・GAS サンプル・Tier0/1/2 サンプル | ✅ |

ユニットテストは **297 件**。CI は test / lint / assembleRelease の 3 段で、すべて緑が前提です。
最新の結果は CI の artifact `muse-test-reports` で確認できます。

## クイックスタート

### 1. APK を入れる

CI の artifact `muse-runtime-apk` をダウンロードして端末にインストールします（サイドロード）。
署名済みにするには下表の Secrets を登録してください。未登録なら debug 署名になります。

### 2. ヘルスチェックを通す

アプリ → ホーム →「ヘルスチェック」。次の順に有効化します（設計書 §1.5）。

1. **通知の許可** — 常駐通知・承認通知に必須
2. **正確なアラーム** — 時刻トリガーの精度（未許可でも最大 9 分遅れで動きます）
3. **電池の最適化除外** — Doze 対策
4. **画面操作サービス（Tier 2 を使う場合）** — サイドロード版の Android 13+ では
   先に「**制限付き設定を許可**」を有効にし、そのうえでアクセシビリティを有効化します
5. **GAS URL と同期** — 下記

### 3. GAS を用意する

[`docs/gas/README.md`](docs/gas/README.md) の手順でスプレッドシート + Web App を作り、
`…/exec` の URL と共有シークレット（32 文字以上）をアプリの設定画面に入力します。

### 4. サンプルを流す

[`docs/samples/README.md`](docs/samples/README.md)。Tier 0 / 1 / 2 を各 1 本用意しています。

- **Tier 0** `tier0_hello.js` — 毎朝 7:30 に挨拶。**自動で ACTIVE**（承認不要）
- **Tier 1** `tier1_alarm_demo.js` — 電池が少ないときだけ 10 分後に再実行。**生体 or PIN で承認**
- **Tier 2** `tier2_weather.js` — 承認済みドメインから天気を取得。**生体のみ**で承認

## 使い方の要点

### 承認画面

承認通知 → タップで承認画面。次のものを必ず表示します（設計書 §4.4-2）。

- entry_id・表示名・revision・取得日時・状態
- 要求権限の一覧（api_id + 日本語説明、Tier 色分け）。**宣言と実際の使用の差分（R040）も表示**
- Tier 2 の通信先ドメイン
- トリガー一覧（種別・条件・Tier）
- **コード全文**（行番号付き・折り返しなし・不可視文字は `⟪U+200B⟫` のように可視化）
- bundle_sha256（4 桁区切り）。**表示した文字列が承認対象そのもの**

**コードを末尾までスクロールするまで承認ボタンは押せません。**
端末認証はシステム UI で行い、Tier 2 は生体認証のみ（生体未登録の端末では承認不可）。

### 実行のされかた

すべての実行は次のプリフライトを通ります（設計書 §4.5）。どこで失敗しても実行しません。

1. DB から revision を 1 回だけ読み、コードとマニフェストをメモリに固定
2. `status == ACTIVE` かつ `entry.active_revision_id == revision_id`
3. 承認期限が未来（Tier 2 は 90 日）
4. CanonicalBundle の SHA-256 を定数時間比較 → 不一致は `BLOCKED_HASH` + `SUSPENDED`
5. Keystore HMAC の検証 → 不一致は `BLOCKED_MAC` + `SUSPENDED`
6. 静的解析を再実行（キャッシュ不可）
7. **4 で検証したのと同じバイト列**を QuickJS に渡す

### 緊急停止

常駐通知の「全停止」、または設定画面の「全停止」（設計書 §4.6）。
全トリガー解除・実行中ジョブの中断・アラーム取消を行います。解除は明示操作で、
トリガーの再有効化は行いません（再承認が必要）。

### ログ

- **実行ログ** — outcome・error_code・message（1KB 以下）。コード・URL・本文は残しません
- **セキュリティイベント** — `HASH_MISMATCH` `MAC_INVALID` `PERMISSION_VIOLATION` など
- 保持は 30 日かつ直近 5,000 件

## ビルド

```bash
# ローカル（JDK 17 が必要）
./gradlew testDebugUnitTest lintDebug assembleRelease
```

CI は `.github/workflows/build-apk.yml`。ツールチェーンの固定根拠は [`docs/BUILD-ENV.md`](docs/BUILD-ENV.md)。

### 署名用 Secrets（Repository Settings → Secrets and variables → Actions）

| Secret | 内容 |
| --- | --- |
| `KEYSTORE_BASE64` | keystore の Base64（`base64 -w0 muse-release.jks`） |
| `KEYSTORE_PASSWORD` | keystore パスワード |
| `KEY_ALIAS` | 鍵エイリアス |
| `KEY_PASSWORD` | 鍵パスワード |

未登録の場合は debug 署名で APK を出力します（設計書 §1.6 の暫定動作）。
**署名鍵は一度作ったら変えないでください**（更新インストール時の署名一致と、承認 MAC 鍵の整合のため）。

## 構成

```
app/src/main/kotlin/app/muse/runtime/
├─ MuseApp.kt  AppContainer.kt  AppRuntimeBridge.kt  AppGraph.kt
├─ core/       Tier / ScriptStatus / StatusMachine / EntryId / MuseEvent / registry / bus
├─ data/       db（9 テーブル）/ remote（GAS 同期・HMAC）/ repo / settings
├─ security/   CanonicalBundle / HashService / KeystoreMac / IntegrityVerifier /
│              PermissionGate / NetworkPolicy / ApprovalManager / analysis/
├─ engine/     ScriptRunner / SandboxFactory / ExecutionScheduler / ExecutionContext
├─ bridge/     tier0（8）/ tier1（5）/ tier2（3）＝ 全 41 api_id
└─ platform/   service / alarm / receiver / work / a11y / notification / adapter
app/src/main/res/xml/
├─ accessibility_service_config.xml   network_security_config.xml
└─ data_extraction_rules.xml（全除外）
docs/gas/      Code.gs（GAS サンプル）+ README
docs/samples/  Tier0/1/2 の JS + シート用 TSV
```

## 既知の制約

- **承認は端末ローカルの Keystore に束縛**されます（複数端末での承認共有はスコープ外）。
- バックグラウンドからの `app.launch` は OS 制限を受けます。失敗時は「タップして開く」通知に
  フォールバックし、それも不可なら `E_OS_RESTRICTED`。
- `event.emit` の連鎖深さは現状 0 起点で扱います（`ExecutionContext` が深さを保持しないため）。
  連鎖爆発は EventBus の直列化と実行タイムアウト（30 秒）で抑止。
- 承認画面の `setHideOverlayWindows` は権限 `HIDE_OVERLAY_WINDOWS` を宣言していないため、
  端末によってはオーバーレイ非表示が効きません（設計書 §1.4 の権限一覧に無いため）。
- **E2E は実機でのみ確認できます**（下記）。CI はビルド・ユニットテスト・lint までです。

## 完了条件の確認（設計書 §5.2）

| # | 確認内容 | 方法 |
| --- | --- | --- |
| 1 | Tier 0 が自動で ACTIVE になり実行される | `tier0_hello.js` → 実行ログに `SUCCESS` |
| 2 | Tier 1 が PENDING になり、承認後に実行される | `tier1_alarm_demo.js` → 承認通知 → 承認 → 実行ログ |
| 3 | 承認後に DB の code を 1 文字変えると BLOCKED_HASH で停止 | `adb shell` + sqlite3 で `script_revisions.code` を書き換え → 実行 → `security_events` に `HASH_MISMATCH` |
| 4 | Tier 2 の `a11y.readScreen` が denylist で E_PERMISSION_DENIED | 設定アプリを前面にして `a11y.readScreen` を呼ぶ |

3 の確認例:

```bash
adb shell "run-as app.muse.runtime sqlite3 databases/muse.db \
  \"UPDATE script_revisions SET code = replace(code,'a','b') WHERE status='ACTIVE';\""
```

## 設計書との差分（実装上の判断）

コード中の `// ASSUMPTION:` が一次記録です。主なもの:

- `androidx.biometric` ではなくプラットフォームの `BiometricPrompt`（minSdk 31）を使用。
  依存を増やさない方針と、`FragmentActivity` 要求を避けるため。
- `networkAllowlist` は**検証済みスナップショットの manifest から**取り出します
  （実行時に DB を読み直さない = INV-1）。
- `alarm.*` は専用テーブルを作らず `triggers` 行として永続化（`trigger_key = alarm:N`）。
- `ScriptSummary` に `revisionId` を追加（一覧 → 承認詳細の遷移キー）。
- **承認・取消・同期後のトリガー整合**は `ApprovalTriggerHooks` に集約し、承認成功で
  `TriggerRegistrar.register` → `ExactAlarmScheduler.scheduleNext`、取消で `unregister` を行います。
  フックの失敗は承認の成否に影響させず、起動時・同期後の `ScriptRegistrar.registerAllActive` で回復します。
- 同期は `AppRuntimeBridge.onPeriodicSync` が `ScriptRegistrar.afterIngest` を必ず呼びます
  （Tier 0 の自動 ACTIVE 登録と承認待ち通知はここで行われます）。
