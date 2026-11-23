// ASSUMPTION: 設計書 §4.5 の実行フロー（検証→ゲート→実行→記録）を 1 か所にまとめる。
//             実行順序は
//             1. IntegrityVerifier.verify（DB 読みはここで 1 回だけ: INV-1）
//             2. 承認スナップショットで ApprovedPermissionGate を作る
//             3. トリガー擬似権限の確認（Tier 2 トリガー）
//             4. SandboxFactory.create（注入は granted のみ: INV-3）
//             5. 実行（タイムアウト・例外変換）
//             6. execution_logs / bridge_call_logs / security_events への記録
//             7. 終了時に必ず Sandbox.dispose（設計書 §3.1）
// ASSUMPTION: 未承認 api_id の呼び出しを検出したら、その実行を停止しリビジョンを SUSPENDED にする
//             （設計書 §3.1 実行時ゲート）。停止は CAS（ACTIVE からのみ）で行う（INV-7）。
// ASSUMPTION: `SCRIPT_ERROR` の message には例外の種類のみを残す（コード・本文を含めない: INV-8）。
// ASSUMPTION: 実行ログは開始時に 1 行 insert し、終了時に finish で確定する。
// ASSUMPTION: メモリ上限超過は QuickJS の例外メッセージで判別できないため、
//             例外が内部エラーで終了した場合の補助として outcome は SCRIPT_ERROR とし、
//             `error_code` に E_INTERNAL を残す（MEMORY_LIMIT は将来の判別強化のための予約）。
// INV-1: 実行するコードは VerifyResult.Ok.codeUtf8 から作った文字列のみ。
// INV-3: 注入は approved_permissions のみ。
// INV-4: 各ブリッジ入口でゲートと引数検証（SandboxFactory）。
// INV-5: すべて fail-closed。
// INV-7: ACTIVE への遷移は行わない（停止のみ）。
package app.muse.runtime.engine

import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.MuseException
import app.muse.runtime.bridge.RateLimiter
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.core.registry.BridgeRegistry
import app.muse.runtime.data.db.dao.BridgeCallLogDao
import app.muse.runtime.data.db.dao.ExecutionLogDao
import app.muse.runtime.data.db.dao.ScriptRevisionDao
import app.muse.runtime.data.db.entity.BridgeCallLogEntity
import app.muse.runtime.data.db.entity.ExecutionLogEntity
import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.security.ApprovedPermissionGate
import app.muse.runtime.security.GateDecision
import app.muse.runtime.security.IntegrityVerifier
import app.muse.runtime.security.RevisionSnapshot
import app.muse.runtime.security.SecurityEventLogger
import app.muse.runtime.security.VerifyResult
import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicInteger

/**
 * 実行依頼（設計書 §3.1 の実行単位）。
 *
 * @param revisionId 実行対象（ACTIVE であること）
 * @param triggerId `triggers` の行 ID（手動実行は null）
 * @param triggerKey トリガー識別子（`on_boot` 等。手動は `manual`）
 * @param triggerType 設計書 §2.4 の種別（`ON_BOOT` 等）
 * @param eventType 発生イベント種別（`Muse.ctx.event.type` に入る値）
 * @param eventPayload `Muse.ctx.event.payload`（INV-8: 秘匿値を入れない）
 * @param firedAt 発火時刻
 * @param depth イベント連鎖深度（`event.emit` の上限3）
 */
data class ExecutionRequest(
    val revisionId: Long,
    val triggerId: Long? = null,
    val triggerKey: String = "manual",
    val triggerType: String = "MANUAL",
    val eventType: String = "MANUAL",
    val eventPayload: Map<String, Any?> = emptyMap(),
    val firedAt: Long = System.currentTimeMillis(),
    val depth: Int = 0,
)

/**
 * 実行結果（設計書 §2.2 の outcome に対応）。
 */
data class ExecutionResult(
    val outcome: String,
    val errorCode: String? = null,
    /** 1KB 以下のサマリ（INV-8）。 */
    val message: String? = null,
    val bridgeCallCount: Int = 0,
    /** 未承認 API の呼び出しを検出したか（SUSPENDED 済み）。 */
    val permissionViolation: Boolean = false,
)

/**
 * スクリプト実行（設計書 §4.5 / §3.1）。
 */
