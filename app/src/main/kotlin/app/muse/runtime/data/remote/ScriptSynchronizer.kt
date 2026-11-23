// ASSUMPTION: 設計書 §2.5 の同期全体（HTTP → デコード → 署名検証 → 取り込み → sync_state 更新）を
//             1 つのクラスにまとめる。呼び出しは P5 の SyncWorker から。
// ASSUMPTION: 「応答全体を破棄する」条件は次の 3 つだけ:
//             1. JSON が不正（SyncParseException）
//             2. schemaVersion 未知（SyncParseException）
//             3. 署名不一致（SignatureResult.Invalid）
//             破棄時は sync_state に失敗を記録し、SYNC_ANOMALY を 1 件記録する。
//             取り込み中の 1 entry の失敗は破棄しない（Ingestor がスキップして継続する）。
// ASSUMPTION: 署名が「無い」応答は受理する（§2.5 で sig は任意・推奨）。ただし共有シークレットが
//             設定済みで sig が無い場合は SYNC_ANOMALY を記録する（設定の取り違え検出。破棄はしない）。
// ASSUMPTION: 全件同期の判定は「リクエスト時のカーソルが無かった」こと（Ingestor の削除規則に渡す）。
// ASSUMPTION: 成功時は cursor を保存する（null は「カーソル無しへ戻す」）。last_etag は未使用（null 固定）。
// ASSUMPTION: 応答の `generatedAt` が未来 10 分を超える場合は時計ずれとして SYNC_ANOMALY を記録するが、
//             破棄はしない（署名検証は generatedAt 自体を含むため改変は検出できる）。
// INV-8: last_error には例外種別のみ（最大 120 文字）。URL・本文・シークレットを含めない。
package app.muse.runtime.data.remote

import app.muse.runtime.core.MuseEvent
import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.data.settings.SyncSettings
import app.muse.runtime.security.SecurityEventLogger

/**
 * 同期の結果。
 */
sealed interface SyncOutcome {
    /** 成功（取り込みまで完了）。 */
    data class Success(val ingest: IngestResult) : SyncOutcome

    /** 応答全体を破棄した。 */
    data class Discarded(val reason: String, val anomalyRecorded: Boolean = false) : SyncOutcome

    /** 通信失敗（応答なし）。 */
    data class Failed(val kind: String) : SyncOutcome

    /** 設定不足（URL 未設定・同期無効）。 */
    data class Skipped(val reason: String) : SyncOutcome
}

/**
 * 同期の実行（設計書 §2.5）。
 */
interface ScriptSynchronizer {
    /**
     * 1 回の同期を実行する。中断は呼び出し側のコルーチンキャンセルで行う。
     */
    suspend fun sync(): SyncOutcome
}

/**
 * 標準実装。
 */
class DefaultScriptSynchronizer(
    private val settings: SyncSettings,
    private val client: SheetApiClient,
    private val verifier: SyncSignatureVerifier,
    private val ingestor: ScriptIngestor,
    private val stateStore: SyncStateStore,
    private val securityEvents: SecurityEventLogger,
    /** ON_SYNC_DONE の発火（§2.4）。null は発火しない（テスト・初期化前）。 */
    private val onSyncDone: (suspend (Int) -> Unit)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : ScriptSynchronizer {

    override suspend fun sync(): SyncOutcome {
        val config = settings.current()
        if (!config.enabled) return SyncOutcome.Skipped("sync disabled")
        val gasUrl = config.gasUrl ?: return SyncOutcome.Skipped("gas url not configured")

        val cursor = stateStore.current().lastCursor
        val attemptedAt = clock()

        // 1. 取得
        val raw = try {
            client.fetch(gasUrl, cursor)
        } catch (e: SyncNetworkException) {
            val kind = e.kind.name + (e.httpStatus?.let { ":$it" } ?: "")
            stateStore.recordFailure(attemptedAt, kind.take(MAX_ERROR_CHARS))
            return SyncOutcome.Failed(kind)
        }

        // 2. デコード
        val envelope = try {
            SyncDtos.decode(raw)
        } catch (e: SyncParseException) {
            return discard("parse:${e.message}".take(MAX_ERROR_CHARS), attemptedAt)
        }

        // 3. 署名（不一致は全体破棄）
        return when (val signature = verifier.verify(envelope)) {
            SignatureResult.Valid -> ingestAndRecord(envelope, cursor == null, attemptedAt)
            SignatureResult.Absent -> {
                if (config.hasSharedSecret) {
                    securityEvents.log(
                        type = SecurityEventEntity.Type.SYNC_ANOMALY,
                        entryId = null,
                        revisionId = null,
                        detail = "unsigned response while shared secret is configured",
                    )
                }
                ingestAndRecord(envelope, cursor == null, attemptedAt)
            }
            is SignatureResult.Invalid -> discard("sig:${signature.reason}".take(MAX_ERROR_CHARS), attemptedAt)
        }
    }

    private suspend fun ingestAndRecord(envelope: SyncEnvelope, fullSync: Boolean, attemptedAt: Long): SyncOutcome {
        val result = ingestor.ingest(envelope, fullSync = fullSync)
        // 時計ずれの検出（破棄はしない）
        if (envelope.generatedAt > clock() + CLOCK_SKEW_TOLERANCE_MS) {
            securityEvents.log(
                type = SecurityEventEntity.Type.SYNC_ANOMALY,
                entryId = null,
                revisionId = null,
                detail = "generatedAt is in the future",
            )
        }
        stateStore.recordSuccess(attemptedAt, envelope.cursor, null)
        // ON_SYNC_DONE（§2.4）: 変更があった場合のみ発火する（受信側で判断）
        onSyncDone?.invoke(result.added)
        return SyncOutcome.Success(result)
    }

    private suspend fun discard(reason: String, attemptedAt: Long): SyncOutcome {
        stateStore.recordFailure(attemptedAt, reason)
        securityEvents.log(
            type = SecurityEventEntity.Type.SYNC_ANOMALY,
            entryId = null,
            revisionId = null,
            detail = reason,
        )
        return SyncOutcome.Discarded(reason = reason, anomalyRecorded = true)
    }

    companion object {
        /** last_error の最大文字数（INV-8 を満たす長さ）。 */
        const val MAX_ERROR_CHARS = 120

        /** 時計ずれの許容（10 分）。 */
        const val CLOCK_SKEW_TOLERANCE_MS = 10L * 60 * 1000

        /** ON_SYNC_DONE のイベント種別。 */
        val SYNC_DONE_EVENT_TYPE: String = MuseEvent.TYPE_ON_SYNC_DONE
    }
}
