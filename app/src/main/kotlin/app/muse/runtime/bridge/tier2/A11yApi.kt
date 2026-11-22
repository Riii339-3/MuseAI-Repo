// ASSUMPTION: 設計書 §3.5 の a11y.* を実装する。AccessibilityService への委譲境界を [A11yBridge] に固定し、
//             P5 の MuseAccessibilityService / A11yNodeSerializer が実装する。
// ASSUMPTION: INV-9: denylist パッケージ・自パッケージ・password ノードの除外は
//             サービス側（P5）と二重に行う。この層では
//             (1) サービスが未接続なら E_UNAVAILABLE
//             (2) denylist のパッケージが前面なら E_PERMISSION_DENIED
//             を必須の入口チェックとして行い、ノードのマスキングはサービスに委ねる。
// ASSUMPTION: `password=true` ノードの text==null 化は [NodeView] の契約として明示し、
//             ブリッジ層でも text を null に落とす（防御の二重化）。
// ASSUMPTION: nodeId の有効期限 30 秒はサービス側が管理する。
// ASSUMPTION: 座標系は WindowManager の currentWindowMetrics に基づく画面座標。
package app.muse.runtime.bridge.tier2

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.RateLimit
import app.muse.runtime.core.Tier

/**
 * a11y ノードのビュー（設計書 §3.5 の Node 形式）。
 *
 * @property password true のとき [text] は必ず null（サービス側で除去済み）
 */
data class NodeView(
    val nodeId: String,
    val text: String?,
    val desc: String?,
    val viewId: String?,
    val className: String?,
    val bounds: List<Int>,
    val clickable: Boolean,
    val editable: Boolean,
    val focused: Boolean,
    val checked: Boolean,
    val password: Boolean,
) {
    init {
        require(bounds.size == 4) { "bounds must be [l, t, r, b]" }
        require(!password || text == null) { "password nodes must not expose text" }
    }

    /** JS へ渡す Map。 */
    fun toJs(): Map<String, Any?> = mapOf(
        "nodeId" to nodeId,
        "text" to text,
        "desc" to desc,
        "viewId" to viewId,
        "className" to className,
        "bounds" to bounds,
        "clickable" to clickable,
        "editable" to editable,
        "focused" to focused,
        "checked" to checked,
        "password" to password,
    )
}

/** 画面読取の結果。 */
data class ScreenSnapshot(
    val packageName: String,
    val nodes: List<NodeView>,
    val truncated: Boolean,
)

/** セレクタ（a11y.findNodes / click / typeText）。 */
data class NodeSelector(
    val text: String? = null,
    val textContains: String? = null,
    val viewId: String? = null,
    val desc: String? = null,
    val className: String? = null,
) {
    val isEmpty: Boolean
        get() = text == null && textContains == null && viewId == null && desc == null && className == null
}

/**
 * AccessibilityService との委譲境界（P5 が実装）。
 */
interface A11yBridge {
    /** サービスが接続済みか。 */
    fun isConnected(): Boolean

    /** 前面パッケージ（不明なら null）。 */
    suspend fun currentPackage(): String?

    /** サービスが操作を拒否すべき状態か（自パッケージ・denylist・ロック画面）。 */
    fun isBlockedContext(): Boolean

    suspend fun readScreen(maxNodes: Int, visibleOnly: Boolean): ScreenSnapshot

    suspend fun findNodes(selector: NodeSelector, max: Int, visibleOnly: Boolean): List<NodeView>

    suspend fun click(selector: NodeSelector?, nodeId: String?): Boolean

    suspend fun tap(x: Int, y: Int, durationMs: Int): Boolean

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean

    suspend fun typeText(selector: NodeSelector?, nodeId: String?, text: String): Boolean

    suspend fun globalAction(action: String): Boolean

    /** 画面の幅・高さ（座標検証用）。 */
    fun screenSize(): Pair<Int, Int>
}

/**
 * a11y.* （設計書 §3.5、Tier 2）。
 */
object A11yApi {

    private const val DEFAULT_MAX_NODES = 300
    private const val MAX_NODES = 1000
    private const val MAX_FIND = 200
    private const val MAX_TEXT_INPUT = 1000