class ScriptRunner(
    private val revisionDao: ScriptRevisionDao,
    private val executionDao: ExecutionLogDao,
    private val bridgeCallDao: BridgeCallLogDao,
    private val verifier: IntegrityVerifier,
    private val registry: BridgeRegistry,
    private val securityEvents: SecurityEventLogger,
    private val sandboxFactory: SandboxFactory,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /**
     * 1 回の実行を完結させる（例外は投げず、必ず [ExecutionResult] を返す）。
     */
    suspend fun run(request: ExecutionRequest): ExecutionResult {
        // ---- 1. プリフライト（DB 読みはここで 1 回だけ: INV-1）----
        val verified = when (val check = verifier.verify(request.revisionId)) {
            is VerifyResult.Blocked -> {
                // 検証段階の失敗も実行ログに残す（revision 不在でも trigger 情報だけで記録する）
                val executionId = recordStart(request)
                val blocked = ExecutionResult(outcome = check.outcome, message = check.reason)
                recordFinish(executionId = executionId, result = blocked)
                return blocked
            }
            is VerifyResult.Ok -> check
        }
        val snapshot = verified.revision

        // ---- 2. 承認スナップショットに基づくゲート（INV-1/INV-3）----
        val gate = ApprovedPermissionGate(
            approvedPermissions = verified.granted,
            approvedTier = snapshot.approvedTier?.let { app.muse.runtime.core.Tier.fromLevelOrNull(it) },
            approvalExpiresAt = snapshot.approvalExpiresAt,
            clock = clock,
        )

        // ---- 3. トリガー擬似権限（Tier 2 トリガーは承認が必須: 設計書 §2.4）----
        val triggerTier = registry.triggerTierOf(request.triggerType)
        if (triggerTier == app.muse.runtime.core.Tier.CRITICAL && gate.checkTrigger(request.triggerType) is GateDecision.Denied) {
            securityEvents.log(
                type = SecurityEventEntity.Type.PERMISSION_VIOLATION,
                entryId = snapshot.entryId,
                revisionId = snapshot.revisionId,
                detail = "trigger=${request.triggerType} is not approved",
            )
            suspendRevision(snapshot, "TRIGGER_NOT_APPROVED")
            val executionId = recordStart(request)
            recordFinish(
                executionId = executionId,
                result = ExecutionResult(
                    outcome = ExecutionLogEntity.Outcome.BLOCKED_PERMISSION,
                    message = "trigger not approved",
                    permissionViolation = true,
                ),
            )
            return ExecutionResult(
                outcome = ExecutionLogEntity.Outcome.BLOCKED_PERMISSION,
                message = "trigger not approved",
                permissionViolation = true,
            )
        }

        // ---- 4. 実行コンテキスト（ここから先は DB を読まない）----
        val ctx = ExecutionContext(
            revisionId = snapshot.revisionId,
            entryId = snapshot.entryId,
            revisionNo = snapshot.revisionNo,
            triggerKey = request.triggerKey,
            triggerType = request.triggerType,
            eventType = request.eventType,
            eventPayload = request.eventPayload,
            firedAt = request.firedAt,
            grantedApiIds = verified.granted,
            approvedTier = snapshot.approvedTier ?: 0,
            // INV-1/INV-10: 検証で 1 回だけ読んだ snapshot の manifest から取り出す
            networkAllowlist = app.muse.runtime.security.ManifestAllowlist.parse(snapshot.manifestJson),
            timeoutMillis = ExecutionContext.DEFAULT_TIMEOUT_MILLIS,
            bridgeCallLimit = ExecutionContext.DEFAULT_BRIDGE_CALL_LIMIT,
            tierTwoCallLimit = ExecutionContext.DEFAULT_TIER_TWO_CALL_LIMIT,
            httpCallLimit = ExecutionContext.DEFAULT_HTTP_CALL_LIMIT,
            logLineLimit = ExecutionContext.DEFAULT_LOG_LINE_LIMIT,
            clock = clock,
        )
        val executionId = recordStart(request)
        val audit = BufferingAuditSink()
        val factory = sandboxFactory.copyWithAuditSink(audit)
        val rateLimiter = RateLimiter(clock)

        var result: ExecutionResult
        try {
            val code = verified.codeUtf8.toString(Charsets.UTF_8)
            val sandbox = factory.create(ctx = ctx, gate = gate, rateLimiter = rateLimiter)
            // 設計書 §3.1: 実行ごとに必ず破棄する（生成直後に必ず dispose する）
            result = try {
                when (val outcome = sandbox.evaluate(code)) {
                    SandboxFactory.SandboxResult.Completed -> ExecutionResult(
                        outcome = ExecutionLogEntity.Outcome.SUCCESS,
                        bridgeCallCount = ctx.bridgeCallCount,
                    )
                    SandboxFactory.SandboxResult.TimedOut -> ExecutionResult(
                        outcome = ExecutionLogEntity.Outcome.TIMEOUT,
                        errorCode = MuseError.E_TIMEOUT,
                        message = "execution timed out",
                        bridgeCallCount = ctx.bridgeCallCount,
                    )
                    is SandboxFactory.SandboxResult.Failed -> toScriptError(outcome.error, ctx.bridgeCallCount)
                }
            } finally {
                sandbox.dispose()
            }
        } catch (e: CancellationException) {
            // 中断（キルスイッチ・タイムアウト）は握り潰さず、finally で Sandbox を破棄して伝播する
            throw e
        } catch (e: MuseException) {
            result = ExecutionResult(
                outcome = if (e.code == MuseError.E_PERMISSION_DENIED) {
                    ExecutionLogEntity.Outcome.BLOCKED_PERMISSION
                } else {
                    ExecutionLogEntity.Outcome.INTERNAL_ERROR
                },
                errorCode = e.code,
                message = e.code,
                bridgeCallCount = ctx.bridgeCallCount,
                permissionViolation = e.code == MuseError.E_PERMISSION_DENIED,
            )
        } catch (e: Throwable) {
            result = ExecutionResult(
                outcome = ExecutionLogEntity.Outcome.INTERNAL_ERROR,
                errorCode = MuseError.E_INTERNAL,
                message = e.javaClass.simpleName,
                bridgeCallCount = ctx.bridgeCallCount,
            )
        } finally {
            // 設計書 §3.1: 実行ごとに必ず破棄
            rateLimiter.clear()
        }

        // ---- 6. 記録（未承認 API の呼び出しは停止 + SUSPENDED）----
        if (result.outcome == ExecutionLogEntity.Outcome.BLOCKED_PERMISSION) {
            suspendRevision(snapshot, "PERMISSION_VIOLATION")
        }
        recordFinish(executionId, result, audit)
        return result
    }

    /** JS 例外を outcome へ落とす（INV-8: 例外本文はコード全文を含まない行のみ保存する）。 */
    private fun toScriptError(error: Throwable?, bridgeCallCount: Int): ExecutionResult {
        val message = error?.message
            ?.lineSequence()
            ?.firstOrNull { it.isNotBlank() }
            ?.take(ExecutionLogEntity.MAX_MESSAGE_BYTES)
            ?: "script error"
        val code = MuseError.all.firstOrNull { message.contains(it) }
        val permissionDenied = code == MuseError.E_PERMISSION_DENIED
        return ExecutionResult(
            outcome = if (permissionDenied) {
                ExecutionLogEntity.Outcome.BLOCKED_PERMISSION
            } else {
                ExecutionLogEntity.Outcome.SCRIPT_ERROR
            },
            errorCode = code,
            message = message,
            bridgeCallCount = bridgeCallCount,
            permissionViolation = permissionDenied,
        )
    }

    private suspend fun suspendRevision(snapshot: RevisionSnapshot, reason: String) {
        revisionDao.suspendFrom(
            revisionId = snapshot.revisionId,
            expectedStatus = ScriptStatus.ACTIVE,
            newStatus = ScriptStatus.SUSPENDED,
            reason = reason,
        )
        securityEvents.log(
            type = SecurityEventEntity.Type.PERMISSION_VIOLATION,
            entryId = snapshot.entryId,
            revisionId = snapshot.revisionId,
            detail = "revision suspended: $reason",
        )
    }

    private suspend fun recordStart(request: ExecutionRequest): Long = executionDao.insert(
        ExecutionLogEntity(
            revisionId = request.revisionId,
            triggerId = request.triggerId,
            eventType = request.eventType,
            startedAt = clock(),
            finishedAt = null,
            // 開始時点は未確定。確定時に finish で上書きする
            outcome = ExecutionLogEntity.Outcome.INTERNAL_ERROR,
            errorCode = null,
            message = null,
            bridgeCallCount = 0,
        ),
    )

    private suspend fun recordFinish(
        executionId: Long,
        result: ExecutionResult,
        audit: BufferingAuditSink? = null,
    ) {
        executionDao.finish(
            executionId = executionId,
            finishedAt = clock(),
            outcome = result.outcome,
            errorCode = result.errorCode,
            message = result.message?.take(ExecutionLogEntity.MAX_MESSAGE_BYTES),
            bridgeCallCount = result.bridgeCallCount,
        )
        audit?.flushInto(executionId, bridgeCallDao, clock)
    }

    /**
     * 監査記録をメモリに溜め、実行後にまとめて永続化する（1 実行分のみ保持）。
     *
     * 設計書 §2.2: Tier 1 以上の呼び出しのみ bridge_call_logs に記録する。
     */
    class BufferingAuditSink : BridgeAuditSink {
        private val entries = mutableListOf<Entry>()
        private val seq = AtomicInteger(0)

        private data class Entry(
            val apiId: String,
            val tier: Int,
            val argsDigest: String,
            val argsSummary: String,
            val result: String,
        )

        override fun record(apiId: String, tier: Int, argsDigest: String, argsSummary: String, result: String) {
            if (tier < TIER_ELEVATED) return
            if (entries.size >= MAX_ENTRIES) return
            seq.incrementAndGet()
            entries += Entry(apiId, tier, argsDigest, argsSummary, result)
        }

        suspend fun flushInto(executionId: Long, dao: BridgeCallLogDao, clock: () -> Long) {
            entries.forEach { entry ->
                runCatching {
                    dao.insert(
                        BridgeCallLogEntity(
                            executionId = executionId,
                            apiId = entry.apiId,
                            tier = entry.tier,
                            argsDigest = entry.argsDigest,
                            argsSummary = entry.argsSummary,
                            result = entry.result,
                            at = clock(),
                        ),
                    )
                }
            }
            entries.clear()
        }

        private companion object {
            const val TIER_ELEVATED = 1
            const val MAX_ENTRIES = 100
        }
    }
}
