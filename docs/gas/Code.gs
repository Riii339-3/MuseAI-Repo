/**
 * Muse Runtime — GAS Web App 側のサンプル実装（設計書 §2.5）。
 *
 * 役割: Google スプレッドシートを「スクリプトの台帳」として読み、
 *       Muse Runtime が期待する JSON（schemaVersion / generatedAt / cursor /
 *       entries[] / tombstones[] / sig）を返す。
 *
 * ── 重要な前提 ──────────────────────────────────────────────
 * 1. このコードは「同期経路」であり、信頼の根拠ではない。
 *    最終防衛線は端末側の承認ゲート（設計書 §4.1）。ここが乗っ取られても、
 *    未承認の内容は実行されない（ハッシュ + Keystore MAC で拒否される）。
 * 2. 共有シークレット（SHARED_SECRET）は **スクリプトプロパティ** に置く。
 *    ソースに直書きしない。Muse Runtime の設定画面と同じ値を入力する。
 * 3. sig は「generatedAt + "\n" + 正規化した entries 配列」の HMAC-SHA256（hex 小文字）。
 *    正規化の手順は端末の SyncNormalizer と 1 バイトも違ってはならない。
 *    詳細は docs/README の「一致仕様」を参照。
 *
 * ── デプロイ手順（設計書 §5.1 の事前準備）────────────────────
 * 1. スプレッドシートを新規作成し、下の setupSheet_() を 1 回実行してヘッダを作る。
 * 2. プロジェクトの設定 → スクリプト プロパティに SHARED_SECRET を登録する
 *    （32 文字以上。端末の設定画面と同じ値）。
 * 3. デプロイ → 新しいデプロイ → 種類「ウェブアプリ」
 *    実行ユーザー: 自分 / アクセスできるユーザー: 自分のみ
 * 4. 発行された URL（…/exec）を Muse Runtime の設定画面に入力する。
 *
 * ── シート構成 ──────────────────────────────────────────────
 * シート名: scripts
 *   A entry_id        `namespace:path`（^[a-z0-9_]+:[a-z0-9_/]+$）
 *   B name            表示名
 *   C enabled         TRUE / FALSE
 *   D code            JS 全文（セル内改行可）
 *   E triggers_json   トリガー配列の JSON 文字列（空欄可）
 *   F declared_permissions_json  api_id 配列の JSON 文字列（空欄可）
 *   G network_allowlist_json     Tier 2 の通信先配列（空欄可）
 *   H min_app_version 整数（空欄は 0）
 *   I updated_at      更新時刻（epoch ms。空欄は書き込み時に自動）
 *   J deleted         TRUE なら tombstone
 */

var SHEET_NAME = 'scripts';
var SHARED_SECRET_PROPERTY = 'SHARED_SECRET';
var SCHEMA_VERSION = 1;

/** 最大件数（端末側 SyncDtos.MAX_ENTRIES と一致させる）。 */
var MAX_ENTRIES = 200;

// ---------------------------------------------------------------------------
// エントリポイント
// ---------------------------------------------------------------------------

/**
 * GET ハンドラ。`?cursor=<前回のカーソル>` を受ける。
 *
 * ASSUMPTION: カーソルは `updated_at` の epoch ms を文字列化したもの。
 *             それ以降に更新された行だけを返す差分同期にする
 *             （初回は cursor 無し = 全件。端末は全件時に「消えた行」を tombstone 扱いする）。
 */
function doGet(e) {
  try {
    var params = (e && e.parameter) || {};
    var cursor = params.cursor ? String(params.cursor) : null;
    var since = cursor ? Number(cursor) : 0;
    if (cursor && (!isFinite(since) || since < 0)) {
      return jsonError_(400, 'invalid cursor');
    }

    var payload = buildEnvelope_(since);
    var body = JSON.stringify(payload);
    return ContentService.createTextOutput(body).setMimeType(ContentService.MimeType.JSON);
  } catch (err) {
    // INV-8: 例外内容（セルの中身を含み得る）を外へ出さない
    return jsonError_(500, 'internal error');
  }
}

/** POST は受け付けない（同期は GET のみ）。 */
function doPost(e) {
  return jsonError_(405, 'method not allowed');
}

// ---------------------------------------------------------------------------
// セットアップ（エディタから 1 回だけ手動実行する）
// ---------------------------------------------------------------------------

/**
 * `scripts` シートとヘッダを作る。既にある場合はヘッダだけ整える（データは消さない）。
 * 実行後、メニューの「表示 → ログ」に完了メッセージが出る。
 */
