// ASSUMPTION: 設計書 §2.2 の security_events へ追記するだけの薄い層（INV-6）。
// ASSUMPTION: detail はサニタイズ必須。コード全文・画面テキスト・HTTP本文・URL・シークレットを
//             入れない（INV-8）。ここでは長さ上限と制御文字の除去のみを行い、
//             呼び出し側が「秘匿値を渡さない」責任を持つ。
// ASSUMPTION: 追記失敗（DB エラー）で実行を止めない。ただしログに書けない事実は Log に残す。
package app.muse.runtime.security

import app.muse.runtime.data.db.dao.SecurityEventDao
import app.muse.runtime.data.db.entity.SecurityEventEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * セキュリティ事象の記録（設計書 §2.2 / §4.6）。
 *
 * INV-6: 追記のみ。削除・更新の経路をここからは提供しない。
 */
interface SecurityEventLogger {
    /** 監査記録を追記する（呼び出し元のコルーチンで完了を待つ）。 */
    suspend fun log(
        type: String,
        entryId: String?,
        revisionId: Long?,
        detail: String,
    )
}

/** Room 実装。 */
class RoomSecurityEventLogger(
    private val dao: SecurityEventDao,
    private val clock: () -> Long = System::currentTimeMillis,
) : SecurityEventLogger {

    override suspend fun log(type: String, entryId: String?, revisionId: Long?, detail: String) {
        val sanitized = sanitize(detail)
        dao.insert(
            SecurityEventEntity(
                type = type,
                entryId = entryId,
                revisionId = revisionId,
                detail = sanitized,
                at = clock(),
                acknowledged = false,
            ),
        )
    }

    companion object {
        /** detail の上限（設計書に規定は無いが、DB 肥大化を防ぐ保守値）。 */
        const val MAX_DETAIL_CHARS = 512

        /** 制御文字を除去し、長さを制限する。 */
        fun sanitize(detail: String): String =
            detail.filter { it == '\n' || it == '\t' || it.code >= 0x20 }
                .take(MAX_DETAIL_CHARS)
    }
}

/**
 * 実行コンテキストから使う版。
 *
 * PermissionGate の違反検出のように「実行を止めながら記録する」場面では
 * [RoomSecurityEventLogger] を suspend で直接呼ぶこと（記録漏れを避ける）。
 * このラッパーは同期ブリッジ関数から fire-and-forget で記録したい場合にのみ使う。
 */
class AsyncSecurityEventLogger(
    private val delegate: SecurityEventLogger,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
) : SecurityEventLogger {
    override suspend fun log(type: String, entryId: String?, revisionId: Long?, detail: String) {
        delegate.log(type, entryId, revisionId, detail)
    }

    /** 非 suspend 文脈（ブリッジの同期関数）から記録する。 */
    fun logAsync(type: String, entryId: String?, revisionId: Long?, detail: String) {
        scope.launch { runCatching { delegate.log(type, entryId, revisionId, detail) } }
    }
}
