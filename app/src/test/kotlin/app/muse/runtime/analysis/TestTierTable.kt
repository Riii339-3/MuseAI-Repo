// ASSUMPTION: 設計書 §3 の api_id → Tier 対応の「テスト用」コピー。
//             本番の単一情報源は BridgeRegistry（P3）であり、この表はテストでのみ使う。
//             P3 で BridgeRegistryContractTest が本表と BridgeRegistry の一致を検証する。
package app.muse.runtime.analysis

import app.muse.runtime.core.Tier

object TestTierTable {

    val all: Map<String, Tier> = buildMap {
        listOf("debug", "info", "warn", "error").forEach { put("log.$it", Tier.SAFE) }
        listOf("get", "set", "delete", "keys").forEach { put("kv.$it", Tier.SAFE) }
        listOf("now", "info").forEach { put("time.$it", Tier.SAFE) }
        put("sleep", Tier.SAFE)
        listOf("battery", "network", "screen", "vibrate").forEach { put("device.$it", Tier.SAFE) }
        put("notify.show", Tier.SAFE)
        put("event.emit", Tier.SAFE)
        put("audio.getVolume", Tier.SAFE)

        listOf("schedule", "cancel", "list", "setClock").forEach { put("alarm.$it", Tier.ELEVATED) }
        listOf("setVolume", "setRingerMode").forEach { put("audio.$it", Tier.ELEVATED) }
        listOf("launch", "openUrl", "isInstalled").forEach { put("app.$it", Tier.ELEVATED) }
        put("tts.speak", Tier.ELEVATED)
        put("clipboard.write", Tier.ELEVATED)

        listOf(
            "isConnected", "currentPackage", "readScreen", "findNodes", "click", "tap", "swipe", "typeText", "globalAction",
        ).forEach { put("a11y.$it", Tier.CRITICAL) }
        listOf("get", "post").forEach { put("http.$it", Tier.CRITICAL) }
        put("clipboard.read", Tier.CRITICAL)
    }

    fun tierOf(apiId: String): Tier? = all[apiId]
}
