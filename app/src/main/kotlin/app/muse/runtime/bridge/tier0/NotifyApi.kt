// ASSUMPTION: 設計書 §3.3 の notify.show。title 64 / body 256 文字以下、25 件/時（スクリプトあたり）、
//             加えてアプリ全体 10 件/時（§3.3 注記）。リンク・アクションは不可。
// ASSUMPTION: 「なりすまし防止としてスクリプト名を自動付与し、承認通知とは別チャンネル」を実装する。
//             スクリプト名 = entryId の path（表示名はコード側で既知でないため entryId を使う）。
// ASSUMPTION: 通知の channel は Notifier（P5）が作る。ここでは [ScriptNotificationSink] に委譲する。
// ASSUMPTION: id 未指定は自動採番（実行ごとの連番 + entryId ハッシュ）で衝突を避ける。
package app.muse.runtime.bridge.tier0

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.RateLimit
import app.muse.runtime.core.Tier
import app.muse.runtime.engine.ExecutionContext
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * スクリプト通知の発行先（P5 の Notifier が実装する）。
 */
interface ScriptNotificationSink {
    /**
     * @return 実際の通知 id（NotificationManager 用）
     */
    fun show(ctx: ExecutionContext, title: String, body: String, requestedId: Int?): Int
}

/**
 * notify.show（設計書 §3.3）。
 */
object NotifyApi {

    private const val MAX_TITLE = 64
    private const val MAX_BODY = 256
    private const val APP_HOURLY_LIMIT = 10

    fun descriptor(
        sink: ScriptNotificationSink,
        clock: () -> Long = System::currentTimeMillis,
    ): ApiDescriptor {
        val appWideCounter = GlobalHourlyCounter(APP_HOURLY_LIMIT, clock)
        val ids = AtomicInteger(0)
        return ApiDescriptor(
            apiId = "notify.show",
            tier = Tier.SAFE,
            isAsync = true,
            argSchema = ArgSchema(
                listOf(
                    ArgSpec(
                        name = "options",
                        type = ArgType.OBJECT,
                    ),
                ),
            ),
            rateLimit = RateLimit.perHour(25),
            androidPermissions = setOf(android.Manifest.permission.POST_NOTIFICATIONS),
            handler = { ctx, args ->
                val options = JsArgs.Reader(args).objectMap(0, "options")
                    ?: throw MuseError.invalidArg("options is required")
                val title = (options["title"] as? String) ?: throw MuseError.invalidArg("title is required")
                val body = (options["body"] as? String) ?: throw MuseError.invalidArg("body is required")
                if (title.length > MAX_TITLE) throw MuseError.invalidArg("title is too long")
                if (body.length > MAX_BODY) throw MuseError.invalidArg("body is too long")
                val requestedId = when (val raw = options["id"]) {
                    null -> null
                    is Number -> JsArgs.toIntOrNull(raw) ?: throw MuseError.invalidArg("invalid id")
                    else -> throw MuseError.invalidArg("invalid id")
                }
                if (!appWideCounter.tryAcquire()) {
                    throw MuseError.rateLimited("app notification limit reached")
                }
                val notificationId = sink.show(
                    ctx,
                    title,
                    body,
                    requestedId ?: nextAutoId(ctx, ids),
                )
                mapOf("notificationId" to notificationId)
            },
        )
    }

    private fun nextAutoId(ctx: ExecutionContext, ids: AtomicInteger): Int {
        val base = (ctx.revisionId and 0xFFFF).toInt() * 1000
        return base + (ids.incrementAndGet() and 0xFF)
    }

    /**
     * アプリ全体の固定窓カウンタ（10 件/時）。
     */
    class GlobalHourlyCounter(
        private val limit: Int,
        private val clock: () -> Long,
    ) {
        private val windowStart = AtomicLong(0)
        private val count = AtomicInteger(0)

        fun tryAcquire(): Boolean {
            val now = clock()
            val start = windowStart.get()
            if (start == 0L || now - start >= 3_600_000L) {
                synchronized(this) {
                    val s = windowStart.get()
                    if (s == 0L || now - s >= 3_600_000L) {
                        windowStart.set(now)
                        count.set(0)
                    }
                }
            }
            return synchronized(this) {
                if (count.get() >= limit) {
                    false
                } else {
                    count.incrementAndGet()
                    true
                }
            }
        }
    }
}
