// ASSUMPTION: 設計書 §3.5 / §4.4「承認自動化の阻止」を実装する。
//             - 自パッケージ・denylist（設定アプリのアクセシビリティ/デバイス管理、パッケージ
//               インストーラ、権限コントローラ、ストア、ユーザー指定の金融・決済）が前面の間は
//               イベント・ノード読取・ジェスチャをすべて拒否する（INV-9）。
//             - ロック画面（KeyguardManager.isKeyguardLocked）とシステムの認証ダイアログ
//               （isKeyguardLocked 中は全拒否）も拒否対象。
//             - password ノードは text/desc/viewId を出さない。typeText は password ノードに拒否。
// ASSUMPTION: サービスは常駐するが、読取・操作はスクリプト実行時のみ。イベントは
//             APP_FOREGROUND トリガー用に「前面パッケージの変化」だけを EventBus に流す
//             （画面内容は流さない）。前面パッケージの履歴はメモリ上にのみ保持し、保存しない。
// ASSUMPTION: `canRetrieveWindowContent` / `canPerformGestures` は accessibility_service_config.xml で
//             有効化する。ここでは実行時の前提チェック（[isConnected] / [isBlockedContext]）を提供する。
// ASSUMPTION: ジェスチャは [dispatchGesture] を await するため suspend で包む。
//             連続操作の競合を避けるため Mutex で直列化する。
// ASSUMPTION: `MuseAccessibilityService.instance` はプロセス内シングルトン（AppContainer が参照）。
//             P6 で AppContainer へ注入する。ここでは [A11yBridge] の実装として公開する。
// INV-8: 画面テキスト・入力内容をログに出さない。例外メッセージも固定文言のみ。
// INV-9: denylist・自パッケージ・password ノードを必ず除外する。
package app.muse.runtime.platform.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.muse.runtime.bridge.tier1.PackageDenylist
import app.muse.runtime.bridge.tier2.A11yBridge
import app.muse.runtime.bridge.tier2.NodeSelector
import app.muse.runtime.bridge.tier2.NodeView
import app.muse.runtime.bridge.tier2.ScreenSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

/**
 * Accessibility による画面操作（設計書 §3.5、Tier 2）。
 */
class MuseAccessibilityService : AccessibilityService() {

    private val ids = NodeIdRegistry()

    /** ジェスチャの直列化（画面操作の競合防止: 設計書 §3.1 の Tier 2 直列化と対）。 */
    private val gestureLock = Mutex()

