// ASSUMPTION: 設計書 §3.1 の「同時実行は最大2」「Tier 2 を含む実行は全体で1つずつ直列化」を
//             プロセス内のセマフォで実装する（実行は同一プロセスの ForegroundService/Worker から来る）。
// ASSUMPTION: Tier 2 の判定は「承認済み api_id の中に Tier 2 の API があるか」で行う（INV-2:
//             Tier の判断は BridgeRegistry のみ）。
// ASSUMPTION: キルスイッチ（設計書 §4.6）は [halt] で受ける。以後の受付を拒否し、
//             実行中のコルーチンは呼び出し側が [kotlinx.coroutines.Job.cancel] で止める。
// ASSUMPTION: 実行キューは持たない（設計書に無い）。同時実行数を超えた要求は呼び出し側で待たせる。
// ASSUMPTION: スクリプト発イベントの配信は P4 の EventBus が担う。ここでは実行のみ。
// INV-1: 実行に使うコードは ScriptRunner が検証済みバイト列から作る（DB 再読込なし）。
// INV-2: Tier 判定は registry のみ。
// INV-3: 注入は承認済み api_id のみ（ScriptRunner → SandboxFactory）。
// INV-7: status の ACTIVE 化は行わない。
package app.muse.runtime.engine

import app.muse.runtime.core.Tier
import app.muse.runtime.core.registry.BridgeRegistry
import app.muse.runtime.data.db.dao.TriggerDao
import app.muse.runtime.data.db.entity.ExecutionLogEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 1 回の実行要求の受け口（設計書 §3.1）。
 *
 * ASSUMPTION: EventDispatcher / トリガー発火はこのインタフェース越しに実行する。理由:
 *             ユニットテストで QuickJS（ネイティブ）を起動せずにディスパッチ順序と
 *             Request の組み立てを検証できるようにするため。
 */
interface TriggerExecutor {
    /**
     * @param grantedApiIds 承認済み api_id（null は Tier 1 扱い）
     * @return 実行しなかった場合（停止中・深度超過）は null
     */
    suspend fun execute(request: ExecutionRequest, grantedApiIds: Set<String>? = null): ExecutionResult?
}

/**
 * 実行の受付と直列化（設計書 §3.1）。
 */
class ExecutionScheduler(
    private val runner: ScriptRunner,
    private val registry: BridgeRegistry,
    private val triggerDao: TriggerDao,
) : TriggerExecutor {

    /** 同時実行 2（設計書 §3.1）。 */
    private val permits = Semaphore(2)

    /** Tier 2 を含む実行の直列化。 */
    private val tierTwoLock = Mutex()

    private val halted = AtomicBoolean(false)

    /** 現在実行中の件数（表示用）。 */
    private val running = java.util.concurrent.atomic.AtomicInteger(0)

    val runningCount: Int get() = running.get()

    /** キルスイッチ（設計書 §4.6）。以後の実行を受け付けない。 */
    fun halt() {
        halted.set(true)
    }

    /** キルスイッチの解除（設定画面からの明示操作）。 */
    fun resume() {
        halted.set(false)
    }

    val isHalted: Boolean get() = halted.get()

    /**
     * トリガー発火による実行。
     *
     * @return 実行しなかった場合（停止中・無効トリガー）は null
     */
    override suspend fun execute(
        request: ExecutionRequest,
        grantedApiIds: Set<String>?,
    ): ExecutionResult? {
        if (halted.get()) return null
        if (request.depth > MAX_DEPTH) return null
        return runCatching {
            permits.withPermit {
                running.incrementAndGet()
                try {
                    if (containsTierTwo(grantedApiIds)) {
                        tierTwoLock.withLock { runner.run(request) }
                    } else {
                        runner.run(request)
                    }
                } finally {
                    running.decrementAndGet()
                }
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            ExecutionResult(
                outcome = ExecutionLogEntity.Outcome.INTERNAL_ERROR,
                message = error.javaClass.simpleName,
            )
        }
    }

    /**
     * 手動実行（UI の「実行」ボタン）。
     */
    suspend fun executeManual(revisionId: Long): ExecutionResult? {
        val request = ExecutionRequest(
            revisionId = revisionId,
            triggerId = null,
            triggerKey = MANUAL_TRIGGER_KEY,
            triggerType = "MANUAL",
            eventType = "MANUAL",
            eventPayload = emptyMap(),
        )
        return execute(request)
    }

    /**
     * イベント種別に一致する有効トリガーをすべて実行する（設計書 §2.4）。
     *
     * @return 実行結果の一覧（実行しなかったものは含まない）
     */
    suspend fun dispatchEvent(
        eventType: String,
        payload: Map<String, Any?> = emptyMap(),
        firedAt: Long = System.currentTimeMillis(),
        depth: Int = 0,
    ): List<ExecutionResult> {
        if (halted.get()) return emptyList()
        val results = mutableListOf<ExecutionResult>()
        triggerDao.listEnabledByType(eventType).forEach { trigger ->
            if (halted.get()) return@forEach
            val request = ExecutionRequest(
                revisionId = trigger.revisionId,
                triggerId = trigger.triggerId,
                triggerKey = trigger.triggerKey,
                triggerType = trigger.type,
                eventType = eventType,
                eventPayload = payload,
                firedAt = firedAt,
                depth = depth,
            )
            val result = execute(request) ?: return@forEach
            results += result
            triggerDao.markFired(trigger.triggerId, firedAt)
        }
        return results
    }

    /**
     * 承認済み api_id が Tier 2 を含むか（INV-2: Tier の判断はここだけ）。
     */
    fun containsTierTwo(grantedApiIds: Set<String>?): Boolean {
        if (grantedApiIds == null) return false
        return grantedApiIds.any { registry.tierOf(it) == Tier.CRITICAL }
    }

    companion object {
        /** 設計書 §3.3 の連鎖深度上限。 */
        const val MAX_DEPTH = 3

        /** 手動実行のトリガーキー（設計書 §2.4 の表記）。 */
        const val MANUAL_TRIGGER_KEY = "manual"
    }
}
