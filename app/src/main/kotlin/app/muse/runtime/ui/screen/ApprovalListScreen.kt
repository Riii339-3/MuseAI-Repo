// ASSUMPTION: 設計書 §1.3 の ApprovalList。承認待ち（PENDING_APPROVAL）と
//             停止（SUSPENDED）を分けて表示する。停止の再承認は §4.6 の復旧経路。
// INV-8: 一覧にコードを出さない（詳細画面でのみ表示）。
package app.muse.runtime.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.core.Tier
import app.muse.runtime.data.repo.ScriptSummary
import app.muse.runtime.requireContainer
import app.muse.runtime.ui.Route
import app.muse.runtime.ui.component.TierBadge

/**
 * 承認待ち一覧（設計書 §4.4-1）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalListScreen(onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val container = requireContainer()
    val pending by remember { container.scriptRepository.observePendingApprovals() }
        .collectAsState(initial = emptyList())
    val all by remember { container.scriptRepository.observeSummaries() }
        .collectAsState(initial = emptyList())
    val suspended = all.filter { it.status == ScriptStatus.SUSPENDED }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("承認") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Text("承認待ち ${pending.size} 件", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            if (pending.isEmpty()) {
                item { Text("承認待ちはありません", style = MaterialTheme.typography.bodyMedium) }
            }
            items(pending, key = { it.entryId }) { summary ->
                SummaryCard(summary) {
                    summary.revisionId?.let { id -> onNavigate(Route.ApprovalDetail(id)) }
                }
            }
            if (suspended.isNotEmpty()) {
                item { Text("停止中 ${suspended.size} 件", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp)) }
                items(suspended, key = { "s-${it.entryId}" }) { summary ->
                    summary.revisionId?.let { id -> SummaryCard(summary) { onNavigate(Route.ApprovalDetail(id)) } }
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(summary: ScriptSummary, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(14.dp)) {
            Text(summary.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(summary.entryId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TierBadge(Tier.fromLevelOrNull(summary.requiredTier ?: 0))
        }
    }
}
