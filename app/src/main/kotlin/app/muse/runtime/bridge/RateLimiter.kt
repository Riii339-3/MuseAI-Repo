// ASSUMPTION: 設計書 §3.1 のとおり「api_id 単位でスクリプトごと」に適用する。
//             1 実行につき 1 インスタンスを作り、実行終了時に破棄する（実行間で持ち越さない）。
// ASSUMPTION: 窓の判定は単調時計（SystemClock.elapsedRealtime）ではなく注入可能な時計を使う
//             （テスト容易性。本番は System.currentTimeMillis）。
// ASSUMPTION: 上限超過は E_RATE_LIMITED。呼び出し回数は「許可された呼び出し」だけを数える。
package app.muse.runtime.bridge

/**
 * API 単位・実行単位のレート制限（設計書 §3.1）。
 */
class RateLimiter(
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** api_id → 呼び出し履歴（窓内の時刻）。 */
    private val calls = HashMap<String, ArrayDeque<Long>>()

    /**
     * 呼び出しを記録し、上限超過なら例外。
     *
     * @return 記録後の窓内呼び出し回数
     */
    fun acquire(apiId: String, limit: RateLimit?): Int {
        if (limit == null) return 0
        val now = clock()
        val history = calls.getOrPut(apiId) { ArrayDeque() }
        if (limit.windowMillis >= 0) {
            val cutoff = now - limit.windowMillis
            while (history.isNotEmpty() && history.first() <= cutoff) history.removeFirst()
        }
        if (history.size >= limit.maxCalls) {
            throw MuseError.rateLimited("too many calls to $apiId")
        }
        history.addLast(now)
        return history.size
    }

    /** 窓内の呼び出し回数（監査・表示用）。 */
    fun count(apiId: String): Int = calls[apiId]?.size ?: 0

    /** 実行終了時の後始末（参照を切る）。 */
    fun clear() = calls.clear()
}
