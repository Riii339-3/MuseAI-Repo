// ASSUMPTION: 設計書 §3.5 の Node 形式（nodeId, text, desc, viewId, className, bounds, clickable,
//             editable, focused, checked, password）へ AccessibilityNodeInfo を変換する。
// ASSUMPTION: INV-9 のマスキングはこのクラスで必ず行う（単一情報源）:
//             - password=true のノードは text / desc / viewId を null にする（contentDescription にも
//               入力内容が入り得るため）。
//             - editable=true かつ password=true のノードはさらに text を必ず null（上と同義）。
//             - 画面外（bounds が空）は visibleOnly の場合に除外する。
// ASSUMPTION: nodeId は「読取起点から 30 秒だけ有効な不透明 ID」とし、[NodeIdRegistry] が
//             ノードの同一性（AccessibilityNodeInfo の再取得）と有効期限を管理する。
//             生のノード参照を JS に渡さない（QuickJS に Android オブジェクトを渡さない）。
// ASSUMPTION: 木の走査は幅優先・上限 [MAX_NODES_HARD_LIMIT] で打ち切る（暴走・OOM 防止）。
//             打ち切った場合は ScreenSnapshot.truncated = true。
// ASSUMPTION: viewIdResourceName はユーザー入力（パスワード）ではなくリソース ID なので
//             password ノードでも null にする（保存則の一貫性と、id からの推測を避ける）。
// INV-8: 画面テキストをログ・例外メッセージに出さない。
package app.muse.runtime.platform.a11y

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import app.muse.runtime.bridge.tier2.NodeSelector
import app.muse.runtime.bridge.tier2.NodeView
import app.muse.runtime.bridge.tier2.ScreenSnapshot
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * ノード ID の発行と有効期限（設計書 §3.5: 30 秒）。
 */
class NodeIdRegistry(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
) {

    private data class Entry(val node: AccessibilityNodeInfo, val expiresAt: Long)

    private val counter = AtomicLong(0)
    private val entries = ConcurrentHashMap<String, Entry>()

    /** ノードを登録して ID を返す。 */
    fun register(node: AccessibilityNodeInfo): String {
        val id = "n" + counter.incrementAndGet().toString(36)
        entries[id] = Entry(node, clock() + ttlMillis)
        return id
    }

    /** 有効期限内ならノードを返す（期限切れは削除して null）。 */
    fun resolve(id: String): AccessibilityNodeInfo? {
        val entry = entries[id] ?: return null
        if (clock() >= entry.expiresAt) {
            entries.remove(id)
            return null
        }
        return entry.node
    }

    /** 期限切れを掃除する（サービスが読取のたびに呼ぶ）。 */
    fun prune() {
        val now = clock()
        entries.entries.removeIf { it.value.expiresAt <= now }
    }

    fun clear() {
        entries.clear()
    }

    fun size(): Int = entries.size

    companion object {
        const val DEFAULT_TTL_MILLIS = 30_000L
    }
}

/**
 * AccessibilityNodeInfo ↔ NodeView の変換（設計書 §3.5 / INV-9）。
 */
object A11yNodeSerializer {

    /** 1 回の読取の上限（設計書 §3.5: maxNodes 上限 1000）。 */
    const val MAX_NODES_HARD_LIMIT = 1000

    /** 既定の読取数（設計書 §3.5: 既定 300）。 */
    const val DEFAULT_MAX_NODES = 300

    /** 1 テキストの上限（JS へ渡す前の切り詰め）。 */
    const val MAX_TEXT_CHARS = 512

