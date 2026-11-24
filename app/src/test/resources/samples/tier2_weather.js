// Muse Runtime — Tier 2 サンプル（生体認証のみで承認・承認期限 90 日）
//
// api_id: http.get / log.info / log.warn / log.error / notify.show
// トリガー: DAILY_AT 06:45
// 通信先（networkAllowlist）: api.open-meteo.com
//
// 設計書 §3.5 の http 共通制限:
//   - https のみ
//   - 承認済み allowlist のホストに完全一致（または *.example.com 形式）
//   - 名前解決後の IP を接続直前に検証（private / loopback / メタデータは拒否）
//   - リダイレクトは最大 3 回、各ホップで再検証
// 承認画面には「api.open-meteo.com へ通信する」ことが表示される。
// allowlist に無いホストへは E_PERMISSION_DENIED（承認を広げない限り絶対に出られない）。

const url =
  'https://api.open-meteo.com/v1/forecast' +
  '?latitude=37.13&longitude=138.77' + // 十日町市付近
  '&current=temperature_2m,weather_code' +
  '&timezone=Asia%2FTokyo';

try {
  const res = await Muse.http.get(url, { timeoutMs: 8000 });
  if (res.status !== 200) {
    Muse.log.warn('weather status=' + res.status);
  } else {
    const data = JSON.parse(res.body);
    const current = data.current || {};
    const temperature = current.temperature_2m;
    await Muse.notify.show({
      title: '今日の天気',
      body: '気温 ' + temperature + '℃（コード ' + current.weather_code + '）',
    });
    Muse.log.info('weather ok');
  }
} catch (e) {
  // 失敗理由（E_PERMISSION_DENIED / E_OS_RESTRICTED / E_TIMEOUT など）だけを記録する。
  // 本文や URL はログに出さない（INV-8）。
  Muse.log.error('weather failed: ' + String(e && e.code ? e.code : 'unknown'));
}
