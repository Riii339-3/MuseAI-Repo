// Muse Runtime — Tier 0 サンプル（自動承認・承認不要）
//
// api_id: log.info / notify.show / time.now / kv.set
// トリガー: DAILY_AT 07:30
//
// 設計書 §3.3 の API だけを使う。Tier 0 は「影響が自アプリ内」に閉じる。
// 実行は毎回ハッシュ + MAC の検証を通る（このファイルを 1 文字でも変えると ACTIVE でも実行されない）。

const now = Muse.time.now();
const dateKey = new Date(now).toISOString().slice(0, 10);

// 前回いつ動いたかを KV に残す（entry 合計 1MB / 1 キー 64KB まで）
await Muse.kv.set('lastRun.date', dateKey);
await Muse.kv.set('lastRun.at', String(now));

Muse.log.info('tier0 hello: ' + dateKey);

await Muse.notify.show({
  title: 'Muse',
  body: 'おはようございます（' + dateKey + '）',
});
