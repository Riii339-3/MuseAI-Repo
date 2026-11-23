// ASSUMPTION: 設計書 §1 の `ExecutionLogRepository` は、実行ログとブリッジ監査ログの読み取りと
//             保持期間の適用（30日・直近5000件、§2.2）をまとめる。
// ASSUMPTION: 保持期間の適用は同期完了時とサービス起動時に呼ぶ（P5 の SyncWorker / Watchdog）。
//             ここでは冪等な [applyRetention] だけを提供する。
// ASSUMPTION: 削除は「古い順」に 1 回だけ実行する。実行中に失敗しても次回の呼び出しで再試行される。
// INV-8: message / argsSummary は保存時にサニタイズ済み（ScriptRunner の責務）。ここでは変換もしない。
package app.muse.runtime.data.repo

import app.muse.runtime.data.db.MuseDatabase
import app.muse.runtime.data.db.entity.BridgeCallLogEntity
import app.muse.runtime.data.db.entity.ExecutionLogEntity
import kotlinx.coroutines.flow.Flow

/**
 * 実行ログの読み取りと保持。
 */
interface ExecutionLogRepository {
    fun observeRecent(limit: Int = DEFAULT_FEED_LIMIT): Flow<List<ExecutionLogEntity>>

    suspend fun byRevision(revisionId: Long, limit: Int = DEFAULT_FEED_LIMIT): List<ExecutionLogEntity>

    suspend fun bridgeCalls(executionId: Long): List<BridgeCallLogEntity>

    fun observeRecentBridgeCalls(limit: Int = DEFAULT_FEED_LIMIT): Flow<List<BridgeCallLogEntity>>

    /**
     * 保持期間を適用する（設計書 §2.2: 30 日かつ直近 5000 件）。
     *
     * @return 削除した実行ログ行数
     */
    suspend fun applyRetention(now: Long = System.currentTimeMillis()): Int

    companion object {
        const val DEFAULT_FEED_LIMIT = 200
        const val RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000
        const val MAX_EXECUTION_LOGS = 5_000
        const val MAX_BRIDGE_CALL_LOGS = 5_000
    }
}

/**
 * Room 実装。
 */
class DefaultExecutionLogRepository(
    private val database: MuseDatabase,
) : ExecutionLogRepository {

    override fun observeRecent(limit: Int): Flow<List<ExecutionLogEntity>> =
        database.executionLogDao().observeRecent(limit)

    override suspend fun byRevision(revisionId: Long, limit: Int): List<ExecutionLogEntity> =
        database.executionLogDao().listByRevision(revisionId, limit)

    override suspend fun bridgeCalls(executionId: Long): List<BridgeCallLogEntity> =
        database.bridgeCallLogDao().listByExecution(executionId)

    override fun observeRecentBridgeCalls(limit: Int): Flow<List<BridgeCallLogEntity>> =
        database.bridgeCallLogDao().observeRecent(limit)

    override suspend fun applyRetention(now: Long): Int {
        val cutoff = now - ExecutionLogRepository.RETENTION_MILLIS
        var removed = database.executionLogDao().purgeOlderThan(cutoff)
        removed += database.executionLogDao().trimToLatest(ExecutionLogRepository.MAX_EXECUTION_LOGS)
        database.bridgeCallLogDao().purgeOlderThan(cutoff)
        database.bridgeCallLogDao().trimToLatest(ExecutionLogRepository.MAX_BRIDGE_CALL_LOGS)
        return removed
    }
}