function setupSheet_() {
  var book = SpreadsheetApp.getActiveSpreadsheet();
  var sheet = book.getSheetByName(SHEET_NAME) || book.insertSheet(SHEET_NAME);
  var header = [
    'entry_id', 'name', 'enabled', 'code', 'triggers_json',
    'declared_permissions_json', 'network_allowlist_json',
    'min_app_version', 'updated_at', 'deleted'
  ];
  sheet.getRange(1, 1, 1, header.length).setValues([header]).setFontWeight('bold');
  sheet.setFrozenRows(1);
  sheet.getRange(1, 4).setNote('JS 全文。セル内改行（Alt+Enter / Ctrl+Enter）で複数行を入力できます。');
  sheet.getRange(1, 5).setNote('例: [{"key":"daily","type":"DAILY_AT","params":{"time":"07:30"}}]');
  sheet.getRange(1, 9).setNote('空欄なら同期時に自動で埋めます。');
  Logger.log('setupSheet_: ready. Secrets are read from script property ' + SHARED_SECRET_PROPERTY);
}

/**
 * トリガ: シートの編集時に `updated_at` を自動更新する（カーソル同期の前提）。
 * エディタの「トリガー」画面で onEdit を「スプレッドシートから」「編集時」に登録する。
 */
function onEdit(e) {
  try {
    var range = e && e.range;
    if (!range) return;
    var sheet = range.getSheet();
    if (sheet.getName() !== SHEET_NAME) return;
    var row = range.getRow();
    if (row < 2) return;
    // I 列（updated_at）を現在時刻にする
    sheet.getRange(row, 9).setValue(Date.now());
  } catch (err) {
    // 編集フックの失敗はユーザー操作を妨げない
  }
}

// ---------------------------------------------------------------------------
// JSON 組み立て
// ---------------------------------------------------------------------------

function buildEnvelope_(sinceMs) {
  var rows = readRows_();
  var entries = [];
  var tombstones = [];
  var maxUpdatedAt = sinceMs;

  rows.forEach(function (row) {
    if (!row.entryId) return;
    if (row.updatedAt > maxUpdatedAt) maxUpdatedAt = row.updatedAt;
    if (row.deleted) {
      tombstones.push(row.entryId);
      return;
    }
    if (sinceMs > 0 && row.updatedAt <= sinceMs) return; // 差分: 変更なし
    entries.push(entryToJson_(row));
  });

  // 全件同期（cursor 無し）のときは deleted 行も「entries に無い」ことで伝わる。
  // tombstones は差分時にも常に返す（端末は tombstone を即時反映する）。
  var generatedAt = Date.now();
  var sig = sign_(generatedAt, entries);

  return {
    schemaVersion: SCHEMA_VERSION,
    generatedAt: generatedAt,
    cursor: String(maxUpdatedAt),
    entries: entries,
    tombstones: unique_(tombstones),
    sig: sig
  };
}

/** シート 1 行 → 端末が期待する entry オブジェクト。 */
function entryToJson_(row) {
  return {
    entryId: row.entryId,
    name: row.name || row.entryId,
    enabled: row.enabled,
    code: row.code,
    triggers: parseJsonArray_(row.triggersJson, 'triggers', row.entryId),
    declaredPermissions: parseJsonArray_(row.declaredPermissionsJson, 'declaredPermissions', row.entryId),
    networkAllowlist: parseJsonArray_(row.networkAllowlistJson, 'networkAllowlist', row.entryId),
    minAppVersion: row.minAppVersion
  };
}

function readRows_() {
  var sheet = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET_NAME);
  if (!sheet) throw new Error('sheet not found: ' + SHEET_NAME);
  var lastRow = sheet.getLastRow();
  if (lastRow < 2) return [];
  var values = sheet.getRange(2, 1, lastRow - 1, 10).getValues();
  var rows = [];
  for (var i = 0; i < values.length && rows.length < MAX_ENTRIES; i++) {
    var r = values[i];
    var entryId = String(r[0] || '').trim();
    if (!entryId) continue;
    rows.push({
      entryId: entryId,
      name: String(r[1] || '').trim(),
      enabled: toBool_(r[2], true),
      code: String(r[3] == null ? '' : r[3]),
      triggersJson: String(r[4] == null ? '' : r[4]),
      declaredPermissionsJson: String(r[5] == null ? '' : r[5]),
      networkAllowlistJson: String(r[6] == null ? '' : r[6]),
      minAppVersion: toInt_(r[7], 0),
      updatedAt: toInt_(r[8], 0),
      deleted: toBool_(r[9], false)
    });
  }
  return rows;
}

// ---------------------------------------------------------------------------
// 署名（端末の SyncNormalizer + HmacSyncSignatureVerifier と一致させる）
// ---------------------------------------------------------------------------

