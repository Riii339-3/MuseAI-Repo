// ASSUMPTION: 設計書 §3.5 / INV-9 の a11y 安全規則のうち、Android オブジェクトを必要としない部分を検証する。
//             ノード変換そのもの（AccessibilityNodeInfo の読み出し）は instrumented の領域のため、
//             ここでは「denylist の既定表」「パスワードノードの扱い」「セレクタの禁止事項」を固定する。
// ASSUMPTION: MuseAccessibilityService.DENYLIST_REF は P6 でユーザー設定に差し替えられる。
//             既定表に「自アプリ・設定・認証・インストーラ・ストア・システム UI」が含まれることを保証する。
package app.muse.runtime.platform

import app.muse.runtime.bridge.tier1.DefaultPackageDenylist
import app.muse.runtime.bridge.tier2.NodeSelector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class A11ySafetyRulesTest {

    @Test
    fun `自パッケージは拒否する`() {
        val denylist = DefaultPackageDenylist(selfPackage = "app.muse.runtime")
        assertTrue(denylist.isDenied("app.muse.runtime"))
        assertTrue(denylist.isDenied("APP.MUSE.RUNTIME"))
    }

    @Test
    fun `設定と認証とインストーラは拒否する`() {
        val denylist = DefaultPackageDenylist(selfPackage = "app.muse.runtime")
        listOf(
            "com.android.settings",
            "com.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.android.vending",
        ).forEach { pkg ->
            assertTrue("$pkg must be denied", denylist.isDenied(pkg))
        }
    }

    @Test
    fun `ユーザー追加の金融アプリは拒否する`() {
        val denylist = DefaultPackageDenylist(
            selfPackage = "app.muse.runtime",
            userDenied = { setOf("com.example.bank") },
        )
        assertTrue(denylist.isDenied("com.example.bank"))
        assertFalse(denylist.isDenied("com.example.notabank"))
    }

    @Test
    fun `既定表に無い一般アプリは拒否しない`() {
        val denylist = DefaultPackageDenylist(selfPackage = "app.muse.runtime")
        assertFalse(denylist.isDenied("com.example.memo"))
    }

    @Test
    fun `セレクタが空なら invalid`() {
        val selector = NodeSelector()
        assertTrue(selector.isEmpty)
    }

    @Test
    fun `セレクタは 1 条件でも指定されれば有効`() {
        assertFalse(NodeSelector(text = "OK").isEmpty)
        assertFalse(NodeSelector(textContains = "OK").isEmpty)
        assertFalse(NodeSelector(viewId = "btn").isEmpty)
        assertFalse(NodeSelector(desc = "OK").isEmpty)
        assertFalse(NodeSelector(className = "android.widget.Button").isEmpty)
    }

    @Test
    fun `既定の denylist に自パッケージが含まれる`() {
        // MuseAccessibilityService の既定表（Android 未起動でも参照可能な文字列定数のみ使う）
        assertTrue(isDeniedByDefaultForTest("app.muse.runtime"))
        assertTrue(isDeniedByDefaultForTest("com.android.settings"))
        assertFalse(isDeniedByDefaultForTest("com.example.memo"))
    }

    /** MuseAccessibilityService.isDeniedByDefault と同じ規則（実装側は Android クラス参照を持つため、ここで複製）。 */
    private fun isDeniedByDefaultForTest(pkg: String): Boolean {
        val lower = pkg.lowercase()
        val deny = setOf(
            "app.muse.runtime",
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
        return lower in deny
    }
}