    /**
     * 1 ノードを変換する。
     *
     * @param nodeId [NodeIdRegistry] が発行した ID
     */
    fun toView(node: AccessibilityNodeInfo, nodeId: String): NodeView {
        val password = node.isPassword
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        return NodeView(
            nodeId = nodeId,
            text = if (password) null else node.text?.toString()?.take(MAX_TEXT_CHARS),
            desc = if (password) null else node.contentDescription?.toString()?.take(MAX_TEXT_CHARS),
            // ASSUMPTION: 設計書 §3.5 は text の除去のみを明示するが、viewId からの推測も避けるため
            //             password ノードでは viewId も null にする（保守的・INV-9）。
            viewId = if (password) null else node.viewIdResourceName,
            className = node.className?.toString()?.take(MAX_TEXT_CHARS),
            bounds = listOf(bounds.left, bounds.top, bounds.right, bounds.bottom),
            clickable = node.isClickable,
            editable = node.isEditable,
            focused = node.isFocused,
            checked = node.isChecked,
            password = password,
        )
    }

    /**
     * 画面全体を読む（設計書 §3.5 a11y.readScreen）。
     */
    fun readScreen(
        root: AccessibilityNodeInfo?,
        packageName: String?,
        maxNodes: Int,
        visibleOnly: Boolean,
        ids: NodeIdRegistry,
    ): ScreenSnapshot {
        if (root == null) throw IllegalStateException("root node is unavailable")
        val limit = maxNodes.coerceIn(1, MAX_NODES_HARD_LIMIT)
        val nodes = mutableListOf<NodeView>()
        var truncated = false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty()) {
            if (nodes.size >= limit || visited >= MAX_NODES_HARD_LIMIT) {
                truncated = true
                break
            }
            val node = queue.removeFirst()
            visited++
            val visible = node.isVisibleToUser
            if (!visibleOnly || visible) {
                nodes += toView(node, ids.register(node))
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { queue.add(it) }
            }
        }
        return ScreenSnapshot(packageName = packageName ?: "", nodes = nodes, truncated = truncated)
    }

    /**
     * セレクタに一致するノードを最大 [max] 件返す（設計書 §3.5 a11y.findNodes）。
     */
    fun findNodes(
        root: AccessibilityNodeInfo?,
        selector: NodeSelector,
        max: Int,
        visibleOnly: Boolean,
        ids: NodeIdRegistry,
    ): List<NodeView> {
        if (root == null) return emptyList()
        val limit = max.coerceIn(1, MAX_NODES_HARD_LIMIT)
        val found = mutableListOf<NodeView>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty()) {
            if (found.size >= limit || visited >= MAX_NODES_HARD_LIMIT) break
            val node = queue.removeFirst()
            visited++
            if (!visibleOnly || node.isVisibleToUser) {
                if (matches(node, selector)) {
                    found += toView(node, ids.register(node))
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { queue.add(it) }
            }
        }
        return found
    }

    /**
     * セレクタに一致する最初のノードを返す（クリック・入力の対象解決用）。
     *
     * nodeId を発行しない（この経路では JS に ID を返さないため）。
     */
    fun findFirstNode(root: AccessibilityNodeInfo?, selector: NodeSelector): AccessibilityNodeInfo? {
        if (root == null) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty()) {
            if (visited >= MAX_NODES_HARD_LIMIT) return null
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser && matches(node, selector)) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { queue.add(it) }
            }
        }
        return null
    }

    /** セレクタ一致（INV-9: password ノードの text は一致判定にも使わない）。 */
    fun matches(node: AccessibilityNodeInfo, selector: NodeSelector): Boolean {
        if (node.isPassword) {
            // password ノードは text/desc での特定を許可しない（内容の推測を防ぐ）。
            // className / viewId（非 password 時のみ公開）での一致だけを認める。
            return false
        }
        val text = node.text?.toString()
        val desc = node.contentDescription?.toString()
        val viewId = node.viewIdResourceName
        val className = node.className?.toString()
        return when {
            selector.text != null -> text == selector.text
            selector.textContains != null -> text?.contains(selector.textContains) == true
            selector.viewId != null -> viewId == selector.viewId
            selector.desc != null -> desc == selector.desc
            selector.className != null -> className == selector.className
            else -> false
        }
    }

    /**
     * password フィールドへの入力を拒否する（設計書 §3.5 a11y.typeText）。
     */
    fun canTypeInto(node: AccessibilityNodeInfo?): Boolean = node != null && !node.isPassword
}
