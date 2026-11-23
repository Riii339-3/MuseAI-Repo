// ASSUMPTION: 設計書 §1.3 の ScriptDetail。ACTIVE の内容（コード・権限・トリガー・承認情報）を表示し、
//             取消（REVOKED: §2.3）と手動実行（§3.1 の MANUAL トリガー）の導線を置く。
// ASSUMPTION: 手動実行は ExecutionScheduler へ MANUAL トリガーで依頼する（承認スナップショットは
//             ScriptRunner が検証する）。結果は outcome コードのみ表示する（INV-8）。
package app.muse.runtime.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.muse.runtime.core.EntryId
import app.muse.runtime.core.Tier
import app.muse.runtime.core.registry.ApiIdTable
import app.muse.runtime.data.repo.ScriptDetail
import app.muse.runtime.engine.ExecutionRequest
import app.muse.runtime.requireContainer
import app.muse.runtime.ui.ApprovalPresentation
import app.muse.runtime.ui.Route
import app.muse.runtime.ui.component.CodeBlock
import app.muse.runtime.ui.component.InfoCard
import app.muse.runtime.ui.component.LabeledRow
import app.muse.runtime.ui.component.SectionTitle
import app.muse.runtime.ui.component.TierBadge
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * スクリプト詳細（設計書 §1.3）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScriptDetailScreen(entryId: String, onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val container = requireContainer()
    val scope = rememberCoroutineScope()
    var detail by remember(entryId) { mutableStateOf<ScriptDetail?>(null) }
    var message by remember(entryId) { mutableStateOf<String?>(null) }
    var busy by remember(entryId) { mutableStateOf(false) }

    LaunchedEffect(entryId) {
        detail = EntryId.parseOrNull(entryId)?.let { container.scriptRepository.latestDetail(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("スクリプト詳細") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        },
    ) { padding ->
        val model = detail
        if (model == null) {
            Text("スクリプトを読み込めませんでした", modifier = Modifier.padding(padding).padding(16.dp))
            return@Scaffold
        }
        val presentation = ApprovalPresentation.from(model, ApiIdTable.descriptions)
        val tier = Tier.fromLevelOrNull(model.approvedTier ?: model.requiredTier) ?: Tier.SAFE
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(model.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("  ")
                    TierBadge(tier)
                }
            }
            item {
                InfoCard(title = "状態") {
                    LabeledRow("status", model.status.name + (model.statusReason?.let { "（$it）" } ?: ""))
                    LabeledRow("revision", "#${model.revisionNo}")
                    LabeledRow("承認日時", model.approvedAt?.let(::formatDateTime) ?: "-")
                    LabeledRow("承認期限", model.approvalExpiresAt?.let(::formatDateTime) ?: "無期限")
                }
            }
            item {
                InfoCard(title = "要求権限（${presentation.permissions.size} 件）") {
                    presentation.permissions.forEach { row ->
                        LabeledRow(row.apiId, row.description, valueColor = app.muse.runtime.ui.theme.TierColors.of(row.tier))
                    }
                }
            }
            if (presentation.networkAllowlist.isNotEmpty()) {
                item { InfoCard(title = "通信先") { LabeledRow("許可ドメイン", presentation.networkAllowlist.joinToString("\n")) } }
            }
            item {
                InfoCard(title = "トリガー") {
                    presentation.triggers.forEach { LabeledRow("${it.type}（${it.key}）", it.condition) }
                    if (presentation.triggers.isEmpty()) Text("なし", style = MaterialTheme.typography.bodySmall)
                }
            }
            item {
                SectionTitle("コード")
                CodeBlock(code = model.code)
            }
            item {
                SectionTitle("bundle_sha256")
                Text(presentation.displayedSha256, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        enabled = !busy && model.status == app.muse.runtime.core.ScriptStatus.ACTIVE,
                        onClick = {
                            busy = true
                            scope.launch {
                                val result = container.executionScheduler.execute(
                                    ExecutionRequest(
                                        revisionId = model.revisionId,
                                        triggerKey = "manual",
                                        triggerType = "MANUAL",
                                        eventType = "MANUAL",
                                    ),
                                )
                                message = when {
                                    result == null -> "実行できません（停止中または上限超過）"
                                    else -> "実行結果: ${result.outcome}" + (result.errorCode?.let { " / $it" } ?: "")
                                }
                                busy = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("今すぐ実行") }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                val target = EntryId.parseOrNull(model.entryId)
                                val revoked = if (target != null) container.scriptRepository.revoke(target) else 0
                                message = if (revoked > 0) "取消しました" else "取消できませんでした"
                                busy = false
                                if (revoked > 0) onBack()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("取消") }
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
    }
}

private fun formatDateTime(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
