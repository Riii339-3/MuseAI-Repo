// ASSUMPTION: 設計書 §4.4-5「承認 → トリガー登録」の配線。ApprovalManager（§2.3）はトリガーを
//             知らないため、承認結果を受けた側で整合を取る必要がある。ここを独立させる理由は
//             2 つ: (1) MuseDatabase に依存しないのでユニットテストできること、
//             (2) 失敗しても承認の成否を変えないこと（承認は既にトランザクションで確定している）を
//             1 か所で明示できること。
//             取りこぼしても起動時・同期後の registerAllActive で回復する（fail-open ではなく復旧可能）。
// INV-7: status は変えない。ここは triggers.next_fire_at / enabled にだけ触る。
package app.muse.runtime.data.repo

import app.muse.runtime.security.ApprovalResult

/**
 * 承認・拒否・取消の結果に応じたトリガーの登録／解除。
 *
 * @param onApproved (revisionId, now) → TriggerRegistrar.register + ExactAlarmScheduler.scheduleNext
 * @param onRevoked  (revisionId) → TriggerRegistrar.unregister + ExactAlarmScheduler.scheduleNext
 */
class ApprovalTriggerHooks(
    private val onApproved: suspend (revisionId: Long, now: Long) -> Unit = { _, _ -> },
    private val onRevoked: suspend (revisionId: Long) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** ACTIVE になったときだけ登録する。 */
    suspend fun afterApprove(revisionId: Long, result: ApprovalResult) {
        if (result !is ApprovalResult.Activated) return
        runCatching { onApproved(revisionId, clock()) }
    }

    /** 拒否されたときだけ解除する（状態は REJECTED_USER へ遷移済み）。 */
    suspend fun afterReject(revisionId: Long, result: ApprovalResult) {
        if (result !is ApprovalResult.Rejected) return
        runCatching { onRevoked(revisionId) }
    }

    /**
     * 取消。取消後は `active_revision_id` が消えるため、**取消前に控えた** revisionId を渡す。
     *
     * @param activeRevisionId 取消前の ACTIVE リビジョン（無ければ null）
     * @param affectedRows revoke が影響した行数
     */
    suspend fun afterRevoke(activeRevisionId: Long?, affectedRows: Int) {
        if (affectedRows <= 0 || activeRevisionId == null) return
        runCatching { onRevoked(activeRevisionId) }
    }
}
