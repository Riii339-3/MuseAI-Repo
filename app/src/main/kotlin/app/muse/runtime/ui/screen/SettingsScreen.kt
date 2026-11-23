// ASSUMPTION: 設計書 §1.5 / §4.6 の設定画面。
//   - GAS URL と共有シークレット（入力は隠す・保存後の値を再表示しない）
//   - 同期の有効/無効・間隔（15..1440 分）
//   - 今すぐ同期
//   - キルスイッチ（全停止）と解除
// INV-8: GAS URL・共有シークレットを画面に出さない（既設定かどうかだけ表示）。
// INV-10: URL は SyncSettings.setGasUrl が https とホストの妥当性を検証する。
package app.muse.runtime.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.muse.runtime.data.settings.SyncSettings
import app.muse.runtime.platform.RuntimeLifecycle
import app.muse.runtime.platform.work.SyncWorker
import app.muse.runtime.requireContainer
import app.muse.runtime.ui.component.InfoCard
import app.muse.runtime.ui.component.LabeledRow
import app.muse.runtime.ui.component.SectionTitle
import app.muse.runtime.ui.theme.TierColors
import app.muse.runtime.core.Tier
import kotlinx.coroutines.launch

/**
 * 設定（設計書 §1.5 / §4.6）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val container = requireContainer()
    val scope = rememberCoroutineScope()
    val config by remember { container.syncSettings.observe() }.collectAsState(initial = null)

    var gasUrlInput by remember { mutableStateOf("") }
    var secretInput by remember { mutableStateOf("") }
    var intervalInput by remember { mutableStateOf("60") }
    var message by remember { mutableStateOf<String?>(null) }
    var halted by remember { mutableStateOf(container.executionScheduler.isHalted) }

    LaunchedEffect(config) {
        config?.let { if (intervalInput.toIntOrNull() == null) intervalInput = it.intervalMinutes.toString() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("設定") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                InfoCard(title = "同期（GAS）") {
                    LabeledRow("有効", if (config?.enabled == true) "はい" else "いいえ")
                    LabeledRow("URL", if (config?.gasUrl != null) "設定済み" else "未設定")
                    LabeledRow("共有シークレット", if (config?.hasSharedSecret == true) "設定済み" else "未設定")
                    LabeledRow("間隔", "${config?.intervalMinutes ?: SyncSettings.DEFAULT_INTERVAL_MINUTES} 分")
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("同期する", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(
                            checked = config?.enabled == true,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    runCatching { container.syncSettings.setEnabled(enabled) }
                                    message = if (enabled) "同期を有効にしました" else "同期を無効にしました"
                                }
                            },
                        )
                    }
                }
            }
            item {
                SectionTitle("GAS URL（https のみ）")
                OutlinedTextField(
                    value = gasUrlInput,
                    onValueChange = { gasUrlInput = it },
                    singleLine = true,
                    placeholder = { Text("https://script.google.com/macros/s/…/exec") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        scope.launch {
                            message = runCatching {
                                container.syncSettings.setGasUrl(gasUrlInput)
                                gasUrlInput = ""
                                "URL を保存しました"
                            }.getOrElse { "URL を保存できません（https と形式を確認してください）" }
                        }
                    },
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text("URL を保存") }
            }
            item {
                SectionTitle("共有シークレット（${SyncSettings.MIN_SECRET_LENGTH} 文字以上）")
                OutlinedTextField(
                    value = secretInput,
                    onValueChange = { secretInput = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                message = runCatching {
                                    container.syncSettings.setSharedSecret(secretInput)
                                    secretInput = ""
                                    "シークレットを保存しました"
                                }.getOrElse { "長さ不足などで保存できませんでした" }
                            }
                        },
                    ) { Text("保存") }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                runCatching { container.syncSettings.setSharedSecret(null) }
                                message = "シークレットを削除しました"
                            }
                        },
                    ) { Text("削除") }
                }
            }
            item {
                SectionTitle("同期間隔（分）")
                OutlinedTextField(
                    value = intervalInput,
                    onValueChange = { intervalInput = it.filter { ch -> ch.isDigit() }.take(4) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        val minutes = intervalInput.toIntOrNull()
                        scope.launch {
                            message = if (minutes == null) {
                                "数値を入力してください"
                            } else {
                                runCatching {
                                    container.syncSettings.setIntervalMinutes(minutes)
                                    "間隔を ${minutes} 分にしました"
                                }.getOrElse {
                                    "範囲外です（${SyncSettings.MIN_INTERVAL_MINUTES}〜${SyncSettings.MAX_INTERVAL_MINUTES} 分）"
                                }
                            }
                        }
                    },
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text("保存") }
            }
            item {
                OutlinedButton(
                    onClick = {
                        SyncWorker.enqueueNow(container.context)
                        message = "同期を開始しました"
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("今すぐ同期") }
            }
            item {
                SectionTitle("緊急停止（設計書 §4.6）")
                Text(
                    if (halted) "停止中です。トリガーは解除され、アラームも取り消されています。" else "稼働中です。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (halted) TierColors.of(Tier.CRITICAL) else MaterialTheme.colorScheme.onSurface,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                container.appScope.launch {
                                    app.muse.runtime.platform.RuntimeBridgeHolder.get().killSwitch()
                                }
                                halted = true
                                message = "すべて停止しました"
                            }
                        },
                    ) { Text("全停止") }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                runCatching { RuntimeLifecycle.resume(container.context) }
                                halted = false
                                message = "解除しました（再承認が必要なスクリプトがあります）"
                            }
                        },
                    ) { Text("解除") }
                }
            }
            item {
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Column(Modifier.padding(bottom = 24.dp)) {}
            }
        }
    }
}
