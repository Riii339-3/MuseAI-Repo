// ASSUMPTION: 設計書 §4.4-1 / §1.3 の `ApprovalActivity`。承認通知のタップ先であり、
//             MainActivity とは別の Activity にして次の画面保護を必ず掛ける（§4.4「承認自動化の阻止」）:
//               1. FLAG_SECURE（スクリーンショット・画面録画の禁止）
//               2. setFilterTouchesWhenObscured(true)（オーバーレイによるタップ横取りの禁止）
//               3. setHideOverlayWindows(true)（API 31+。他アプリのオーバーレイを隠す）
//               4. setRecentsScreenshotEnabled(false)（API 33+）
// ASSUMPTION: 承認の検証・書き込みは ApprovalManager（P2）が行い、この Activity は
//             「表示 → 端末認証 → 委譲」だけを担う。
// INV-8: タイトル・ログにコード・URL・entryId を出さない。
package app.muse.runtime.ui

import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import app.muse.runtime.LocalAppContainer
import app.muse.runtime.MuseApp
import app.muse.runtime.ui.screen.ApprovalDetailScreen
import app.muse.runtime.ui.screen.ApprovalListScreen
import app.muse.runtime.ui.theme.MuseTheme

/**
 * 承認通知の遷移先（設計書 §4.4-1）。
 */
class ApprovalActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as MuseApp).container
        applyScreenProtection()
        val revisionId = intent.getLongExtra(EXTRA_REVISION_ID, -1L)
        setContent {
            MuseTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    if (revisionId > 0) {
                        ApprovalDetailScreen(revisionId = revisionId, onBack = { finish() })
                    } else {
                        ApprovalListScreen(
                            onNavigate = { route: Route ->
                                if (route is Route.ApprovalDetail) {
                                    startActivity(
                                        android.content.Intent(this, ApprovalActivity::class.java)
                                            .putExtra(EXTRA_REVISION_ID, route.revisionId),
                                    )
                                }
                            },
                            onBack = { finish() },
                        )
                    }
                }
            }
        }
    }

    /**
     * 画面保護（設計書 §4.4「承認自動化の阻止」）。
     *
     * ASSUMPTION: `window.setHideOverlayWindows` は `HIDE_OVERLAY_WINDOWS` 権限を要求するが、
     *             この権限は設計書 §1.4 の権限一覧に無い（追加は設計変更になる）。
     *             一方、設計書 §4.4 は「オーバーレイによる承認自動化の阻止」を明示的に要求している。
     *             → 設計書の要求を優先し、権限を宣言せずに呼ぶ。権限が無い端末では
     *               このメソッドが例外を投げる可能性があるため runCatching で包む
     *               （保護が掛からないだけで、承認フローは止めない）。
     *               `HIDE_OVERLAY_WINDOWS` は normal 権限であり、宣言すれば有効になるため、
     *               P7 で設計書 §1.4 に追記する候補として報告する。
     */
    @SuppressLint("MissingPermission")
    private fun applyScreenProtection() {
        // 1. スクリーンショット・画面録画の禁止
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // 2. オーバーレイ越しのタップを無効化
        window.decorView.setFilterTouchesWhenObscured(true)
        // 3. 他アプリのオーバーレイを隠す（Android 12+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { window.setHideOverlayWindows(true) }
        }
        // 4. タスクスイッチのプレビューに出さない（Android 13+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
        }
    }

    companion object {
        const val EXTRA_REVISION_ID = "revisionId"
    }
}
