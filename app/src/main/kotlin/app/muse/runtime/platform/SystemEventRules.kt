// ASSUMPTION: 設計書 §2.4 の BATTERY / NETWORK_CHANGED / SCREEN の判定規則を Android API から
//             切り離して 1 ファイルに置く。理由:
//             (1) ユニットテスト（JVM・Android 未起動）で規則だけを検証できる
//             (2) 受信機（SystemEventReceiver）は「現在値の取得」と「イベント化」だけを行う
//             設計書のパラメータ名（below / above / charging、to、state）はここが単一情報源。
// INV-8: 判定結果に SSID・IP アドレス・画面テキストを含めない。
package app.muse.runtime.platform

/**
 * 電池状態（設計書 §2.4 BATTERY）。
 */
enum class BatteryState(val wireValue: String) {
    LOW("low"),
    OK("ok"),
    CHARGING("charging"),
    ;

    /**
     * シートの params に照合する。
     *
     * - `charging` が指定されていれば充電状態のみで判定する
     * - `below` / `above` は「充電していないとき」の残量に対して判定する
     */
    fun matches(params: BatteryParams, percent: Int, charging: Boolean): Boolean {
        if (params.charging) return charging
        if (charging) return false
        val below = params.below
        val above = params.above
        if (below == null && above == null) return this == OK
        return (below == null || percent < below) && (above == null || percent >= above)
    }

    companion object {
        /** 既定の「低電池」しきい値（params が無い場合の表示用）。 */
        const val LOW_THRESHOLD = 20

        fun of(percent: Int, charging: Boolean): BatteryState = when {
            charging -> CHARGING
            percent < LOW_THRESHOLD -> LOW
            else -> OK
        }
    }
}

/**
 * BATTERY トリガーの params（設計書 §2.4）。
 */
data class BatteryParams(
    val below: Int? = null,
    val above: Int? = null,
    val charging: Boolean = false,
)

/**
 * ネットワーク種別（設計書 §2.4 NETWORK_CHANGED の `to`）。
 */
enum class NetworkType(val value: String) {
    WIFI("wifi"),
    CELLULAR("cellular"),
    NONE("none"),
    ;

    companion object {
        /** Android の capabilities を文字列に落とす（受信機側で使う）。 */
        fun ofRaw(raw: String?): NetworkType = values().firstOrNull { it.value == raw } ?: NONE
    }
}

/**
 * 画面状態（設計書 §2.4 SCREEN の `state`）。
 */
enum class ScreenState(val value: String) {
    ON("on"),
    OFF("off"),
    UNLOCKED("unlocked"),
    ;

    companion object {
        /** ACTION_SCREEN_ON / OFF / USER_PRESENT の文字列から引く（受信機側で使う）。 */
        fun ofAction(action: String?): ScreenState? = when (action) {
            "android.intent.action.SCREEN_ON" -> ON
            "android.intent.action.SCREEN_OFF" -> OFF
            "android.intent.action.USER_PRESENT" -> UNLOCKED
            else -> null
        }
    }
}
