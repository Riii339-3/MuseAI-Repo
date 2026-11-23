// ASSUMPTION: 単一 Activity のルート。戻る操作のため、スタックを [androidx.activity.compose.BackHandler] で扱う。
// INV-8: 画面タイトルにコード・URL・画面テキストを出さない。
package app.muse.runtime.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import app.muse.runtime.ui.Route

/**
 * 画面スタック（設計書 §1.3）。
 */
@Composable
fun MuseRoot() {
    val backStack = remember { mutableStateListOf<Route>(Route.Home) }
    val current = backStack.last()

    fun push(route: Route) {
        // 同じ画面を二重に積まない
        if (backStack.lastOrNull() != route) backStack.add(route)
    }

    fun pop(): Boolean {
        if (backStack.size <= 1) return false
        backStack.removeAt(backStack.lastIndex)
        return true
    }

    BackHandler(enabled = backStack.size > 1) { pop() }

    when (current) {
        Route.Home -> HomeScreen(onNavigate = ::push)
        Route.ApprovalList -> ApprovalListScreen(onNavigate = ::push, onBack = { pop() })
        Route.Logs -> LogsScreen(onBack = { pop() })
        Route.Settings -> SettingsScreen(onBack = { pop() })
        Route.HealthCheck -> HealthCheckScreen(onBack = { pop() })
        Route.SecurityEvents -> SecurityEventsScreen(onBack = { pop() })
        is Route.ApprovalDetail -> ApprovalDetailScreen(revisionId = current.revisionId, onBack = { pop() })
        is Route.ScriptDetail -> ScriptDetailScreen(entryId = current.entryId, onNavigate = ::push, onBack = { pop() })
    }
}
