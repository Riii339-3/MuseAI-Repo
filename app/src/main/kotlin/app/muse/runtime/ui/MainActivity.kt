// ASSUMPTION: 設計書 §1.3 の `MainActivity`（完成版）。画面遷移は Navigation ライブラリを足さず、
//             単一 Activity + 自前のスタック（[MuseNav]）で行う（依存を増やさない方針: §1.2）。
// ASSUMPTION: 権限要求（通知・正確なアラーム・電池最適化除外）はヘルスチェック画面から行う。
//             起動時に自動でダイアログを出さない（設計書 §1.5 は「可視化」を求めており、
//             一方的な要求は求めていない）。
// ASSUMPTION: 起動直後に常駐を開始する（設計書 §0.4）。RuntimeLifecycle.ensureRunning は冪等。
// INV-8: ここからログに秘匿値を出さない。
package app.muse.runtime.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import app.muse.runtime.LocalAppContainer
import app.muse.runtime.MuseApp
import app.muse.runtime.platform.RuntimeLifecycle
import app.muse.runtime.ui.screen.MuseRoot
import app.muse.runtime.ui.theme.MuseTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Muse Runtime の起動画面（設計書 §1.3）。
 */
class MainActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as MuseApp).container
        // 常駐の整備（アラーム・周期ジョブ・サービス起動）。冪等なので毎回呼んでよい。
        scope.launch { runCatching { RuntimeLifecycle.ensureRunning(this@MainActivity) } }
        setContent {
            MuseTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    MuseRoot()
                }
            }
        }
    }
}
