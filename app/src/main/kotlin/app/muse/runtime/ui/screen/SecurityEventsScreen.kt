// ASSUMPTION: 設計書 §4.6 の「security_events を閲覧できる画面」。
//             INV-6 により追記専用のため、表示のみ（既読化は DAO に markAcknowledged があるが
//             P6 では導線を置かない。監査表示の単純化を優先）。
// INV-8: detail は SecurityEventLogger が 512 字に切り詰め・サニタイズ済み。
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.muse.runtime.requireContainer
import app.muse.runtime.ui.component.LabeledRow
import app.muse.runtime.ui.theme.TierColors
import app.muse.runtime.core.Tier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * セキュリティイベント（設計書 §4.6）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecurityEventsScreen(onBack: () -> Unit) {
    val container = requireContainer()
    val events by remember { container.database.securityEventDao().observeRecent(200) }
        .collectAsState(initial = emptyList())

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("セキュリティイベント") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (events.isEmpty()) {
                item { Text("記録はありません", style = MaterialTheme.typography.bodyMedium) }
            }
            items(events, key = { it.id }) { event ->
                Card(Modifier.padding(vertical = 2.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(event.type, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = TierColors.of(Tier.CRITICAL))
                        LabeledRow("日時", formatDateTime(event.at))
                        LabeledRow("entry", event.entryId ?: "-")
                        LabeledRow("revision", event.revisionId?.toString() ?: "-")
                        LabeledRow("内容", event.detail)
                    }
                }
            }
        }
    }
}

private fun formatDateTime(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
