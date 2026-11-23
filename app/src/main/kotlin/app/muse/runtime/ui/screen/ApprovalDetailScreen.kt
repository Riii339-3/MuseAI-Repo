// ASSUMPTION: 設計書 §4.4-2 の承認画面。必須表示項目をすべて出し、
//             「コード末尾までスクロールするまで承認ボタンを無効」にする（§4.4-2 末尾）。
//             - 表示するハッシュは [ApprovalPresentation.displayedSha256]（画面が計算したもの）。
//               承認時は必ず同じ値（rawSha256）を ApprovalManager へ渡す（§4.4-3-1 の TOCTOU 対策）。
//             - Tier 2 は生体認証のみ（DEVICE_CREDENTIAL 不可: §4.4-4）。
//             - BiometricPrompt の結果を待ってから approve() を呼ぶ。
// ASSUMPTION: 承認の成否は画面に出す（成功は閉じる・失敗は理由のみ。コード・URL は出さない）。
// INV-8: 失敗理由に秘匿値を含めない（ApprovalManager は code を含まない理由しか返さない）。
// INV-9: 承認画面は a11y サービスから読まれない（自パッケージは denylist）。
package app.muse.runtime.ui.screen

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.app.Activity
import androidx.activity.compose.LocalActivity
import app.muse.runtime.core.Tier
import app.muse.runtime.core.registry.ApiIdTable
import app.muse.runtime.requireContainer
import app.muse.runtime.security.ApprovalResult
import app.muse.runtime.security.AuthResult
import app.muse.runtime.ui.ApprovalPresentation
import app.muse.runtime.ui.component.CodeBlock
import app.muse.runtime.ui.component.InfoCard
import app.muse.runtime.ui.component.LabeledRow
import app.muse.runtime.ui.component.SectionTitle
import app.muse.runtime.ui.component.TierBadge
import app.muse.runtime.ui.theme.TierColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 承認詳細（設計書 §4.4-2）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalDetailScreen(revisionId: Long, onBack: () -> Unit) {
    val container = requireContainer()
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val listState = rememberLazyListState()

    var presentation by remember(revisionId) { mutableStateOf<ApprovalPresentation?>(null) }
    var message by remember(revisionId) { mutableStateOf<String?>(null) }
    var busy by remember(revisionId) { mutableStateOf(false) }
    var done by remember(revisionId) { mutableStateOf(false) }

    LaunchedEffect(revisionId) {
        presentation = container.scriptRepository.detail(revisionId)?.let { detail ->
            ApprovalPresentation.from(detail, ApiIdTable.descriptions)
        }
    }

    // 設計書 §4.4-2: コード末尾までスクロールするまで承認不可
    val scrolledToEnd by remember { derivedStateOf { listState.canScrollForward.not() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("承認の確認") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        },
    ) { padding ->
        val model = presentation
        if (model == null) {
            Text("リビジョンを読み込めませんでした", modifier = Modifier.padding(padding).padding(16.dp))
            return@Scaffold
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(model.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("  ")
                    TierBadge(model.tier)
                }
            }
            item {
                InfoCard(title = "基本情報") {
                    LabeledRow("entry_id", model.entryId)
                    LabeledRow("revision", "#${model.revisionNo}")
                    LabeledRow("取得日時", formatDateTime(model.fetchedAt))
                    LabeledRow("状態", model.status.name + (model.statusReason?.let { "（$it）" } ?: ""))
                }
            }
            item {
                InfoCard(title = "要求権限（${model.permissions.size} 件）") {
                    model.permissions.forEach { row ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            TierBadge(row.tier)
                            Text("  ")
                            Column(Modifier.weight(1f)) {
                                Text(row.apiId, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(row.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (row.undeclared) {
                                    Text("シートで宣言されていません（R040）", style = MaterialTheme.typography.labelSmall, color = TierColors.criticalLight)
                                }
                                if (row.overDeclared) {
                                    Text("宣言のみで未使用（R040）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            if (model.networkAllowlist.isNotEmpty()) {
                item {
                    InfoCard(title = "通信先（Tier 2）") {
                        LabeledRow("許可ドメイン", model.networkAllowlist.joinToString("\n"))
                    }
                }
            }
            item {
                InfoCard(title = "トリガー（${model.triggers.size} 件）") {
                    if (model.triggers.isEmpty()) {
                        Text("なし（手動実行のみ）", style = MaterialTheme.typography.bodySmall)
                    }
                    model.triggers.forEach { trigger ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            TierBadge(trigger.tier)
                            Text("  ")
                            Column(Modifier.weight(1f)) {
                                Text("${trigger.type}（${trigger.key}）", style = MaterialTheme.typography.bodyMedium)
                                Text(trigger.condition, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (model.tier == Tier.CRITICAL) {
                item {
                    Text(
                        "このスクリプトは画面の読取・操作や外部通信を行えます。内容を必ず確認してください。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TierColors.of(Tier.CRITICAL),
                    )
                }
            }
            item {
                SectionTitle("コード全文")
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    CodeBlock(code = model.code)
                }
            }
            item {
                SectionTitle("bundle_sha256（表示した文字列が承認対象）")
                Text(
                    text = model.displayedSha256,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                )
            }
            item {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                if (!model.canApprove) {
                    Text(
                        "この状態（${model.status.name}）では承認できません。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        enabled = model.canApprove && scrolledToEnd && !busy,
                        onClick = {
                            val host = activity
                            if (host == null) {
                                message = "端末認証を開始できません"
                                return@Button
                            }
                            busy = true
                            message = null
                            promptBiometric(
                                activity = host,
                                biometricOnly = model.requiresBiometricOnly,
                                onResult = { auth ->
                                    scope.launch {
                                        when (val result = container.scriptRepository.approve(model.revisionId, model.rawSha256, auth)) {
                                            is ApprovalResult.Activated -> {
                                                done = true
                                                message = "承認しました（${result.permissions.size} 権限）"
                                                onBack()
                                            }
                                            is ApprovalResult.Rejected -> message = "拒否されました"
                                            is ApprovalResult.Failed -> message = "承認できませんでした: ${result.reason}"
                                        }
                                        busy = false
                                    }
                                },
                                onCancel = {
                                    busy = false
                                    message = "認証がキャンセルされました"
                                },
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (scrolledToEnd) "承認する" else "末尾までスクロールしてください")
                    }
                    OutlinedButton(
                        enabled = model.canApprove && !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                when (container.scriptRepository.reject(model.revisionId)) {
                                    is ApprovalResult.Rejected -> { message = "拒否しました"; onBack() }
                                    else -> message = "拒否できませんでした"
                                }
                                busy = false
                            }
                        },
                        modifier = Modifier.weight(0.5f),
                    ) { Text("拒否") }
                }
                message?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
                if (done) Text("完了", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/**
 * 端末認証（設計書 §4.4-4）。
 *
 * - Tier 1: `BIOMETRIC_STRONG or DEVICE_CREDENTIAL`
 * - Tier 2: `BIOMETRIC_STRONG` のみ（生体未登録の端末では承認不可）
 *
 * ASSUMPTION: minSdk=31 のためプラットフォームの [android.hardware.biometrics.BiometricPrompt]
 *             （API 28+）を使う。androidx.biometric は FragmentActivity を要求し、
 *             依存を増やさない方針（設計書 §1.2）と衝突するため。生体認証は
 *             システム UI で行われる点は同じ（§4.4 の「スクリプトから発火できない」要件を満たす）。
 * ASSUMPTION: 生体が使えない端末で Tier 2 を求められた場合は失敗として扱う
 *             （DEVICE_CREDENTIAL にフォールバックしない）。
 */
private fun promptBiometric(
    activity: Activity,
    biometricOnly: Boolean,
    onResult: (AuthResult) -> Unit,
    onCancel: () -> Unit,
) {
    val authenticators = if (biometricOnly) {
        BiometricManager.Authenticators.BIOMETRIC_STRONG
    } else {
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
    }
    val manager = activity.getSystemService(BiometricManager::class.java)
    if (manager == null || manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
        onResult(AuthResult.failed(AuthResult.Kind.BIOMETRIC))
        return
    }
    val builder = BiometricPrompt.Builder(activity)
        .setTitle("承認の確認")
        .setSubtitle("このスクリプトを実行可能にします")
        .setAllowedAuthenticators(authenticators)
        .setConfirmationRequired(true)
    val prompt = builder.build()
    prompt.authenticate(
        android.os.CancellationSignal(),
        activity.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                // DEVICE_CREDENTIAL のみ許可されるのは Tier 1。
                // 認証種別は AuthenticationResult からは取得できないため、
                // 「Tier 2 は BIOMETRIC_STRONG のみを許可した」構成で担保する。
                onResult(AuthResult(AuthResult.Kind.BIOMETRIC, true))
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onCancel()

            override fun onAuthenticationFailed() {
                // 1 回の失敗では閉じない（システム UI が再試行を出す）
            }
        },
    )
}

private fun formatDateTime(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMs))
