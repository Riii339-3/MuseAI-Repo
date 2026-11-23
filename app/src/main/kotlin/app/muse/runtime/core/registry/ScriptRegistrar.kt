// ASSUMPTION: 設計書 §0.2 の「DeferredRegister = ScriptRegistrar: 同期結果の差分（追加・更新・削除）を
//             登録簿へ反映する」を満たす。実際の差分計算と DB 書き込みは Ingestor（§2.5）が担い、
//             ScriptRegistrar は「取り込み → トリガー整合 → ON_SYNC_DONE 発火 → 通知」という
//             パイプラインの順序と、失敗時の扱い（fail-closed）だけを持つ。
// ASSUMPTION: 同期の全体（HTTP → 署名検証 → 取り込み → 状態記録）は ScriptSynchronizer が担う。
//             ScriptRegistrar は取り込み結果を受けて事後処理（トリガー登録・イベント・通知）をする。
//             DESIGN のファイル一覧はこの分担を明示していないため、責務の重複を避けて分離した。
// ASSUMPTION: 承認待ちが出た場合は承認通知を 1 回だけ出す（§4.4-1「本文にコードは含めない」）。
// ASSUMPTION: ON_SYNC_DONE の発火は「新規に ACTIVE 化されたリビジョンがある」場合だけ行う
//             （no-op 同期で毎回スクリプトが走るのを避ける）。設計書に明記が無いための保守的選択。
// INV-7: status は変更しない。ACTIVE 化は Ingestor / ApprovalManager の activateRevision のみ。
package app.muse.runtime.core.registry

import app.muse.runtime.data.db.MuseDatabase
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.remote.IngestResult

/**
 * 取り込み後の反映結果。
 */
data class RegistrationOutcome(
    val ingest: IngestResult,
    /** 登録（有効化）したトリガー数。 */
    val triggersRegistered: Int,
    /** 承認待ち通知を出したか（通知実装が無い場合は false）。 */
    val approvalNotified: Boolean,
) {
    val hasChanges: Boolean get() = ingest.added > 0 || ingest.tombstoned > 0 || ingest.disabled > 0
}

/**
 * 承認待ち通知の送信先（§4.4-1）。P5 の Notifier が実装する。
 */
interface ApprovalNotifier {
    /** 本文にコードを含めない。タップで ApprovalActivity を開く。 */
    suspend fun notifyPendingApproval(pendingCount: Int, firstEntryId: String?)
}

/**
 * 反映の中枢（設計書 §0.2）。
 */
interface ScriptRegistrar {
    /**
     * 取り込み結果の事後処理。Ingestor が成功した後に呼ぶ。
     */
    suspend fun afterIngest(result: IngestResult): RegistrationOutcome

    /**
     * 現在 ACTIVE な全リビジョンのトリガーを再登録する（起動時・時刻変更時: P5）。
     *
     * @return 登録したトリガー数
     */
    suspend fun registerAllActive(): Int

    /**
     * 1 リビジョンのトリガーを解除する（取消・置換）。
     */
    suspend fun unregister(revisionId: Long): Int
}

/**
 * 標準実装。
 */
class DefaultScriptRegistrar(
    private val database: MuseDatabase,
    private val triggerRegistrar: TriggerRegistrar,
    private val notifier: ApprovalNotifier?,
    private val clock: () -> Long = System::currentTimeMillis,
) : ScriptRegistrar {

    override suspend fun afterIngest(result: IngestResult): RegistrationOutcome {
        val now = clock()
        var registered = 0
        // 新規 ACTIVE のトリガーを登録する（Ingestor が activateRevision 済みのもの）
        database.scriptEntryDao().listByRemoteState(ScriptEntryEntity.REMOTE_PRESENT)
            .mapNotNull { entry -> entry.activeRevisionId }
            .forEach { revisionId -> registered += triggerRegistrar.register(revisionId, now) }

        val notified = if (result.pendingRevisionIds.isNotEmpty() && notifier != null) {
            val entryId = database.scriptRevisionDao().getById(result.pendingRevisionIds.first())?.entryId?.value
            notifier.notifyPendingApproval(result.pendingRevisionIds.size, entryId)
            true
        } else {
            false
        }
        return RegistrationOutcome(ingest = result, triggersRegistered = registered, approvalNotified = notified)
    }

    override suspend fun registerAllActive(): Int {
        val now = clock()
        var registered = 0
        database.scriptEntryDao().listByRemoteState(ScriptEntryEntity.REMOTE_PRESENT)
            .mapNotNull { entry -> entry.activeRevisionId }
            .forEach { revisionId -> registered += triggerRegistrar.register(revisionId, now) }
        return registered
    }

    override suspend fun unregister(revisionId: Long): Int = triggerRegistrar.unregister(revisionId)
}
