// ASSUMPTION: 契約テスト用の ApiDescriptor 生成器。Android の Context を必要としないため、
//             実装ハンドラは「未実装」を返すダミーにし、api_id と Tier の表だけを本番と同じ経路で
//             組み立てる（[DefaultBridgeRegistry] の init 検査が本番の過不足を検出する）。
package app.muse.runtime.bridge

import app.muse.runtime.core.registry.ApiIdTable
import app.muse.runtime.core.registry.DefaultBridgeRegistry

/**
 * 設計書 §3 の宣言表から [ApiDescriptor] を組み立てる。
 */
object TestApiCatalog {

    /** 宣言表そのものから作った Registry（本番の Registry と同一の検査を通る）。 */
    fun registry(): DefaultBridgeRegistry = DefaultBridgeRegistry(
        descriptors = ApiIdTable.all.map { (apiId, tier) ->
            ApiDescriptor(
                apiId = apiId,
                tier = tier,
                isAsync = true,
                argSchema = ArgSchema(),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { _, _ -> null },
            )
        },
        declared = ApiIdTable.all,
    )
}
