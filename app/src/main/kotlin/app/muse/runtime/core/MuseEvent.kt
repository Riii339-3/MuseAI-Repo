// ASSUMPTION: 設計書 §2.4 のトリガー種別と §0.2 の NeoForge 対応（IEventBus.post）を満たす最小の
//             イベント型。payload は JSON 文字列ではなく型付きの [Map] とし、8KB 制限は
//             event.emit（Tier 0）のブリッジ側で強制する（設計書 §3.3）。
// ASSUMPTION: 連鎖深度（上限3）はイベント自体が持ち、EventDispatcher が加算する。
// ASSUMPTION: 匿名イベント（トリガーキー無しの外部イベント）は triggerKey = null で表す。
package app.muse.runtime.core

/**
 * 実行トリガーとなるイベント（設計書 §0.2 / §2.4）。
 *
 * @property type 正規化済みの種別（例 `AT_TIME` `BATTERY` `CUSTOM_EVENT`）
 * @property payload 種別ごとの付加情報（文字列・数値・真偽値のみ。画面テキスト等は入れない: INV-8）
 * @property firedAt 発火時刻 epoch ms
 * @property depth `event.emit` 連鎖の深さ。0 が起点（設計書 §3.3 の上限3）
 * @property source 発火元（テスト・デバッグでの切り分け用。ログに秘匿値は入れない）
 */
data class MuseEvent(
    val type: String,
    val payload: Map<String, Any?>,
    val firedAt: Long,
    val depth: Int = 0,
    val source: Source = Source.SYSTEM,
) {

    /** 発火元。 */
    enum class Source {
        /** アラーム・受信機・サービスなどの OS 起点。 */
        SYSTEM,

        /** UI からの手動実行。 */
        UI,

        /** スクリプトの `Muse.event.emit` 起点。 */
        SCRIPT,
    }

    init {
        require(type.isNotBlank()) { "event type must not be blank" }
        require(type.length <= MAX_TYPE_LEN) { "event type too long" }
        require(depth in 0..MAX_DEPTH) { "event depth out of range: $depth" }
    }

    /** `event.emit` で子イベントを作る（深度を1つ進める）。 */
    fun child(type: String, payload: Map<String, Any?>): MuseEvent {
        require(depth < MAX_DEPTH) { "event chain depth exceeded" }
        return MuseEvent(type = type, payload = payload, firedAt = firedAt, depth = depth + 1, source = Source.SCRIPT)
    }

    companion object {
        const val MAX_DEPTH = 3
        const val MAX_TYPE_LEN = 64
        const val MAX_PAYLOAD_SERIALIZED_BYTES = 8 * 1024

        /** 代表的なイベント種別（設計書 §2.4 のうちイベントとして流れるもの）。 */
        const val TYPE_ON_BOOT = "ON_BOOT"
        const val TYPE_ON_SYNC_DONE = "ON_SYNC_DONE"
        const val TYPE_CUSTOM_EVENT = "CUSTOM_EVENT"
        const val TYPE_BATTERY = "BATTERY"
        const val TYPE_NETWORK_CHANGED = "NETWORK_CHANGED"
        const val TYPE_SCREEN = "SCREEN"
        const val TYPE_MANUAL = "MANUAL"
        const val TYPE_APP_FOREGROUND = "APP_FOREGROUND"

        /** 便宜上の生成関数（現在時刻で発火）。 */
        fun now(type: String, payload: Map<String, Any?> = emptyMap(), source: Source = Source.SYSTEM): MuseEvent =
            MuseEvent(type = type, payload = payload, firedAt = System.currentTimeMillis(), source = source)
    }
}
