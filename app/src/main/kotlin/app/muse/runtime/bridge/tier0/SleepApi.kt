// ASSUMPTION: 設計書 §3.3 の `sleep(ms)`。ms は 30000 以下。実行タイムアウトは呼び出し側
//             （ScriptRunner の withTimeout）が担保し、ここでは「残り時間を超える sleep」を拒否する。
// ASSUMPTION: 実行コンテキストの残り時間を超える待機は E_TIMEOUT とする（fail-closed）。
package app.muse.runtime.bridge.tier0

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.core.Tier
import app.muse.runtime.engine.ExecutionContext
import kotlinx.coroutines.delay

/**
 * sleep（設計書 §3.3、非同期）。
 */
object SleepApi {

    private const val MAX_SLEEP_MS = 30_000L

    fun descriptor(): ApiDescriptor = ApiDescriptor(
        apiId = "sleep",
        tier = Tier.SAFE,
        isAsync = true,
        argSchema = ArgSchema(listOf(ArgSpec("ms", ArgType.INT, range = 0L..MAX_SLEEP_MS))),
        rateLimit = null,
        androidPermissions = emptySet(),
        handler = { ctx: ExecutionContext, args ->
            val ms = JsArgs.Reader(args).long(0, "ms", range = 0L..MAX_SLEEP_MS) ?: 0L
            if (ctx.isTimedOut()) throw MuseError.timeout()
            delay(ms)
            null
        },
    )
}
