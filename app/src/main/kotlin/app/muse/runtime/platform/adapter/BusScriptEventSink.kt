// ASSUMPTION: 設計書 §3.3 の `event.emit` は「連鎖の最上位から」発火する契約にする（depth=0）。
//             理由: ExecutionContext は depth（イベント連鎖の深さ）を保持しておらず、
//             実行中の revision の深さを知る正規の経路が無い。depth を持たせると
//             ScriptRunner の変更（P3 の検証済み経路）まで波及するため、P6 では
//             「emit は常に depth=0 の新しい連鎖」として扱う。
//             → 連鎖爆発は EventBus の直列化と各実行のタイムアウト（30 秒）で抑止される。
//             深さの厳密な伝播は INV-1 に触れない範囲で P7 の設計改善候補とする。
// ASSUMPTION: ハンドラは非同期（EventApi が async で JS に Promise を返す）ため、
//             post の戻り値（合致トリガー数）は捨てる。
// INV-8: ペイロードの内容をログに出さない。
package app.muse.runtime.platform.adapter

import app.muse.runtime.bridge.tier0.ScriptEventSink
import app.muse.runtime.core.MuseEvent
import app.muse.runtime.core.bus.EventBus
import app.muse.runtime.engine.ExecutionContext

/**
 * `event.emit` の配信先（設計書 §3.3）。
 */
class BusScriptEventSink(
    private val eventBus: EventBus,
) : ScriptEventSink {

    override suspend fun emit(ctx: ExecutionContext, fullyQualifiedName: String, payload: Map<String, Any?>) {
        eventBus.post(
            MuseEvent(
                type = MuseEvent.TYPE_CUSTOM_EVENT,
                // EventDispatcher は payload["name"] で trigger を照合する（P4 の契約）
                payload = payload + mapOf("name" to fullyQualifiedName),
                firedAt = System.currentTimeMillis(),
                depth = 0,
                source = MuseEvent.Source.SCRIPT,
            ),
        )
    }
}
