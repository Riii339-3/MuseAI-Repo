# GAS Web App（同期のサーバ側）

`Code.gs` は設計書 §2.5 の同期 JSON を返す最小実装です。**信頼の根拠ではありません**
（最終防衛線は端末側の承認ゲート。ここが乗っ取られても未承認の内容は実行されません）。

## セットアップ

1. Google スプレッドシートを新規作成 → 拡張機能 → Apps Script。
2. `Code.gs` の全文を貼り付ける。
3. `setupSheet_()` を 1 回実行して `scripts` シートとヘッダを作る。
4. プロジェクトの設定 → スクリプト プロパティ →
   `SHARED_SECRET` に **32 文字以上**のランダム文字列を登録する。
5. デプロイ → 新しいデプロイ → ウェブアプリ
   - 実行ユーザー: **自分**
   - アクセスできるユーザー: **自分のみ**
6. 発行された `…/exec` の URL を Muse Runtime の設定画面に入力し、
   同じ `SHARED_SECRET` を「共有シークレット」に入力する。

> URL とシークレットは **アプリのビルドに埋め込みません**（設計書 §1.6）。
> 端末の Keystore（AES-GCM）で暗号化して DataStore に保存します。

## シート `scripts` の列

| 列 | 名前 | 例 |
| --- | --- | --- |
| A | `entry_id` | `hello:morning`（`^[a-z0-9_]+:[a-z0-9_/]+$`） |
| B | `name` | 朝の挨拶 |
| C | `enabled` | `TRUE` / `FALSE` |
| D | `code` | JS 全文（セル内改行可） |
| E | `triggers_json` | `[{"key":"daily","type":"DAILY_AT","params":{"time":"07:30"}}]` |
| F | `declared_permissions_json` | `["log.info","notify.show"]` |
| G | `network_allowlist_json` | `["api.open-meteo.com"]` |
| H | `min_app_version` | `0` |
| I | `updated_at` | epoch ms（空欄なら同期時に自動） |
| J | `deleted` | `TRUE` で削除（tombstone） |

`docs/samples/sheets/*.tsv` をシートへそのまま貼り付けると、A〜J が 1 行で入ります
（`code` 列に改行が含まれるため、貼り付け後に D 列のセル内改行として保持されます）。

## 一致仕様（重要）

`sig` は次の **1 バイトも違わない** 文字列の HMAC-SHA256 です（hex 小文字）。

```
generatedAt + "\n" + canonicalJSON(entries)
```

`canonicalJSON` の規則（端末 `SyncNormalizer` と同一）:

1. 各 entry を次のキーだけに絞る（**キー名・値の型を変えない**）:
   `entryId` `name` `enabled` `code` `declaredPermissions` `networkAllowlist`
   `minAppVersion` `triggers`
2. `triggers[]` の各要素は `key` `type` `params` `enabled` `priority` と、
   存在する場合のみ `requiredTier` `misfirePolicy` `minIntervalMs`。
3. すべてのオブジェクトのキーを昇順に並べる。**配列の順序は保持**する。
4. `code` は BOM 除去 + CRLF/CR → LF に正規化する。
5. `networkAllowlist` は昇順にソートする。
6. 非 ASCII は生のまま出力する（`\uXXXX` へ変換しない）。
7. `params` の数値は整数ならそのまま、真偽値は `true`/`false`。

この一致は CI の `GasFixtureSignatureTest` が固定しています
（`app/src/test/resources/gas/fixture_response.json` の `sig` を検証）。
Kotlin 側の正規化を変えた場合はこのテストが落ちるので、`Code.gs` も同時に更新してください。

## カーソル

- `cursor` は `updated_at` の epoch ms を文字列化したもの。`?cursor=` が無ければ全件。
- 端末は「全件応答」のときだけ「応答から消えた entry」を削除とみなします。
  差分応答では削除は `tombstones` でのみ伝わります。
- `tombstones` は毎回返します（端末は即時反映します）。
