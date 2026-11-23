// ASSUMPTION: 設計書 §4.4-2「不可視文字や制御文字は可視化表示」を固定する。
//             ゼロ幅文字・双方向制御文字・NUL が「見える」ことが承認判断の前提。
package app.muse.runtime.ui

import app.muse.runtime.ui.component.visualizeInvisible
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InvisibleCharacterTest {

    @Test
    fun `通常の行はそのまま`() {
        assertEquals("Muse.log.info('hi')", visualizeInvisible("Muse.log.info('hi')"))
    }

    @Test
    fun `ゼロ幅スペースは可視化される`() {
        val out = visualizeInvisible("abc\u200Bdef")
        assertTrue(out, out.contains("U+200B"))
    }

    @Test
    fun `双方向制御文字は可視化される`() {
        assertTrue(visualizeInvisible("a\u202Eb").contains("U+202E"))
    }

    @Test
    fun `NUL は可視化される`() {
        assertTrue(visualizeInvisible("a\u0000b").contains("U+0000"))
    }

    @Test
    fun `タブは矢印で可視化される`() {
        assertEquals("a→   b", visualizeInvisible("a\tb"))
    }

    @Test
    fun `可視化結果は元の不可視文字を含まない`() {
        assertFalse(visualizeInvisible("a\u200Db").contains('\u200D'))
    }

    @Test
    fun `日本語はそのまま`() {
        assertEquals("朝の天気", visualizeInvisible("朝の天気"))
    }
}
