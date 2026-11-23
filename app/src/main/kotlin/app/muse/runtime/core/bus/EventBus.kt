// ASSUMPTION: 設計書 §0.2 の「IEventBus.post = EventBus.post(MuseEvent): イベント発火→一致トリガー検索→
//             実行キューへ」を満たす。ここでは検索と順序付け（priority 降順）だけを行い、
//             実行は [dispatcher] に委譲する。
// ASSUMPTION: 同一イベントに対する実行は priority の降順 → trigger_id の昇順で逐次実行する
//             （NeoForge の EventPriority に相当する順序を決定論的にするため）。
// ASSUMPTION: キルスイッチ（§4.6）中は [halt] で受付を拒否する。実行中のコルーチンは呼び出し側が
//             cancel する（ExecutionScheduler の契約と同じ）。
// ASSUMPTION: `CUSTOM_EVENT` は名前空間付きの完全名（`ns.name`）で照合する。シートの
//             CUSTOM_EVENT トリガーの params.name が `ns.name` の場合と `name` の場合の両方を
//             受理する（namespace が一致する場合のみ後者を許す）。
// ASSUMPTION: 連鎖深度（上限3）は MuseEvent が持ち、EventDispatcher が子イベントを作る。
// INV-8: ログ・例外に payload の中身を出さない（種別と件数のみ）。
package app.muse.runtime.core.bus

import app.muse.runtime.core.MuseEvent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * イベントの受付（設計書 §0.2）。
 */
interface EventBus {
    /**
     * イベントを投稿する。
     *
     * @return 実行に回したトリガー数（0 は該当なし・停止中）
     */
    suspend fun post(event: MuseEvent): Int

    /** キルスイッチ（設計書 §4.6）。 */
    fun halt()

    fun resume()

    val isHalted: Boolean
}

/**
 * 標準実装。
 *
 * @param findTriggers イベント種別に一致する有効トリガー（優先順位の生データ）
 * @param dispatch 1 トリガーの実行（[EventDispatcher] が実装する）
 */
class DefaultEventBus(
    private val findTriggers: suspend (event: MuseEvent) -> List<MatchedTrigger>,
    private val dispatch: suspend (event: MuseEvent, trigger: MatchedTrigger) -> Unit,
) : EventBus {

    /** 同一イベントの直列化（priority 順の逐次実行を保証する）。 */
    private val lock = Mutex()

    private val halted = AtomicBoolean(false)

    override val isHalted: Boolean get() = halted.get()

    override suspend fun post(event: MuseEvent): Int {
        if (halted.get()) return 0
        return lock.withLock {
            if (halted.get()) return@withLock 0
            val matches = findTriggers(event).sortedWith(
                compareByDescending<MatchedTrigger> { it.priority }.thenBy { it.triggerId },
            )
            var dispatched = 0
            matches.forEach { trigger ->
                if (halted.get()) return@withLock dispatched
                dispatch(event, trigger)
                dispatched++
            }
            dispatched
        }
    }

    override fun halt() {
        halted.set(true)
    }

    override fun resume() {
        halted.set(false)
    }
}
