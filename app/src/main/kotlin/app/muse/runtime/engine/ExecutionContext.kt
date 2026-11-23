// ASSUMPTION: 設計書 §3.1 の `Muse.ctx` と、ブリッジ呼び出しの監査・上限管理を1つの型にまとめる。
// ASSUMPTION: 実行中の可変状態（ブリッジ呼び出し回数、Tier2 回数、http 回数、ログ行数）は
//             このクラスが持ち、実行終了時に破棄する（実行間で持ち越さない）。
// ASSUMPTION: `ctx` は deep-freeze された不変ビューとして JS に渡す（設計書 §3.1）。
//             ここでは Map を生成するだけで、JS 側の freeze は SandboxFactory が行う。
// ASSUMPTION: INV-8: 監査ログ用の `argsSummary` は呼び出し側がサニタイズ済みの文字列を渡す。
package app.muse.runtime.engine

import app.muse.runtime.bridge.MuseError
import app.muse.runtime.security.VerifyResult

/**
 * 1 回のスクリプト実行の文脈（設計書 §3.1 / §3.4 の実行時制約）。
 *
 * - どの entry / revision / トリガーで実行されているか
 * - 承認済み権限（INV-3 の基準）
 * - 実行中の資源カウンタ
 */
class ExecutionContext(
    val revisionId: Long,
    val entryId: String,
    val revisionNo: Int,
    val triggerKey: String,
    val triggerType: String,
    val eventType: String,
    val eventPayload: Map<String, Any?>,
    val firedAt: Long,
    /** 承認済み api_id（INV-3）。 */
    val grantedApiIds: Set<String>,
    val approvedTier: Int,
    /**
     * 承認済みの通信先（設計書 §3.5 の `networkAllowlist`）。
     *
     * INV-1/INV-10: 検証で 1 回だけ読んだ manifest（= 承認ハッシュ対象）から取り出す。
     * 実行時に DB を読み直さない。
     */
    val networkAllowlist: Set<String> = emptySet(),
    /** 実行全体のタイムアウト（ミリ秒）。 */
    val timeoutMillis: Long,
    val bridgeCallLimit: Int,
    val tierTwoCallLimit: Int,
    val httpCallLimit: Int,
    val logLineLimit: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** 実行開始時刻。 */
    val startedAt: Long = clock()

    private var bridgeCalls = 0
    private var tierTwoCalls = 0
    private var httpCalls = 0
    private var logLines = 0

    /** ブリッジ呼び出しを 1 回消費する。上限超過は E_RATE_LIMITED。 */
    fun countBridgeCall(apiTierLevel: Int) {
        bridgeCalls++
        if (bridgeCalls > bridgeCallLimit) {
            throw MuseError.rateLimited("bridge call limit reached")
        }
        if (apiTierLevel >= TIER_CRITICAL) {
            tierTwoCalls++
            if (tierTwoCalls > tierTwoCallLimit) {
                throw MuseError.rateLimited("tier 2 call limit reached")
            }
        }
    }

    /** http 呼び出しを 1 回消費する（設計書 §3.5-5: 20 回/実行）。 */
    fun countHttpCall() {
        httpCalls++
        if (httpCalls > httpCallLimit) {
            throw MuseError.rateLimited("http call limit reached")
        }
    }

    /** ログ 1 行を消費する（設計書 §3.1: 200 行/実行）。 */
    fun countLogLine(): Boolean {
        if (logLines >= logLineLimit) return false
        logLines++
        return true
    }

    /** 実行がタイムアウトしているか。 */
    fun isTimedOut(): Boolean = clock() - startedAt >= timeoutMillis

    val bridgeCallCount: Int get() = bridgeCalls

    val tierTwoCallCount: Int get() = tierTwoCalls

    val httpCallCount: Int get() = httpCalls

    val logLineCount: Int get() = logLines

    /** JS に渡す `Muse.ctx`（読み取り専用の不変 Map）。 */
    fun toJsCtx(): Map<String, Any?> = mapOf(
        "entryId" to entryId,
        "revisionNo" to revisionNo,
        "trigger" to mapOf("key" to triggerKey, "type" to triggerType),
        "event" to mapOf("type" to eventType, "payload" to eventPayload, "firedAt" to firedAt),
    )

    companion object {
        /** Tier.CRITICAL の level（循環参照を避けるため数値で持つ）。 */
        private const val TIER_CRITICAL = 2

        /** 設計書 §3.1 の既定値。 */
        const val DEFAULT_TIMEOUT_MILLIS = 30_000L
        const val MAX_TIMEOUT_MILLIS = 60_000L
        const val DEFAULT_BRIDGE_CALL_LIMIT = 500
        const val DEFAULT_TIER_TWO_CALL_LIMIT = 100
        const val DEFAULT_HTTP_CALL_LIMIT = 20
        const val DEFAULT_LOG_LINE_LIMIT = 200
        const val MAX_LOG_LINE_CHARS = 4096

        /** 承認済みスナップショットから作る（INV-1: DB を読まない）。 */
        fun from(
            verify: VerifyResult.Ok,
            triggerKey: String,
            triggerType: String,
            eventType: String,
            eventPayload: Map<String, Any?>,
            firedAt: Long,
            clock: () -> Long = System::currentTimeMillis,
        ): ExecutionContext = ExecutionContext(
            revisionId = verify.revision.revisionId,
            entryId = verify.revision.entryId,
            revisionNo = verify.revision.revisionNo,
            triggerKey = triggerKey,
            triggerType = triggerType,
            eventType = eventType,
            eventPayload = eventPayload,
            firedAt = firedAt,
            grantedApiIds = verify.granted,
            approvedTier = verify.revision.approvedTier ?: 0,
            networkAllowlist = app.muse.runtime.security.ManifestAllowlist.parse(verify.revision.manifestJson),
            timeoutMillis = DEFAULT_TIMEOUT_MILLIS,
            bridgeCallLimit = DEFAULT_BRIDGE_CALL_LIMIT,
            tierTwoCallLimit = DEFAULT_TIER_TWO_CALL_LIMIT,
            httpCallLimit = DEFAULT_HTTP_CALL_LIMIT,
            logLineLimit = DEFAULT_LOG_LINE_LIMIT,
            clock = clock,
        )

        /** 引数検証の補助: ログ行の長さを切り詰める（設計書 §3.1: 各行 4KB）。 */
        fun truncateLogLine(line: String): String =
            if (line.length <= MAX_LOG_LINE_CHARS) line else line.substring(0, MAX_LOG_LINE_CHARS)
    }
}
