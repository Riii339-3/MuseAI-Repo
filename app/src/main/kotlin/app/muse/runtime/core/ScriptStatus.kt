// ASSUMPTION: 設計書 §2.3 の 9 状態をそのまま列挙する。DB には name を TEXT 保存する。
// ASSUMPTION: DB から未知の文字列を読んだ場合は例外にして実行しない（fail-closed）。既定値へ丸めない。
package app.muse.runtime.core

/**
 * リビジョンの状態（設計書 §2.3）。
 *
 * 「実行可能」は [ACTIVE] だけで、かつ実行のたびに §4.5 のプリフライト検証を通る必要がある。
 * このプロパティは表示・分岐の補助であり、実行可否の最終判断には使わない（INV-5）。
 */
enum class ScriptStatus(
    /** それ以上遷移しない終端状態か。 */
    val isTerminal: Boolean,
    /** 実行対象になり得る状態か（プリフライト前提の補助フラグ）。 */
    val isExecutable: Boolean,
) {
    /** 取得済・解析前。 */
    FETCHED(isTerminal = false, isExecutable = false),

    /** 静的解析で拒否（禁止構文・未知 API・構文エラー・サイズ超過）。終端。 */
    REJECTED_STATIC(isTerminal = true, isExecutable = false),

    /** Tier 1 以上の承認待ち。 */
    PENDING_APPROVAL(isTerminal = false, isExecutable = false),

    /** 承認済み（Tier 0 は自動）。プリフライトを通った場合のみ実行。 */
    ACTIVE(isTerminal = false, isExecutable = true),

    /** ユーザーが拒否。終端。 */
    REJECTED_USER(isTerminal = true, isExecutable = false),

    /** 実行時の検証失敗・権限違反で停止。 */
    SUSPENDED(isTerminal = false, isExecutable = false),

    /** Tier 2 承認の期限切れ。 */
    EXPIRED(isTerminal = false, isExecutable = false),

    /** 同一 entry の新リビジョンに置換。終端。 */
    SUPERSEDED(isTerminal = true, isExecutable = false),

    /** リモート削除またはユーザー取消。終端。 */
    REVOKED(isTerminal = true, isExecutable = false),
    ;

    companion object {
        /** DB の TEXT から復元する。未知は例外（fail-closed）。 */
        fun fromDb(raw: String): ScriptStatus =
            entries.firstOrNull { it.name == raw }
                ?: throw IllegalArgumentException("unknown status in db: $raw")
    }
}
