// ASSUMPTION: 同期状態（設計書 §2.2 sync_state・単一行）への読み書きを 1 つのポートに閉じる。
//             理由: ユニットテストで Room を起動せずに「失敗時は last_error に種別だけを残す」
//             「成功時は cursor を進める」という契約を検証するため。
//             本番実装は SyncStateDao への薄い委譲。
// INV-8: [recordFailure] に渡す文字列は例外種別のみ（呼び出し側が保証する）。
package app.muse.runtime.data.remote

import app.muse.runtime.data.db.dao.SyncStateDao

/**
 * 同期状態のスナップショット。
 */
data class SyncStateSnapshot(
    val lastCursor: String?,
    val consecutiveFailures: Int,
    val lastError: String?,
    /** 直近の同期成功時刻（epoch ms、未成功は null）。ヘルスチェック・ウォッチドッグ用。 */
    val lastSuccessAt: Long? = null,
    /** 直近の試行時刻（epoch ms）。 */
    val lastAttemptAt: Long? = null,
)

/**
 * sync_state の読み書き。
 */
interface SyncStateStore {
    suspend fun current(): SyncStateSnapshot

    suspend fun recordSuccess(attemptedAt: Long, cursor: String?, etag: String?)

    suspend fun recordFailure(attemptedAt: Long, error: String)
}

/**
 * Room 実装。
 */
class RoomSyncStateStore(
    private val dao: SyncStateDao,
) : SyncStateStore {

    override suspend fun current(): SyncStateSnapshot {
        val row = dao.get()
        return SyncStateSnapshot(
            lastCursor = row?.lastCursor,
            consecutiveFailures = row?.consecutiveFailures ?: 0,
            lastError = row?.lastError,
            lastSuccessAt = row?.lastSuccessAt,
            lastAttemptAt = row?.lastAttemptAt,
        )
    }

    override suspend fun recordSuccess(attemptedAt: Long, cursor: String?, etag: String?) =
        dao.recordSuccess(attemptedAt, cursor, etag)

    override suspend fun recordFailure(attemptedAt: Long, error: String) = dao.recordFailure(attemptedAt, error)
}

/** 常に空の状態（同期が一度も走っていない端末）。 */
fun emptySyncState(): SyncStateSnapshot =
    SyncStateSnapshot(lastCursor = null, consecutiveFailures = 0, lastError = null, lastSuccessAt = null, lastAttemptAt = null)
