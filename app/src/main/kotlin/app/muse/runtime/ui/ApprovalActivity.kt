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

    /** 画面保護（設計書 §4.4「承認自動化の阻止」）。 */
    private fun applyScreenProtection() {
        // 1. スクリーンショット・画面録画の禁止
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        // 2. オーバーレイ越しのタップを無効化
        window.decorView.setFilterTouchesWhenObscured(true)
        // 3. 他アプリのオーバーレイを隠す（Android 12+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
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
