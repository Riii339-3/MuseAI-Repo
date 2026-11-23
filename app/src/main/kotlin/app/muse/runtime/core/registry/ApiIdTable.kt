// ASSUMPTION: 設計書 §3.6「ここに無い関数を呼ぶスクリプトは『未知API』として静的解析で拒否する」を
//             満たすため、api_id の集合と Tier の表を Android 非依存の純粋データとして 1 か所に置く。
//             ここは [app.muse.runtime.core.registry.BridgeRegistry] の「宣言部分」であり、
//             実装（handler）は各 ApiDescriptor が持つ。両者の一致は [DefaultBridgeRegistry] の
//             構築時アサーションと BridgeRegistryContractTest で検証する（INV-2）。
// ASSUMPTION: 表は設計書 §3.3〜§3.5 の行をそのまま写したもの。追加・削除は設計書の変更を要する。
package app.muse.runtime.core.registry

import app.muse.runtime.core.Tier

/**
 * api_id → Tier の宣言表（設計書 §3.3 / §3.4 / §3.5）。
 */
object ApiIdTable {

    /** Tier 0（Safe）。 */
    val TIER_ZERO: List<String> = buildList {
        addAll(listOf("log.debug", "log.info", "log.warn", "log.error"))
        addAll(listOf("kv.get", "kv.set", "kv.delete", "kv.keys"))
        addAll(listOf("time.now", "time.info"))
        add("sleep")
        addAll(listOf("device.battery", "device.network", "device.screen", "device.vibrate"))
        add("notify.show")
        add("event.emit")
        add("audio.getVolume")
    }

    /** Tier 1（Elevated）。 */
    val TIER_ONE: List<String> = buildList {
        addAll(listOf("alarm.schedule", "alarm.cancel", "alarm.list", "alarm.setClock"))
        addAll(listOf("audio.setVolume", "audio.setRingerMode"))
        addAll(listOf("app.launch", "app.openUrl", "app.isInstalled"))
        add("tts.speak")
        add("clipboard.write")
    }

    /** Tier 2（Critical）。 */
    val TIER_TWO: List<String> = buildList {
        addAll(
            listOf(
                "a11y.isConnected",
                "a11y.currentPackage",
                "a11y.readScreen",
                "a11y.findNodes",
                "a11y.click",
                "a11y.tap",
                "a11y.swipe",
                "a11y.typeText",
                "a11y.globalAction",
            ),
        )
        addAll(listOf("http.get", "http.post"))
        add("clipboard.read")
    }

    /** 全 api_id → Tier。 */
    val all: Map<String, Tier> = buildMap {
        TIER_ZERO.forEach { put(it, Tier.SAFE) }
        TIER_ONE.forEach { put(it, Tier.ELEVATED) }
        TIER_TWO.forEach { put(it, Tier.CRITICAL) }
    }

    /**
     * 承認画面に出す日本語の説明（設計書 §4.4-2:「api_id と日本語説明」）。
     *
     * ASSUMPTION: 説明文は UI 表示専用の付帯情報であり、Tier 判定には使わない（INV-2）。
     *             表に無い api_id は UI 側で api_id をそのまま出す（fail-visible）。
     */
    val descriptions: Map<String, String> = buildMap {
        // ---- Tier 0 ----
        put("log.debug", "デバッグログの記録")
        put("log.info", "情報ログの記録")
        put("log.warn", "警告ログの記録")
        put("log.error", "エラーログの記録")
        put("kv.get", "保存値の読出し（スクリプト内）")
        put("kv.set", "保存値の書込み（スクリプト内）")
        put("kv.delete", "保存値の削除")
        put("kv.keys", "保存キーの一覧")
        put("time.now", "現在時刻の取得")
        put("time.info", "タイムゾーン・現在時刻の情報")
        put("sleep", "待機")
        put("device.battery", "電池残量・充電状態の取得")
        put("device.network", "ネットワーク種別の取得")
        put("device.screen", "画面の点灯状態の取得")
        put("device.vibrate", "バイブレーション")
        put("notify.show", "通知の表示")
        put("event.emit", "独自イベントの発火")
        put("audio.getVolume", "音量の取得")
        // ---- Tier 1 ----
        put("alarm.schedule", "指定時刻にこのスクリプトを実行")
        put("alarm.cancel", "予約した実行の取消")
        put("alarm.list", "予約済み実行の一覧")
        put("alarm.setClock", "時計アプリへのアラーム設定")
        put("audio.setVolume", "音量の変更")
        put("audio.setRingerMode", "着信音モードの変更")
        put("app.launch", "他のアプリの起動")
        put("app.openUrl", "ブラウザで URL を開く")
        put("app.isInstalled", "アプリのインストール確認")
        put("tts.speak", "音声の読み上げ")
        put("clipboard.write", "クリップボードへの書込み")
        // ---- Tier 2 ----
        put("a11y.isConnected", "画面操作サービスの接続確認")
        put("a11y.currentPackage", "前面アプリの取得")
        put("a11y.readScreen", "画面の内容を読む（パスワード欄は除外）")
        put("a11y.findNodes", "画面上の要素を探す")
        put("a11y.click", "画面の要素をタップする")
        put("a11y.tap", "画面の座標をタップする")
        put("a11y.swipe", "画面をスワイプする")
        put("a11y.typeText", "画面の入力欄に文字を入力する")
        put("a11y.globalAction", "戻る・ホームなどのシステム操作")
        put("http.get", "承認済みドメインへの HTTP GET")
        put("http.post", "承認済みドメインへの HTTP POST")
        put("clipboard.read", "クリップボードの読出し")
    }

    /** 設計書 §2.4 のトリガー種別 → Tier。 */
    val triggerTiers: Map<String, Tier> = mapOf(
        "MANUAL" to Tier.SAFE,
        "ON_BOOT" to Tier.SAFE,
        "ON_SYNC_DONE" to Tier.SAFE,
        "AT_TIME" to Tier.SAFE,
        "DAILY_AT" to Tier.SAFE,
        "EVERY" to Tier.SAFE,
        "BATTERY" to Tier.SAFE,
        "NETWORK_CHANGED" to Tier.SAFE,
        "SCREEN" to Tier.SAFE,
        "CUSTOM_EVENT" to Tier.SAFE,
        // 他アプリの利用状況を観測するため Tier 2（設計書 §2.4）
        "APP_FOREGROUND" to Tier.CRITICAL,
    )
}
