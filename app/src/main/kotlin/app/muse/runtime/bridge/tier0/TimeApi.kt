// ASSUMPTION: 設計書 §3.3 の time.now / time.info を実装する。
// ASSUMPTION: dayOfWeek は 1=月曜..7=日曜（§3.3）で、java.time.DayOfWeek.value と一致する（ISO-8601）。
// ASSUMPTION: offsetMinutes は現在のゾーンオフセット（分）。DST を考慮するため Instant から算出する。
package app.muse.runtime.bridge.tier0

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.core.Tier
import java.time.Instant
import java.time.ZoneId

/**
 * time.now / time.info（設計書 §3.3、同期）。
 */
object TimeApi {

    fun descriptors(clock: () -> Long = System::currentTimeMillis, zone: () -> ZoneId = ZoneId::systemDefault): List<ApiDescriptor> = listOf(
        ApiDescriptor(
            apiId = "time.now",
            tier = Tier.SAFE,
            isAsync = false,
            argSchema = ArgSchema(),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { _, _ -> clock() },
        ),
        ApiDescriptor(
            apiId = "time.info",
            tier = Tier.SAFE,
            isAsync = false,
            argSchema = ArgSchema(),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { _, _ ->
                val now = Instant.ofEpochMilli(clock()).atZone(zone())
                mapOf(
                    "zone" to now.zone.id,
                    "offsetMinutes" to (now.offset.totalSeconds / 60),
                    "hour" to now.hour,
                    "minute" to now.minute,
                    "dayOfWeek" to now.dayOfWeek.value,
                )
            },
        ),
    )
}
