// ASSUMPTION: 設計書 §1.3 の Logs。execution_logs の直近 200 件を新しい順に表示する。
//             outcome・error_code・message（1KB 以下に切り詰め済み）だけを出し、
//             コード全文・URL・本文・画面テキストは出さない（INV-8）。
package app.muse.runtime.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.muse.runtime.requireContainer
import app.muse.runtime.ui.component.LabeledRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 実行ログ（設計書 §1.3 / §4.6）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(onBack: () -> Unit) {
    val container = requireContainer()
    val logs by remember { container.executionLogRepository.observeRecent(200) }
        .collectAsState(initial = emptyList())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("実行ログ") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (logs.isEmpty()) {
                item { Text("実行履歴はありません", style = MaterialTheme.typography.bodyMedium) }
            }
            items(logs, key = { it.executionId }) { log ->
                Card(Modifier.padding(vertical = 2.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        LabeledRow("日時", formatDateTime(log.startedAt))
                        LabeledRow("結果", log.outcome + (log.errorCode?.let { " / $it" } ?: ""))
                        LabeledRow("revision", "#${log.revisionId}")
                        LabeledRow("トリガー", log.eventType)
                        if (!log.message.isNullOrBlank()) {
                            LabeledRow("詳細", log.message.take(300))
                        }
                    }
                }
            }
        }
    }
}

private fun formatDateTime(epochMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
