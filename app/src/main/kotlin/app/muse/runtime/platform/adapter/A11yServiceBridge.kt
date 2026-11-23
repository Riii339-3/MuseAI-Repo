// ASSUMPTION: 設計書 §3.5 の a11y.* は「サービスが接続されているときだけ」動く。
//             ブリッジ自体はプロセス生存中ずっと同じインスタンスを注入し（INV-3 の安定性）、
//             呼び出しのたびに [MuseAccessibilityService.instance] を引き直す。
//             未接続なら isConnected()=false / 各操作は失敗を返す（A11yApi が E_UNAVAILABLE に落とす）。
// ASSUMPTION: 実行中にサービスが切断された場合は、その実行の操作だけが失敗する
//             （承認・状態には影響しない）。
// INV-9: denylist・自パッケージ・password ノードの除外は実サービスの実装（P5）が担う。
// INV-8: 画面テキストをログに出さない。
package app.muse.runtime.platform.adapter

import app.muse.runtime.bridge.tier2.A11yBridge
import app.muse.runtime.bridge.tier2.NodeSelector
import app.muse.runtime.bridge.tier2.NodeView
import app.muse.runtime.bridge.tier2.ScreenSnapshot
import app.muse.runtime.platform.a11y.MuseAccessibilityService

/**
 * サービス接続を遅延解決する [A11yBridge]（設計書 §3.5）。
 *
 * @param serviceProvider 現在のサービス実体（未接続は null）
 */
class A11yServiceBridge(
    private val serviceProvider: () -> MuseAccessibilityService?,
) : A11yBridge {

    private fun delegate(): A11yBridge? = serviceProvider()?.bridge()

    override fun isConnected(): Boolean = delegate()?.isConnected() == true

    override suspend fun currentPackage(): String? = delegate()?.currentPackage()

    override fun isBlockedContext(): Boolean = delegate()?.isBlockedContext() ?: true

    override suspend fun readScreen(maxNodes: Int, visibleOnly: Boolean): ScreenSnapshot =
        requireDelegate().readScreen(maxNodes, visibleOnly)

    override suspend fun findNodes(
        selector: NodeSelector,
        max: Int,
        visibleOnly: Boolean,
    ): List<NodeView> = requireDelegate().findNodes(selector, max, visibleOnly)

    override suspend fun click(selector: NodeSelector?, nodeId: String?): Boolean =
        requireDelegate().click(selector, nodeId)

    override suspend fun tap(x: Int, y: Int, durationMs: Int): Boolean =
        requireDelegate().tap(x, y, durationMs)

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean =
        requireDelegate().swipe(x1, y1, x2, y2, durationMs)

    override suspend fun typeText(selector: NodeSelector?, nodeId: String?, text: String): Boolean =
        requireDelegate().typeText(selector, nodeId, text)

    override suspend fun globalAction(action: String): Boolean = requireDelegate().globalAction(action)

    override fun screenSize(): Pair<Int, Int> = serviceProvider()?.screenDimensions() ?: (0 to 0)

    private fun requireDelegate(): A11yBridge =
        delegate() ?: throw app.muse.runtime.bridge.MuseError.unavailable("accessibility service is not connected")

    private companion object {
        // INV-8: 画面内容をログに出さない
    }
}
