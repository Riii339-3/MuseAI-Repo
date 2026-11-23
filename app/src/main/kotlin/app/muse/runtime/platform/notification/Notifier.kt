// ASSUMPTION: 設計書 §4.4-1 の「承認専用チャンネル」と §0.4 の「常駐通知は IMPORTANCE_LOW」を
//             1 つのクラスにまとめる。チャンネルは 3 種:
//               - resident : 常駐（LOW・サイレント）
//               - approval : 承認待ち（DEFAULT。本文にコードを含めない: INV-8）
//               - security : セキュリティ（HIGH。§4.6 の緊急通知）
// ASSUMPTION: 常駐通知は「全停止」アクションを持つ（設計書 §4.6 のキルスイッチ）。
//             アクションは BroadcastReceiver（AlarmReceiver の ACTION_KILL_SWITCH）経由で実行する
//             （Service を直接 bind しないことで、プロセス終了中でも確実に受ける）。
// ASSUMPTION: スクリプト通知（notify.show）は approval とは別のチャンネル "script" を使い、
//             id は要求値（0 は自動採番）。同一 id は上書き（設計書 §3.3）。
// ASSUMPTION: PendingIntent の requestCode は通知 id と通知種別から決定的に作る
//             （FLAG_IMMUTABLE 必須。Android 12+）。
// INV-8: 通知本文にコード全文・URL・HTTP 本文・画面テキスト・シークレットを含めない。
package app.muse.runtime.platform.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import app.muse.runtime.R
import app.muse.runtime.bridge.tier0.ScriptNotificationSink
import app.muse.runtime.bridge.tier1.PendingLaunchNotifier
import app.muse.runtime.core.registry.ApprovalNotifier
import app.muse.runtime.engine.ExecutionContext
import app.muse.runtime.platform.alarm.AlarmReceiver
import app.muse.runtime.ui.MainActivity

/**
 * 通知の生成と発行（設計書 §0.4 / §4.4-1 / §4.6）。
 */
