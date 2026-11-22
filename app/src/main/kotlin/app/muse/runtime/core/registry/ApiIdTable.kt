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
