// ASSUMPTION: 設計書 §3.3 の log.* を実装する。アプリ内ログのみ（通知・外部送信をしない）。
//             INV-8: メッセージは 4KB で切詰め、コード全文や秘匿値は書かない（呼び出し側の責任）。
// ASSUMPTION: `console.log` は `Muse.log.info` の別名（§3.1）。SandboxFactory が別名を張る。
// ASSUMPTION: 出力先は [ScriptLogSink]。既定実装は Logcat と実行ログ（200 行上限/実行）。
package app.muse.runtime.bridge.tier0

import android.util.Log
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.RateLimit
import app.muse.runtime.core.Tier
import app.muse.runtime.engine.ExecutionContext

/**
 * スクリプトのログ出力先（設計書 §3.1 / §3.3）。
 */
interface ScriptLogSink {
    fun write(ctx: ExecutionContext, level: String, message: String)
}

/**
 * Logcat と実行ログへ書く既定実装。
 *
 * INV-8: タグに entryId を含めない（entryId は秘匿値ではないが、端末ログの最小化のため revision のみ）。
 */
class LogcatScriptLogSink : ScriptLogSink {
    override fun write(ctx: ExecutionContext, level: String, message: String) {
        if (!ctx.countLogLine()) return
        val line = ExecutionContext.truncateLogLine(message)
        when (level) {
            "debug" -> Log.d(TAG, "[${ctx.revisionId}] $line")
            "info" -> Log.i(TAG, "[${ctx.revisionId}] $line")
            "warn" -> Log.w(TAG, "[${ctx.revisionId}] $line")
            else -> Log.e(TAG, "[${ctx.revisionId}] $line")
        }
    }

    private companion object {
        const val TAG = "MuseScript"
    }
}

/**
 * log.debug / info / warn / error（同一シグネチャ・同期）。
 */
object LogApi {

    fun descriptors(sink: ScriptLogSink): List<ApiDescriptor> =
        listOf("debug", "info", "warn", "error").map { level ->
            ApiDescriptor(
                apiId = "log.$level",
                tier = Tier.SAFE,
                isAsync = false,
                argSchema = ArgSchema(listOf(ArgSpec("message", ArgType.STRING, maxChars = ExecutionContext.MAX_LOG_LINE_CHARS))),
                rateLimit = RateLimit.PER_EXECUTION.let { null },
                androidPermissions = emptySet(),
                handler = { ctx, args ->
                    val message = JsArgs.Reader(args).string(0, "message", maxChars = ExecutionContext.MAX_LOG_LINE_CHARS)
                    sink.write(ctx, level, message ?: "")
                    null
                },
            )
        }
}
