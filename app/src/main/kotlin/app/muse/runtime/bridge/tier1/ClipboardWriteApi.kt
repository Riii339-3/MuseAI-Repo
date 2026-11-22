// ASSUMPTION: 設計書 §3.4 の clipboard.write。10KB 以下、Tier 1（置換型の詐欺を防ぐため）。
// ASSUMPTION: ClipData にラベルとして自アプリ名を付ける（出所の明示）。
package app.muse.runtime.bridge.tier1

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.core.Tier

/**
 * clipboard.write（設計書 §3.4、Tier 1）。
 */
object ClipboardWriteApi {

    private const val MAX_BYTES = 10 * 1024

    fun descriptor(context: Context): ApiDescriptor {
        val app = context.applicationContext
        return ApiDescriptor(
            apiId = "clipboard.write",
            tier = Tier.ELEVATED,
            isAsync = true,
            argSchema = ArgSchema(listOf(ArgSpec("text", ArgType.STRING, maxChars = MAX_BYTES))),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { ctx, args ->
                val text = JsArgs.Reader(args).string(0, "text") ?: ""
                if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
                    throw MuseError.invalidArg("text exceeds 10KB")
                }
                val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: throw MuseError.unavailable("clipboard unavailable")
                // ラベルは「どのスクリプトが書いたか」を利用者に示す（entryId は秘匿値ではない）
                clipboard.setPrimaryClip(ClipData.newPlainText("Muse: ${ctx.entryId}", text))
                null
            },
        )
    }
}