class Notifier(
    private val context: Context,
) : ScriptNotificationSink, ApprovalNotifier, PendingLaunchNotifier {

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(NotificationManager::class.java)

    /** 常駐通知（IMPORTANCE_LOW・サイレント）。 */
    fun residentNotification(running: Boolean, pendingApprovals: Int): Notification {
        ensureChannels()
        val builder = Notification.Builder(appContext, CHANNEL_RESIDENT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(appContext.getString(R.string.notif_resident_title))
            .setContentText(
                if (running) {
                    appContext.getString(R.string.notif_resident_running)
                } else {
                    appContext.getString(R.string.notif_resident_idle)
                },
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(activityIntent(requestCode = RC_OPEN_APP))
            .addAction(killSwitchAction())
        if (pendingApprovals > 0) {
            // 件数は本文に含めない方針ではなく「コードを含めない」が要件。件数のみ許可する。
            builder.setSubText(appContext.getString(R.string.notif_resident_pending, pendingApprovals))
        }
        return builder.build()
    }

    /** 常駐通知を更新する（Service から呼ぶ）。 */
    fun updateResident(running: Boolean, pendingApprovals: Int = 0) {
        manager.notify(ID_RESIDENT, residentNotification(running, pendingApprovals))
    }

    /** 承認待ち（本文にコードを含めない: §4.4-1）。 */
    override suspend fun notifyPendingApproval(pendingCount: Int, firstEntryId: String?) {
        if (pendingCount <= 0) return
        ensureChannels()
        val notification = Notification.Builder(appContext, CHANNEL_APPROVAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(appContext.getString(R.string.notif_approval_title))
            .setContentText(appContext.getString(R.string.notif_approval_body, pendingCount))
            .setStyle(
                Notification.BigTextStyle().bigText(
                    appContext.getString(R.string.notif_approval_body, pendingCount),
                ),
            )
            .setAutoCancel(true)
            .setContentIntent(activityIntent(requestCode = RC_APPROVAL))
            .build()
        manager.notify(ID_APPROVAL, notification)
        // firstEntryId は表示に使わない（entryId は秘匿値ではないが、通知本文は最小限にする）
    }

    /**
     * `app.launch` / `app.openUrl` のバックグラウンド起動制限の回避（設計書 §3.4 / §5.3）。
     *
     * アクティビティを直接起動できなかったとき、ユーザーがタップして起動する通知を出す。
     * 通知本文にはパッケージ名とホストだけを出し、URI のクエリ・パスは出さない（INV-8）。
     *
     * @return 通知を出せた場合は true
     */
    override fun notifyPendingLaunch(ctx: ExecutionContext, packageName: String, uri: String?): Boolean {
        ensureChannels()
        val host = uri?.let { runCatching { java.net.URI(it).host }.getOrNull() }
        val body = if (host != null) {
            appContext.getString(R.string.notif_pending_launch_body_url, host.take(64))
        } else {
            appContext.getString(R.string.notif_pending_launch_body, packageName.take(64))
        }
        val intent = if (uri != null) {
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            appContext.packageManager.getLaunchIntentForPackage(packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ?: return false
        }
        val pending = PendingIntent.getActivity(
            appContext,
            RC_PENDING_LAUNCH,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(appContext, CHANNEL_SCRIPT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(appContext.getString(R.string.notif_pending_launch_title))
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        return runCatching {
            manager.notify(ID_PENDING_LAUNCH, notification)
            true
        }.getOrDefault(false)
    }

    /**
     * セキュリティ通知（設計書 §4.6: SUSPENDED 発生時は高優先度）。
     */
    fun notifySecurity(title: String, body: String) {
        ensureChannels()
        val notification = Notification.Builder(appContext, CHANNEL_SECURITY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title.take(64))
            .setContentText(body.take(200))
            .setStyle(Notification.BigTextStyle().bigText(body.take(400)))
            .setAutoCancel(true)
            .setContentIntent(activityIntent(requestCode = RC_SECURITY))
            .build()
        manager.notify(ID_SECURITY, notification)
    }

    /** スクリプト通知（設計書 §3.3 notify.show）。 */
    override fun show(ctx: ExecutionContext, title: String, body: String, requestedId: Int?): Int {
        ensureChannels()
        val id = scriptNotificationId(ctx.revisionId, title, requestedId)
        val notification = Notification.Builder(appContext, CHANNEL_SCRIPT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(activityIntent(requestCode = RC_SCRIPT))
            .build()
        manager.notify(id, notification)
        return id
    }

    /**
     * スクリプト由来の通知をすべて取り消す（キルスイッチ: 設計書 §4.6）。
     *
     * ASSUMPTION: 常駐（1）・承認（2）・セキュリティ（3）は残す。キルスイッチの結果を
     *             知らせる必要があるため、消すのは script 帯域（10_000 以上）だけ。
     */
    fun cancelAllScriptNotifications() {
        val posted = runCatching { manager.activeNotifications }.getOrNull().orEmpty()
        posted.asSequence()
            .map { it.id }
            .filter { it >= scriptIdBase }
            .forEach { id -> runCatching { manager.cancel(id) } }
    }

    /** 承認待ち件数（常駐通知のサブテキスト用）。 */
    fun updatePendingApprovalCount(count: Int) {
        updateResident(running = false, pendingApprovals = count)
    }

    private fun activityIntent(requestCode: Int): PendingIntent = PendingIntent.getActivity(
        appContext,
        requestCode,
        Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** キルスイッチ（全停止）のアクション。 */
    private fun killSwitchAction(): Notification.Action = Notification.Action.Builder(
        null,
        appContext.getString(R.string.notif_action_kill_switch),
        PendingIntent.getBroadcast(
            appContext,
            RC_KILL_SWITCH,
            Intent(appContext, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_KILL_SWITCH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).build()

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        // LOW: 常駐（音を鳴らさない）
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESIDENT,
                appContext.getString(R.string.notif_channel_resident),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_APPROVAL,
                appContext.getString(R.string.notif_channel_approval),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setShowBadge(true) },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SECURITY,
                appContext.getString(R.string.notif_channel_security),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { setShowBadge(true) },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SCRIPT,
                appContext.getString(R.string.notif_channel_script),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { setShowBadge(false) },
        )
    }

    companion object {
        const val CHANNEL_RESIDENT = "muse_resident"
        const val CHANNEL_APPROVAL = "muse_approval"
        const val CHANNEL_SECURITY = "muse_security"
        const val CHANNEL_SCRIPT = "muse_script"

        const val ID_RESIDENT = 1
        const val ID_APPROVAL = 2
        const val ID_SECURITY = 3
        const val ID_PENDING_LAUNCH = 4

        /** スクリプト通知の id 帯（常駐系と衝突させない）。 */
        const val scriptIdBase = 10_000
        private const val SCRIPT_ID_MASK = 9_999

        /**
         * スクリプト通知の id 決定（設計書 §3.3）。
         *
         * - 要求 id が 1..9999 なら `scriptIdBase + id`（同一 id は上書き）
         * - 0 / null は自動採番: `scriptIdBase + revisionId*10 + (title.hashCode and 7)`
         *   → 同じスクリプト・同じタイトルは同じ id になり、通知が溜まらない
         * - 常駐系（1..4）とは絶対に衝突しない（帯域 10_000 以上）
         *
         * ASSUMPTION: 自動採番の衝突は「同一スクリプトの同一タイトル」で意図的に許す。
         *             異なるスクリプト間の衝突は revisionId の下位で分かれる。
         */
        fun scriptNotificationId(revisionId: Long, title: String, requestedId: Int?): Int {
            if (requestedId != null && requestedId != 0) {
                return scriptIdBase + (requestedId and SCRIPT_ID_MASK)
            }
            val rev = (revisionId and 0xFFFF).toInt()
            return scriptIdBase + rev * 10 + (title.hashCode() and 0x7)
        }

        private const val RC_OPEN_APP = 100
        private const val RC_APPROVAL = 101
        private const val RC_SECURITY = 102
        private const val RC_SCRIPT = 103
        private const val RC_KILL_SWITCH = 104
        private const val RC_PENDING_LAUNCH = 105
    }
}
