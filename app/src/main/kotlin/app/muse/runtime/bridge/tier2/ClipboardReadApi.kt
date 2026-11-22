// ASSUMPTION: 設計書 §3.5 の clipboard.read。Android 10 以降は前面アプリ/IME 以外は読めないため、
//             取得できない場合は E_OS_RESTRICTED を返す（null ではなくエラー）。
// ASSUMPTION: 読み取った内容はログ・監査に残さない（INV-8）。
package app.muse.runtime.bridge.tier2

import android.content.ClipboardManager
import android.content.Context
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.core.Tier

/**
 * clipboard.read（設計書 §3.5、Tier 2）。
 */
object ClipboardReadApi {

    private const val MAX_BYTES = 10 * 1024

    /** クリップボードのテキストを読む。読めない場合は E_OS_RESTRICTED（設計書 §3.5）。 */
    private fun readText(context: Context, clipboard: ClipboardManager): String? {
        if (!clipboard.hasPrimaryClip()) return null
        val clip = clipboard.primaryClip ?: throw MuseError.osRestricted("clipboard is not readable")
        if (clip.itemCount == 0) return null
        val text = clip.getItemAt(0).coerceToText(context)?.toString()
            ?: throw MuseError.osRestricted("clipboard has no text")
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            throw MuseError.permissionDenied("clipboard text is too large")
        }
        return text
    }

    fun descriptor(context: Context): ApiDescriptor {
        val app = context.applicationContext
        return ApiDescriptor(
            apiId = "clipboard.read",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { _, _ ->
                val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: throw MuseError.unavailable("clipboard unavailable")
                readText(app, clipboard)
            },
        )
    }
}
