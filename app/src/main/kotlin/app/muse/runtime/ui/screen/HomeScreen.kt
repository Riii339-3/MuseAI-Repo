// ASSUMPTION: 設計書 §1.3 の Home。表示するのは
//   - 常駐状態（サービス・アラーム・a11y・正確アラーム・通知）
//   - 承認待ち件数（あれば赤バッジ）
//   - 直近のセキュリティイベント（設計書 §4.6:「直近のイベントをホームに表示」）
//   - 主要導線（承認・スクリプト・ログ・設定・ヘルスチェック）
// INV-8: 通知・画面に秘匿値を出さない。
package app.muse.runtime.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.muse.runtime.requireContainer
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.platform.alarm.ExactAlarmStatus
import app.muse.runtime.ui.Route
import app.muse.runtime.ui.component.InfoCard
import app.muse.runtime.ui.component.LabeledRow
import app.muse.runtime.ui.component.SectionTitle
import app.muse.runtime.ui.component.TierBadge
import kotlinx.coroutines.flow.flowOf

/**
 * ホーム（設計書 §1.3）。
 */
@Composable
fun HomeScreen(onNavigate: (Route) -> Unit) {
    val container = requireContainer()
    val scripts by remember { container.scriptRepository.observeSummaries() }
        .collectAsState(initial = emptyList())
    val pending by remember { container.scriptRepository.observePendingApprovals() }
        .collectAsState(initial = emptyList())
    val securityEvents by remember { container.database.securityEventDao().observeRecent(5) }
        .collectAsState(initial = emptyList())

    var health by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        health = runCatching { container.exactAlarmScheduler.exactAlarmStatus().name }.getOrNull()
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Muse Runtime") }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = if (container.executionScheduler.isHalted) "停止中（キルスイッチ）" else "稼働中",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            item {
                InfoCard(title = "承認待ち") {
                    LabeledRow("件数", "${pending.size} 件")
                    if (pending.isNotEmpty()) {
                        Button(onClick = { onNavigate(Route.ApprovalList) }, modifier = Modifier.padding(top = 8.dp)) {
                            Text("承認画面を開く")
                        }
                    }
                }
            }
            item {
                InfoCard(title = "稼働状況") {
                    LabeledRow("スクリプト", "${scripts.size} 件（有効 ${scripts.count { it.status == ScriptStatus.ACTIVE }} 件）")
                    LabeledRow("実行中", "${container.executionScheduler.runningCount} 件")
                    LabeledRow("正確なアラーム", healthLabel(health))
                    OutlinedButton(
                        onClick = { onNavigate(Route.HealthCheck) },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text("ヘルスチェック") }
                }
            }
            item {
                SectionTitle("直近のセキュリティイベント")
                if (securityEvents.isEmpty()) {
                    Text("記録はありません", style = MaterialTheme.typography.bodySmall)
                } else {
                    securityEvents.forEach { event ->
                        InfoCard(title = event.type) {
                            LabeledRow("対象", event.entryId ?: "-")
                            LabeledRow("内容", event.detail)
                        }
                    }
                }
                OutlinedButton(onClick = { onNavigate(Route.SecurityEvents) }) { Text("すべて見る") }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { onNavigate(Route.Logs) }, modifier = Modifier.weight(1f)) { Text("実行ログ") }
                    OutlinedButton(onClick = { onNavigate(Route.Settings) }, modifier = Modifier.weight(1f)) { Text("設定") }
                }
            }
        }
    }
}

private fun healthLabel(value: String?): String = when (value) {
    ExactAlarmStatus.ALLOWED.name -> "使用可"
    ExactAlarmStatus.DENIED.name -> "未許可（最大 9 分遅れる場合あり）"
    ExactAlarmStatus.NOT_APPLICABLE.name -> "OS が非対応"
    else -> "確認中"
}