    private val foregroundPackage = AtomicReference<String?>(null)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "accessibility service connected")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        ids.clear()
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        ids.clear()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            -> {
                val pkg = event.packageName?.toString() ?: return
                val previous = foregroundPackage.getAndSet(pkg)
                if (previous != pkg) {
                    // 前面パッケージの変化だけを通知する（画面内容は流さない）
                    val listener = foregroundListener.get() ?: return
                    listener(pkg)
                }
            }
            else -> Unit
        }
    }

    override fun onInterrupt() {
        // 割り込み時はジェスチャを中止する（OS 側でキャンセルされる）
    }

    /** A11yBridge 実装（AppContainer から取得する）。 */
    fun bridge(): A11yBridge = ServiceBridge(this)

    /** APP_FOREGROUND 用のリスナ（P6 が設定する）。 */
    fun setForegroundListener(listener: ((String) -> Unit)?) {
        foregroundListener.set(listener)
    }

    /** 現在の前面パッケージ。 */
    fun currentForegroundPackage(): String? = foregroundPackage.get()

    /** 画面の幅・高さ（座標検証用: 設計書 §3.5）。 */
    fun screenDimensions(): Pair<Int, Int> = try {
        val metrics = resources.displayMetrics
        metrics.widthPixels to metrics.heightPixels
    } catch (e: Throwable) {
        0 to 0
    }

    private fun rootNode(): AccessibilityNodeInfo? = try {
        rootInActiveWindow
    } catch (e: Throwable) {
        null
    }

    /**
     * A11yBridge の実装。サービス本体を public にせず、必要な操作だけを公開する。
     */
    private class ServiceBridge(private val service: MuseAccessibilityService) : A11yBridge {

        override fun isConnected(): Boolean = instance === service

        override suspend fun currentPackage(): String? = service.rootNode()?.packageName?.toString()
            ?: service.foregroundPackage.get()

        override fun isBlockedContext(): Boolean {
            if (service.isSelfForeground()) return true
            if (service.isKeyguardLocked()) return true
            val pkg = service.rootNode()?.packageName?.toString() ?: service.foregroundPackage.get() ?: return false
            return DENYLIST_REF.get()?.isDenied(pkg) ?: isDeniedByDefault(pkg)
        }

        override suspend fun readScreen(maxNodes: Int, visibleOnly: Boolean): ScreenSnapshot {
            val root = service.rootNode() ?: error("root unavailable")
            service.ids.prune()
            return A11yNodeSerializer.readScreen(
                root = root,
                packageName = root.packageName?.toString(),
                maxNodes = maxNodes,
                visibleOnly = visibleOnly,
                ids = service.ids,
            )
        }

        override suspend fun findNodes(selector: NodeSelector, max: Int, visibleOnly: Boolean): List<NodeView> {
            val root = service.rootNode() ?: return emptyList()
            service.ids.prune()
            return A11yNodeSerializer.findNodes(root, selector, max, visibleOnly, service.ids)
        }

        override suspend fun click(selector: NodeSelector?, nodeId: String?): Boolean {
            val target = resolveTarget(selector, nodeId) ?: return false
            return service.gestureLock.withLock {
                val action = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (!action) {
                    // フォールバック: ノード中心へのタップ（clickable でない親を持つノード向け）
                    tapCenter(target)
                } else {
                    true
                }
            }
        }

        override suspend fun tap(x: Int, y: Int, durationMs: Int): Boolean {
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            return dispatch(path, 0L, durationMs.toLong().coerceIn(1L, 1_000L))
        }

        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
            val path = Path().apply {
                moveTo(x1.toFloat(), y1.toFloat())
                lineTo(x2.toFloat(), y2.toFloat())
            }
            return dispatch(path, 0L, durationMs.toLong().coerceIn(1L, 3_000L))
        }

        override suspend fun typeText(selector: NodeSelector?, nodeId: String?, text: String): Boolean {
            val target = resolveTarget(selector, nodeId) ?: return false
            if (!A11yNodeSerializer.canTypeInto(target)) return false
            val args = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }

        override suspend fun globalAction(action: String): Boolean {
            val id = when (action) {
                "back" -> GLOBAL_ACTION_BACK
                "home" -> GLOBAL_ACTION_HOME
                "recents" -> GLOBAL_ACTION_RECENTS
                "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
                "quickSettings" -> GLOBAL_ACTION_QUICK_SETTINGS
                else -> return false
            }
            return service.performGlobalAction(id)
        }

        override fun screenSize(): Pair<Int, Int> {
            val metrics = service.resources.displayMetrics
            return metrics.widthPixels to metrics.heightPixels
        }

        /** nodeId か selector からノードを解決する。 */
        private fun resolveTarget(selector: NodeSelector?, nodeId: String?): AccessibilityNodeInfo? {
            if (nodeId != null) return service.ids.resolve(nodeId)
            if (selector == null) return null
            val root = service.rootNode() ?: return null
            return A11yNodeSerializer.findFirstNode(root, selector)
        }

        private suspend fun tapCenter(node: AccessibilityNodeInfo): Boolean {
            val rect = android.graphics.Rect().also { node.getBoundsInScreen(it) }
            if (rect.isEmpty) return false
            val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
            return dispatch(path, 0L, 50L)
        }

        private suspend fun dispatch(path: Path, startTime: Long, duration: Long): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
            return service.gestureLock.withLock {
                val deferred = CompletableDeferred<Boolean>()
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, startTime, duration))
                    .build()
                val dispatched = service.dispatchGesture(
                    gesture,
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            deferred.complete(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            deferred.complete(false)
                        }
                    },
                    null,
                )
                if (!dispatched) return@withLock false
                withTimeoutOrNull(GESTURE_TIMEOUT_MILLIS) { deferred.await() } ?: false
            }
        }
    }

    private fun isSelfForeground(): Boolean = foregroundPackage.get() == packageName

    private fun isKeyguardLocked(): Boolean = try {
        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    } catch (e: Throwable) {
        // 判定不能は「ブロック」側に倒す（fail-closed）
        true
    }

    companion object {
        private const val TAG = "MuseA11y"
        private const val GESTURE_TIMEOUT_MILLIS = 5_000L

        @Volatile
        var instance: MuseAccessibilityService? = null
            private set

        /** 前面パッケージのリスナ（APP_FOREGROUND トリガー用）。 */
        private val foregroundListener = AtomicReference<((String) -> Unit)?>(null)

        /** denylist（P6 の AppContainer が設定する。未設定なら既定表）。 */
        val DENYLIST_REF = AtomicReference<PackageDenylist?>(null)

        /** サービスが接続済みか（同期ブリッジから参照）。 */
        fun isRunning(): Boolean = instance != null

        /** テスト用: 既定表のスナップショット（実装と同一の集合を返す）。 */
        fun defaultDenySet(): Set<String> = DEFAULT_DENY + "app.muse.runtime"

        /** 既定の denylist（ユーザー設定が無い場合）。 */
        fun isDeniedByDefault(pkg: String): Boolean {
            val lower = pkg.lowercase()
            return lower == "app.muse.runtime" || lower in DEFAULT_DENY
        }

        /** 設定・認証・インストーラ・ストア・ロック画面系。 */
        private val DEFAULT_DENY = setOf(
            "com.android.settings",
            "com.android.settings.intelligence",
            "com.google.android.settings",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.vending",
            "com.android.systemui",
            "com.google.android.gms",
            "com.android.credentialmanager",
        )
    }
}

/** サービス起動用の Intent（P6 / BootReceiver から使う）。 */
object A11yServiceStarter {
    /** アクセシビリティ設定画面の Intent（初回セットアップの案内: 設計書 §1.5）。 */
    fun settingsIntent(context: Context): android.content.Intent =
        android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
}
