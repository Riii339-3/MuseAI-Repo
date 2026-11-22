// ASSUMPTION: 設計書 §3.7 の `BridgeRegistry` を実装する。実体は [DefaultBridgeRegistry] で、
//             全 api_id を 1 つの List として保持する（INV-2 の単一情報源）。
// ASSUMPTION: `installInto` は「granted に含まれる api_id だけ」を注入する（INV-3）。
//             未承認の API は JS 上に存在しない（undefined）。
// ASSUMPTION: 実際の呼び出しは `invoke` インターセプタ経由にする。権限ゲート・レート制限・
//             実行回数カウント（INV-4）はここでは行わず、[app.muse.runtime.engine.SandboxFactory] が渡す
//             インターセプタが一元的に行う（レジストリは表だけを持つ）。
// ASSUMPTION: `Muse.ctx` は全実行で必ず注入する（承認不要・読み取り専用）。
package app.muse.runtime.core.registry

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.core.Tier
import app.muse.runtime.engine.ExecutionContext

/**
 * Tier 対応の単一情報源（設計書 §3.7 / INV-2）。
 */
interface BridgeRegistry {
    /** api_id 昇順の全 API。 */
    fun all(): List<ApiDescriptor>

    fun find(apiId: String): ApiDescriptor?

    fun tierOf(apiId: String): Tier?

    /**
     * granted に含まれる api_id だけを sandbox に注入する（INV-3）。
     *
     * @param invoke 呼び出しインターセプタ（INV-4 のゲートを実装側で適用する）
     * @return 実際に注入した api_id
     */
    fun installInto(
        sandbox: SandboxBindingTarget,
        granted: Set<String>,
        ctx: ExecutionContext,
        invoke: suspend (ApiDescriptor, List<Any?>) -> Any?,
    ): Set<String>

    /** トリガー種別の擬似権限（`trigger:<TYPE>`）に対応する Tier。 */
    fun triggerTierOf(triggerType: String): Tier?

    /** 設計書 §3 の api_id → Tier の宣言表（[all] と一致することを検証する）。 */
    fun declaredTable(): Map<String, Tier>
}

/**
 * ブリッジ関数の注入先（[app.muse.runtime.engine.SandboxFactory] が実装）。
 */
interface SandboxBindingTarget {
    /**
     * `Muse.<namespace>.<function>` を定義する。
     *
     * @param namespace null なら `Muse.<function>`（設計書 §3.3 の `sleep`）
     * @param isAsync JS 側で Promise を返すか（asyncFunction）
     * @param invoke 呼び出し本体（JS からの生の引数）
     */
    fun defineFunction(
        namespace: String?,
        function: String,
        isAsync: Boolean,
        invoke: suspend (args: List<Any?>) -> Any?,
    )

    /** `Muse.ctx` を読み取り専用で定義する。 */
    fun defineContext(ctx: Map<String, Any?>)
}

/**
 * 標準実装（全 API の集合を 1 箇所で持つ）。
 *
 * 構築時に [ApiIdTable]（設計書 §3 の宣言表）との過不足を検査する（INV-2 の単一情報源）。
 */
class DefaultBridgeRegistry(
    descriptors: List<ApiDescriptor>,
    private val declared: Map<String, Tier> = ApiIdTable.all,
) : BridgeRegistry {

    private val ordered: List<ApiDescriptor> = descriptors.sortedBy { it.apiId }

    private val byId: Map<String, ApiDescriptor> =
        ordered.associateBy { it.apiId }.also { map ->
            check(map.size == ordered.size) { "duplicate apiId in registry" }
        }

    init {
        val actual = byId.mapValues { it.value.tier }
        check(actual == declared) {
            val missing = (declared.keys - actual.keys).sorted()
            val extra = (actual.keys - declared.keys).sorted()
            val tierMismatch = declared.keys.intersect(actual.keys)
                .filter { declared[it] != actual[it] }
                .sorted()
            "registry does not match the declared api_id table: " +
                "missing=$missing extra=$extra tierMismatch=$tierMismatch"
        }
    }

    override fun all(): List<ApiDescriptor> = ordered

    override fun find(apiId: String): ApiDescriptor? = byId[apiId]

    override fun tierOf(apiId: String): Tier? = byId[apiId]?.tier

    override fun declaredTable(): Map<String, Tier> = declared

    override fun installInto(
        sandbox: SandboxBindingTarget,
        granted: Set<String>,
        ctx: ExecutionContext,
        invoke: suspend (ApiDescriptor, List<Any?>) -> Any?,
    ): Set<String> {
        val installed = LinkedHashSet<String>()
        ordered.forEach { descriptor ->
            if (descriptor.apiId !in granted) return@forEach
            val split = splitApiId(descriptor.apiId) ?: return@forEach
            sandbox.defineFunction(split.first, split.second, descriptor.isAsync) { args ->
                invoke(descriptor, args)
            }
            installed += descriptor.apiId
        }
        return installed
    }

    override fun triggerTierOf(triggerType: String): Tier? = ApiIdTable.triggerTiers[triggerType]

    companion object {
        /**
         * `namespace.function` に分割する（`a11y.click` → a11y/click）。
         *
         * 1 セグメント（`sleep`）は `Muse.sleep` として namespace = null で返す。
         */
        fun splitApiId(apiId: String): Pair<String?, String>? {
            if (apiId.isEmpty()) return null
            val index = apiId.indexOf('.')
            if (index < 0) {
                if (!SINGLE_SEGMENT_API_IDS.contains(apiId)) return null
                return null to apiId
            }
            if (index == 0 || index == apiId.lastIndex) return null
            return apiId.substring(0, index) to apiId.substring(index + 1)
        }

        /** 設計書 §3.3 で 1 セグメント表記の api_id。 */
        val SINGLE_SEGMENT_API_IDS: Set<String> = setOf("sleep")
    }
}
