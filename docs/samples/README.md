# サンプルスクリプト（Tier 0 / 1 / 2 各 1 本）

設計書 §7（P7 仕上げ）の成果物。`scripts` シートに貼り付けて使う。
列の意味は [`../gas/Code.gs`](../gas/Code.gs) の先頭コメントを参照。

| ファイル | Tier | 宣言する api_id | 承認 | 内容 |
| --- | --- | --- | --- | --- |
| `tier0_hello.js` | 0 | `log.info` `notify.show` `time.now` `kv.set` | 自動 | 毎朝 7:30 に挨拶し、日付を KV に記録 |
| `tier1_alarm_demo.js` | 1 | `alarm.schedule` `device.battery` `time.now` `log.info` `notify.show` | 生体 or PIN | 電池が少ないときだけ 10 分後に自分を再実行 |
| `tier2_weather.js` | 2 | `http.get` `log.info` `log.warn` `log.error` `notify.show` | **生体のみ** | 承認済みドメインから天気を取り、通知に出す |

`declared_permissions_json` は**実際に使う api_id を過不足なく**書く。
宣言より多く使うと R040（UNDECLARED_USE）で赤表示、宣言だけで使わないと OVER_DECLARED で灰表示になり、
いずれも承認画面で目立つ（設計書 §4.4-2）。実行可否は「実際に検出された api_id」で決まる（§3.1）。

---

## Tier 0: `tier0_hello.js`

シート:

| 列 | 値 |
| --- | --- |
| A `entry_id` | `hello:morning` |
| B `name` | 朝の挨拶 |
| C `enabled` | TRUE |
| D `code` | `tier0_hello.js` の全文 |
| E `triggers_json` | `[{"key":"daily","type":"DAILY_AT","params":{"time":"07:30"}}]` |
| F `declared_permissions_json` | `["log.info","notify.show","time.now","kv.set"]` |
| G `network_allowlist_json` | （空） |
| H `min_app_version` | `0` |

期待結果: 同期 → 静的解析 → **自動で ACTIVE** → 07:30 に実行（`execution_logs` に `SUCCESS`）。

---

## Tier 1: `tier1_alarm_demo.js`

| 列 | 値 |
| --- | --- |
| A `entry_id` | `battery:guard` |
| B `name` | 電池ガード |
| C `enabled` | TRUE |
| D `code` | `tier1_alarm_demo.js` の全文 |
| E `triggers_json` | `[{"key":"every2h","type":"EVERY","params":{"intervalMs":7200000}}]` |
| F `declared_permissions_json` | `["alarm.schedule","device.battery","log.info","notify.show","time.now"]` |
| G `network_allowlist_json` | （空） |
| H `min_app_version` | `0` |

期待結果: **PENDING_APPROVAL** → 承認通知 → 承認画面（端末認証）→ ACTIVE。
電池が 20% 未満のときだけ `alarm.schedule` で 10 分後に `battery.low` を発火する
（`alarm.*` は Tier 1 なので、承認していないと `E_PERMISSION_DENIED`）。

---

## Tier 2: `tier2_weather.js`

| 列 | 値 |
| --- | --- |
| A `entry_id` | `weather:daily` |
| B `name` | 天気の取得 |
| C `enabled` | TRUE |
| D `code` | `tier2_weather.js` の全文 |
| E `triggers_json` | `[{"key":"morning","type":"DAILY_AT","params":{"time":"06:45"}}]` |
| F `declared_permissions_json` | `["http.get","log.error","log.info","log.warn","notify.show"]` |
| G `network_allowlist_json` | `["api.open-meteo.com"]` |
| H `min_app_version` | `0` |

期待結果: **PENDING_APPROVAL**。承認画面に通信先 `api.open-meteo.com` が表示され、
**生体認証のみ**で承認できる（生体未登録の端末では承認不可）。
承認後 06:45 に実行され、`Muse.http.get` が `E_PERMISSION_DENIED` を返す場合は
allowlist か承認範囲の不整合を疑う（`security_events` に `PERMISSION_VIOLATION`。

---

## 動作確認の順序（設計書 §5.2 の完了条件）

1. **Tier 0 が自動で ACTIVE** になり実行される
2. **Tier 1 が PENDING_APPROVAL** になり、承認後に実行される
3. 承認後に DB の `code` を 1 文字変える → 実行が **BLOCKED_HASH** で止まり `SUSPENDED`
   （`sqlite3` で直接書き換えるか、デバッグビルドの検査画面を使う）
4. Tier 2 の `a11y.readScreen` が denylist パッケージ（設定アプリ等）で **E_PERMISSION_DENIED**

1〜2 はこのサンプルで確認できる。3〜4 は実機でのみ確認可能（CI では検証できない）。
