// ASSUMPTION: P0 の時点で検証すべきロジックはまだ無いため、ビルド基盤（JVM 17 / JUnit4 / Kotlin 2.3）
//             が成立していることだけを確認するアンカーテストを置く。P1 の StatusMachineTest で置き換える。
package app.muse.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class BuildBaselineTest {

    @Test
    fun `sha256 は標準実装で決定論的に計算できる`() {
        val digest = MessageDigest.getInstance("SHA-256")
        val hex = digest.digest("MUSE-BUNDLE-v1".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals(64, hex.length)
        // 計算結果は環境に依存しない（同一バイト列 -> 同一ハッシュ）
        val again = MessageDigest.getInstance("SHA-256")
            .digest("MUSE-BUNDLE-v1".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals(hex, again)
    }

    @Test
    fun `MessageDigest isEqual は定数時間比較に使える`() {
        val a = MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1, 2, 3))
        val b = MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1, 2, 3))
        val c = MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1, 2, 4))
        assertTrue(MessageDigest.isEqual(a, b))
        assertTrue(!MessageDigest.isEqual(a, c))
    }
}
