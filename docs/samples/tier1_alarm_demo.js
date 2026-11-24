// Muse Runtime — Tier 1 サンプル（端末認証による承認が必要）
//
// api_id: device.battery / alarm.schedule / log.info / notify.show / time.now
// トリガー: EVERY 2 時間
//
// 設計書 §3.4。alarm.schedule は「自スクリプトの CUSTOM_EVENT を指定時刻に発火する」
// 自アプリ内アラームで、同 entry 20 件まで。ここでは電池が少ないときだけ
// 10 分後に自分自身（battery.low）を発火する。

const battery = Muse.device.battery();
Muse.log.info('battery=' + battery.level + '% charging=' + battery.charging);

if (battery.charging) {
  Muse.log.info('充電中なので何もしない');
} else if (battery.level < 20) {
  // 電池が少ない: 10 分後に「battery.low」を発火する（Tier 1 の承認範囲内）
  const atMs = Muse.time.now() + 10 * 60 * 1000;
  const alarm = await Muse.alarm.schedule({
    atMs,
    eventName: 'battery.low',
    payload: { level: battery.level },
  });
  await Muse.notify.show({
    title: '電池が少なくなっています',
    body: '残り ' + battery.level + '%。10 分後に再確認します。',
  });
  Muse.log.info('scheduled battery.low: ' + alarm.alarmId);
} else {
  Muse.log.info('電池は十分です');
}
