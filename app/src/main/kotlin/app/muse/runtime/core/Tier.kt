// ASSUMPTION: 設計書 §3.2 の 0/1/2 をそのまま level に持つ。DB には level(Int) で保存する。
// ASSUMPTION: 未知の level は fail-closed（例外）とし、既定 Tier へ丸めない。
package app.muse.runtime.core

/**
 * スクリプトの権限段階（設計書 §3.2）。
 *
 * - [SAFE] (0): 自アプリ内・無害な読み取り。自動承認。
 * - [ELEVATED] (1): ユーザーに知覚される OS 状態の変更。端末認証による承認が必要。
 * - [CRITICAL] (2): 他アプリ画面の読取・操作、外部通信、クリップボード読取。生体強制・期限付き。
 *
 * INV-2: どの api_id がどの Tier かは [app.muse.runtime.core.registry.BridgeRegistry] だけが決める。
 * この型は「段階の定義」だけを持ち、api_id との対応は持たない。
 */
enum class Tier(val level: Int) {
    SAFE(0),
    ELEVATED(1),
    CRITICAL(2),
    ;

    /** この Tier が要求する承認方式（設計書 §3.2 / §4.4）。 */
    val requiresUserApproval: Boolean
        get() = this != SAFE

    /** Tier 2 は生体認証のみ（DEVICE_CREDENTIAL 不可）。 */
    val requiresBiometricOnly: Boolean
        get() = this == CRITICAL

    companion object {
        /** 表示順（弱い順）。 */
        val ordered: List<Tier> = listOf(SAFE, ELEVATED, CRITICAL)

        /** level から Tier を引く。未知は null（呼び出し側で fail-closed に扱う）。 */
        fun fromLevelOrNull(level: Int): Tier? = ordered.firstOrNull { it.level == level }

        /** level から Tier を引く。未知は例外（fail-closed）。 */
        fun fromLevel(level: Int): Tier =
            fromLevelOrNull(level)
                ?: throw IllegalArgumentException("unknown tier level: $level")

        /** 複数 Tier の最大値（リビジョンの required_tier 算出に使う）。 */
        fun maxOf(tiers: Iterable<Tier>): Tier =
            tiers.maxByOrNull { it.level } ?: SAFE
    }
}
