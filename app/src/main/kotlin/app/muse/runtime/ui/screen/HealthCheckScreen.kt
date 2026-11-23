// ASSUMPTION: 設計書 §1.5 の初回セットアップ可視化。次の 5 項目を 1 画面で見せ、
//             未達の項目には「設定を開く」導線を出す。要求ダイアログは自動で出さない。
//   1. 通知の許可（POST_NOTIFICATIONS）
//   2. 正確なアラームの許可（SCHEDULE_EXACT_ALARM）
//   3. 電池最適化の除外
//   4. アクセシビリティサービス（Tier 2 を使う場合。「制限付き設定を許可」の案内も出す）
//   5. GAS URL と同期間隔
// ASSUMPTION: サイドロードアプリ（Android 13+）でアクセシビリティを有効化するには
//             「制限付き設定を許可」が先に必要（設計書 §1.5）。案内文で明示する。
// INV-8: 設定画面へ遷移するだけで、URL などの値は表示しない。
package app.muse.runtime.ui.screen

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.muse.runtime.platform.a11y.A11yServiceStarter
import app.muse.runtime.platform.a11y.MuseAccessibilityService
import app.muse.runtime.platform.alarm.ExactAlarmStatus
import app.muse.runtime.platform.service.MuseForegroundService
import app.muse.runtime.requireContainer
import app.muse.runtime.ui.theme.TierColors
import app.muse.runtime.core.Tier

/**
 * ヘルスチェック（設計書 §1.5）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthCheckScreen(onBack: () -> Unit) {
    val container = requireContainer()
    val context = LocalContext.current
    var refresh by remember { mutableStateOf(0) }

    val notificationsOk = context.hasNotificationPermission()
    val exactAlarmStatus = remember(refresh) {
        runCatching { container.exactAlarmScheduler.exactAlarmStatus() }.getOrDefault(ExactAlarmStatus.NOT_APPLICABLE)
    }
    val batteryOptimized = remember(refresh) { context.isIgnoringBatteryOptimizations() }
    val a11yConnected = remember(refresh) { MuseAccessibilityService.isRunning() }
    val serviceRunning = remember(refresh) { MuseForegroundService.isRunning() }
    var config by remember { mutableStateOf<app.muse.runtime.data.settings.SyncConfig?>(null) }
    androidx.compose.runtime.LaunchedEffect(refresh) {
        config = runCatching { container.syncSettings.current() }.getOrNull()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("ヘルスチェック") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "初回セットアップでは、次の項目を順に有効にしてください。",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            item {
                CheckRow(
                    title = "通知の許可",
                    detail = if (notificationsOk) "許可済み" else "未許可（常駐通知・承認通知が出ません）",
                    ok = notificationsOk,
                ) {
                    OutlinedButton(onClick = { context.openAppNotificationSettings() }) { Text("設定を開く") }
                }
            }
            item {
                CheckRow(
                    title = "正確なアラーム",
                    detail = when (exactAlarmStatus) {
                        ExactAlarmStatus.ALLOWED -> "許可済み"
                        ExactAlarmStatus.DENIED -> "未許可（時刻トリガーが最大 9 分遅れる場合があります）"
                        ExactAlarmStatus.NOT_APPLICABLE -> "この OS では不要です"
                    },
                    ok = exactAlarmStatus != ExactAlarmStatus.DENIED,
                ) {
                    if (exactAlarmStatus == ExactAlarmStatus.DENIED) {
                        OutlinedButton(onClick = { context.openExactAlarmSettings() }) { Text("設定を開く") }
                    }
                }
            }
            item {
                CheckRow(
                    title = "電池の最適化除外",
                    detail = if (batteryOptimized) "除外済み" else "未除外（Doze で実行が遅れる場合があります）",
                    ok = batteryOptimized,
                ) {
                    if (!batteryOptimized) {
                        OutlinedButton(onClick = { context.requestIgnoreBatteryOptimizations() }) { Text("要求する") }
                    }
                }
            }
            item {
                CheckRow(
                    title = "画面操作サービス（Tier 2）",
                    detail = when {
                        a11yConnected -> "接続済み"
                        else -> "未接続。サイドロード版では先に「制限付き設定を許可」し、" +
                            "そのうえでアクセシビリティを有効にしてください。"
                    },
                    ok = a11yConnected,
                ) {
                    if (!a11yConnected) {
                        OutlinedButton(onClick = { context.startActivity(A11yServiceStarter.settingsIntent(context)) }) {
                            Text("設定を開く")
                        }
                    }
                }
            }
            item {
                CheckRow(
                    title = "GAS URL と同期",
                    detail = when {
                        config?.gasUrl == null -> "URL が未設定です"
                        config?.enabled != true -> "同期が無効です"
                        else -> "設定済み（${config?.intervalMinutes} 分ごと）"
                    },
                    ok = config?.gasUrl != null && config?.enabled == true,
                ) { }
            }
            item {
                CheckRow(
                    title = "常駐サービス",
                    detail = if (serviceRunning) "稼働中" else "停止中（起動すると再開します）",
                    ok = serviceRunning,
                ) {
                    if (!serviceRunning) {
                        OutlinedButton(onClick = { MuseForegroundService.start(context) }) { Text("起動する") }
                    }
                }
            }
            item {
                Button(onClick = { refresh++ }, modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)) {
                    Text("再確認")
                }
            }
        }
    }
}

@Composable
private fun CheckRow(title: String, detail: String, ok: Boolean, action: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row {
                Text(
                    text = if (ok) "✓" else "!",
                    fontWeight = FontWeight.Bold,
                    color = if (ok) TierColors.of(Tier.SAFE) else TierColors.of(Tier.CRITICAL),
                )
                Text("  $title", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            action()
        }
    }
}

private fun Context.hasNotificationPermission(): Boolean =
    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** 通知設定の画面（アプリ単位）。 */
private fun Context.openAppNotificationSettings() {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    }
    startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** 正確なアラームの許可（Android 12+）。 */
private fun Context.openExactAlarmSettings() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
}

/**
 * 電池最適化の除外要求（設計書 §1.5）。
 *
 * ASSUMPTION: `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` の直接要求は Play ポリシー上制限があるが、
 *             本アプリはサイドロード専用（設計書 §5.3）であり、常駐実行に必須のため要求する。
 */
private fun Context.isIgnoringBatteryOptimizations(): Boolean {
    val power = getSystemService(PowerManager::class.java) ?: return false
    return power.isIgnoringBatteryOptimizations(packageName)
}

private fun Context.requestIgnoreBatteryOptimizations() {
    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
}
