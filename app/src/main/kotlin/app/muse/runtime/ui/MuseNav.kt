// ASSUMPTION: 画面遷移は自前のスタックで行う（Navigation 依存を足さない）。
//             戻る操作は Activity の onBackPressedDispatcher に委譲する（[MuseRoot] が処理）。
// INV-8: ルートに秘匿値を入れない（entryId は秘匿値ではないが、画面再生成で
//        承認対象が入れ替わらないよう revisionId をキーにする）。
package app.muse.runtime.ui

/**
 * 画面のルート（設計書 §1.3 の Home / ApprovalList / ApprovalDetail / ScriptDetail / Logs / Settings / HealthCheck）。
 */
sealed interface Route {
    data object Home : Route

    data object ApprovalList : Route

    /** 承認詳細（設計書 §4.4）。 */
    data class ApprovalDetail(val revisionId: Long) : Route

    /** スクリプト詳細。 */
    data class ScriptDetail(val entryId: String) : Route

    data object Logs : Route

    data object Settings : Route

    data object HealthCheck : Route

    /** セキュリティイベント（設計書 §4.6）。 */
    data object SecurityEvents : Route
}