    fun descriptors(bridge: A11yBridge): List<ApiDescriptor> = listOf(
        ApiDescriptor(
            apiId = "a11y.isConnected",
            tier = Tier.CRITICAL,
            isAsync = false,
            argSchema = ArgSchema(),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { _, _ -> bridge.isConnected() },
        ),
        ApiDescriptor(
            apiId = "a11y.currentPackage",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { _, _ -> requireConnected(bridge); bridge.currentPackage() },
        ),
        ApiDescriptor(
            apiId = "a11y.readScreen",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(listOf(ArgSpec("options", ArgType.OBJECT, required = false))),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { _, args ->
                requireConnected(bridge)
                val options = JsArgs.Reader(args).objectMap(0, "options", required = false).orEmpty()
                val maxNodes = when (val raw = options["maxNodes"]) {
                    null -> DEFAULT_MAX_NODES
                    else -> JsArgs.toIntOrNull(raw)?.also {
                        if (it <= 0 || it > MAX_NODES) throw MuseError.invalidArg("maxNodes must be 1..$MAX_NODES")
                    } ?: throw MuseError.invalidArg("maxNodes must be an integer")
                }
                val visibleOnly = when (val raw = options["visibleOnly"]) {
                    null -> true
                    is Boolean -> raw
                    else -> throw MuseError.invalidArg("visibleOnly must be a boolean")
                }
                val snapshot = bridge.readScreen(maxNodes, visibleOnly)
                mapOf(
                    "package" to snapshot.packageName,
                    "nodes" to snapshot.nodes.map { it.toJs() },
                    "truncated" to snapshot.truncated,
                )
            },
        ),
        ApiDescriptor(
            apiId = "a11y.findNodes",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(
                listOf(
                    ArgSpec("selector", ArgType.OBJECT),
                    ArgSpec("options", ArgType.OBJECT, required = false),
                ),
            ),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { _, args ->
                requireConnected(bridge)
                val reader = JsArgs.Reader(args)
                val selector = parseSelector(reader.objectMap(0, "selector") ?: throw MuseError.invalidArg("selector is required"))
                val options = reader.objectMap(1, "options", required = false).orEmpty()
                val max = when (val raw = options["max"]) {
                    null -> MAX_FIND
                    else -> JsArgs.toIntOrNull(raw)?.also {
                        if (it <= 0 || it > MAX_FIND) throw MuseError.invalidArg("max must be 1..$MAX_FIND")
                    } ?: throw MuseError.invalidArg("max must be an integer")
                }
                val visibleOnly = when (val raw = options["visibleOnly"]) {
                    null -> true
                    is Boolean -> raw
                    else -> throw MuseError.invalidArg("visibleOnly must be a boolean")
                }
                bridge.findNodes(selector, max, visibleOnly).map { it.toJs() }
            },
        ),
        ApiDescriptor(
            apiId = "a11y.click",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(listOf(ArgSpec("target", ArgType.OBJECT))
            ),
            rateLimit = RateLimit.perSecond(5),
            androidPermissions = emptySet(),
            handler = { _, args ->
                requireConnected(bridge)
                val target = parseTarget(args.firstOrNull())
                bridge.click(target.selector, target.nodeId)
            },
        ),
        ApiDescriptor(
            apiId = "a11y.tap",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(
                listOf(
                    ArgSpec("x", ArgType.INT),
                    ArgSpec("y", ArgType.INT),
                    ArgSpec("durationMs", ArgType.INT, required = false, range = 0L..1000L),
                ),
            ),
            rateLimit = RateLimit.perSecond(5),
            androidPermissions = emptySet(),
            handler = { _, args ->
                requireConnected(bridge)
                val reader = JsArgs.Reader(args)
                val x = reader.int(0, "x") ?: 0
                val y = reader.int(1, "y") ?: 0
                val duration = reader.int(2, "durationMs", required = false, range = 0..1000) ?: 50
                val (w, h) = bridge.screenSize()
                if (x < 0 || y < 0 || x >= w || y >= h) throw MuseError.invalidArg("coordinates are out of screen")
                bridge.tap(x, y, duration)
            },
        ),
        ApiDescriptor(
            apiId = "a11y.swipe",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(
                listOf(
                    ArgSpec("x1", ArgType.INT),
                    ArgSpec("y1", ArgType.INT),
                    ArgSpec("x2", ArgType.INT),
                    ArgSpec("y2", ArgType.INT),
                    ArgSpec("durationMs", ArgType.INT, required = false, range = 0L..3000L),
                ),
            ),
            rateLimit = RateLimit.perSecond(5),
            androidPermissions = emptySet(),
            handler = { _, args ->
                requireConnected(bridge)
                val reader = JsArgs.Reader(args)
                val x1 = reader.int(0, "x1") ?: 0
                val y1 = reader.int(1, "y1") ?: 0
                val x2 = reader.int(2, "x2") ?: 0
                val y2 = reader.int(3, "y2") ?: 0
                val duration = reader.int(4, "durationMs", required = false, range = 0..3000) ?: 300
                val (w, h) = bridge.screenSize()
                if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0 || x1 >= w || x2 >= w || y1 >= h || y2 >= h) {
                    throw MuseError.invalidArg("coordinates are out of screen")
                }
                bridge.swipe(x1, y1, x2, y2, duration)
            },
        ),
        ApiDescriptor(
            apiId = "a11y.typeText",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(
                listOf(
                    ArgSpec("target", ArgType.OBJECT),
                    ArgSpec("text", ArgType.STRING, maxChars = MAX_TEXT_INPUT),
                ),
            ),
            rateLimit = RateLimit.perSecond(5),
            androidPermissions = emptySet(),
            handler = { _, args ->
                requireConnected(bridge)
                val reader = JsArgs.Reader(args)
                val target = parseTarget(reader.raw(0))
                val text = reader.string(1, "text", maxChars = MAX_TEXT_INPUT) ?: ""
                bridge.typeText(target.selector, target.nodeId, text)
            },
        ),
        ApiDescriptor(
            apiId = "a11y.globalAction",
            tier = Tier.CRITICAL,
            isAsync = true,
            argSchema = ArgSchema(listOf(ArgSpec("action", ArgType.STRING))),
            rateLimit = RateLimit.perSecond(5),
            androidPermissions = emptySet(),
            handler = { _, args ->
                requireConnected(bridge)
                val action = JsArgs.Reader(args).string(0, "action") ?: ""
                if (action !in GLOBAL_ACTIONS) throw MuseError.invalidArg("unknown global action")
                bridge.globalAction(action)
            },
        ),
    )

    /** 提供する globalAction（電源ダイアログ・ロック画面は提供しない: 設計書 §3.5）。 */
    val GLOBAL_ACTIONS = setOf("back", "home", "recents", "notifications", "quickSettings")

    private fun requireConnected(bridge: A11yBridge) {
        if (!bridge.isConnected()) throw MuseError.unavailable("accessibility service is not connected")
        // INV-9: 自パッケージ・denylist・ロック画面が前面なら読取・操作とも拒否
        if (bridge.isBlockedContext()) throw MuseError.permissionDenied("foreground context is protected")
    }

    private fun parseSelector(map: Map<String, Any?>): NodeSelector {
        fun str(key: String, max: Int): String? = when (val raw = map[key]) {
            null -> null
            is String -> {
                if (raw.length > max) throw MuseError.invalidArg("$key is too long")
                raw
            }
            else -> throw MuseError.invalidArg("$key must be a string")
        }
        val selector = NodeSelector(
            text = str("text", 256),
            textContains = str("textContains", 256),
            viewId = str("viewId", 256),
            desc = str("desc", 256),
            className = str("className", 256),
        )
        if (selector.isEmpty) throw MuseError.invalidArg("selector is empty")
        return selector
    }

    private class Target(val nodeId: String?, val selector: NodeSelector?)

    /** `a11y.click(target)` は nodeId（文字列）または selector（オブジェクト）を受け付ける。 */
    private fun parseTarget(raw: Any?): Target = when (raw) {
        null -> throw MuseError.invalidArg("target is required")
        is String -> {
            if (raw.isEmpty() || raw.length > 128) throw MuseError.invalidArg("invalid nodeId")
            Target(nodeId = raw, selector = null)
        }
        is Map<*, *> -> {
            @Suppress("UNCHECKED_CAST")
            val map = raw as Map<String, Any?>
            Target(nodeId = null, selector = parseSelector(map))
        }
        else -> throw MuseError.invalidArg("target must be a nodeId or selector")
    }
}