/**
 * 署名対象 = `generatedAt + "\n" + canonicalStringify(entriesArray)`
 *
 * 端末の正規化（SyncNormalizer.signaturePayload）:
 *   entriesJson = entries.map(entryToJson) を各要素キーソートした配列
 *   normalized  = その配列（キーソート。配列の順序は保持）
 *   payload     = "${generatedAt}\n$normalized"
 *
 * entryToJson（端末側）は次の形。**キー名・値の型・並び順を変えてはならない**:
 *   entryId, name, enabled, code, declaredPermissions, networkAllowlist,
 *   minAppVersion, triggers
 *   triggers の各要素: key, type, params, [requiredTier], enabled, priority,
 *                      [misfirePolicy], [minIntervalMs]
 *   params はキーソート。code は BOM 除去 + CRLF/CR → LF に正規化する。
 */
function sign_(generatedAt, entries) {
  var normalized = canonicalStringify(normalizeEntries_(entries));
  var payload = String(generatedAt) + '\n' + normalized;
  return hmacSha256Hex_(payload, getSecret_());
}

/** 端末の entryToJson と同じ形に落とし、triggers を正規化する。 */
function normalizeEntries_(entries) {
  return entries.map(function (entry) {
    var triggers = (entry.triggers || []).map(function (t) {
      var normalized = {
        key: String(t.key),
        type: String(t.type),
        params: t.params || {},
        enabled: t.enabled !== false,
        priority: toInt_(t.priority, 0)
      };
      if (t.requiredTier !== undefined && t.requiredTier !== null) {
        normalized.requiredTier = toInt_(t.requiredTier, 0);
      }
      if (t.misfirePolicy !== undefined && t.misfirePolicy !== null) {
        normalized.misfirePolicy = String(t.misfirePolicy);
      }
      if (t.minIntervalMs !== undefined && t.minIntervalMs !== null) {
        normalized.minIntervalMs = toInt_(t.minIntervalMs, 0);
      }
      return normalized;
    });
    return {
      entryId: String(entry.entryId),
      name: String(entry.name),
      enabled: entry.enabled !== false,
      code: normalizeCode_(String(entry.code)),
      declaredPermissions: (entry.declaredPermissions || []).map(String),
      networkAllowlist: (entry.networkAllowlist || []).map(String).sort(),
      minAppVersion: toInt_(entry.minAppVersion, 0),
      triggers: triggers
    };
  });
}

/** 端末の SyncNormalizer.normalizeCode と同じ（BOM 除去・CRLF/CR → LF）。 */
function normalizeCode_(code) {
  var out = code;
  if (out.charCodeAt(0) === 0xFEFF) out = out.substring(1);
  out = out.replace(/\r\n/g, '\n');
  out = out.replace(/\r/g, '\n');
  return out;
}

/**
 * キーソートした決定的 JSON（配列の順序は保持、オブジェクトのキーは昇順）。
 *
 * ASSUMPTION: エスケープは JSON.stringify に任せる。端末側（kotlinx.serialization）も
 *             同じく最小限のエスケープ（`"` `\` 制御文字）を行うため一致する。
 *             ただし非 ASCII は両者とも生のまま出力する（\uXXXX へ変換しない）。
 */
function canonicalStringify(value) {
  if (value === null || value === undefined) return 'null';
  if (Array.isArray(value)) {
    return '[' + value.map(canonicalStringify).join(',') + ']';
  }
  if (typeof value === 'object') {
    var keys = Object.keys(value).sort();
    var parts = [];
    keys.forEach(function (key) {
      if (value[key] === undefined) return;
      parts.push(JSON.stringify(key) + ':' + canonicalStringify(value[key]));
    });
    return '{' + parts.join(',') + '}';
  }
  if (typeof value === 'number') {
    if (!isFinite(value)) return 'null';
    // 整数はそのまま、小数は JS 既定の表現（端末側も Double を同じ規則で出す）
    return JSON.stringify(value);
  }
  return JSON.stringify(value);
}

function hmacSha256Hex_(message, secret) {
  var raw = Utilities.computeHmacSha256Signature(message, secret);
  return raw.map(function (byte) {
    var v = (byte < 0 ? byte + 256 : byte).toString(16);
    return v.length === 1 ? '0' + v : v;
  }).join('');
}

function getSecret_() {
  var secret = PropertiesService.getScriptProperties().getProperty(SHARED_SECRET_PROPERTY);
  if (!secret || secret.length < 32) {
    throw new Error('SHARED_SECRET is not configured (32 chars or more)');
  }
  return secret;
}
