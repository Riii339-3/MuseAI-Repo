// ASSUMPTION: 設計書 §4.2 のとおり SHA-256 の小文字 hex を返す。
// ASSUMPTION: 比較は定数時間（MessageDigest.isEqual）で行い、文字列比較は使わない（INV-5）。
// ASSUMPTION: hex 文字列の検証（64文字小文字）は入力境界で行う（fail-closed）。
package app.muse.runtime.security

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * CanonicalBundle の SHA-256 計算と定数時間比較（設計書 §4.2 / INV-5）。
 */
object HashService {

    private const val ALGORITHM = "SHA-256"
    const val HEX_LENGTH = 64

    private val HEX_PATTERN = Regex("^[0-9a-f]{64}$")

    /** バンドルの SHA-256 を返す。 */
    fun bundleSha256(bundle: CanonicalBundle): ByteArray =
        MessageDigest.getInstance(ALGORITHM).digest(bundle.toBytes())

    /** バンドルの SHA-256 を小文字 hex（64文字）で返す。DB の `bundle_sha256` 形式。 */
    fun bundleSha256Hex(bundle: CanonicalBundle): String = toLowerHex(bundleSha256(bundle))

    /** 生バイトの SHA-256。 */
    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance(ALGORITHM).digest(bytes)

    /** 生バイトの SHA-256 hex。 */
    fun sha256Hex(bytes: ByteArray): String = toLowerHex(sha256(bytes))

    /** hex（64文字小文字）が形式として妥当か。 */
    fun isValidHex(hex: String?): Boolean = hex != null && HEX_PATTERN.matches(hex)

    /** 定数時間で hex 同士を比較する。形式が不正なら false（fail-closed）。 */
    fun constantTimeEqualsHex(expectedHex: String?, actualHex: String?): Boolean {
        if (!isValidHex(expectedHex) || !isValidHex(actualHex)) return false
        return MessageDigest.isEqual(
            expectedHex!!.toByteArray(Charsets.US_ASCII),
            actualHex!!.toByteArray(Charsets.US_ASCII),
        )
    }

    /** 定数時間でバイト列を比較する。 */
    fun constantTimeEquals(expected: ByteArray?, actual: ByteArray?): Boolean {
        if (expected == null || actual == null) return false
        return MessageDigest.isEqual(expected, actual)
    }

    /** hex 文字列をバイト列に復元する（長さ・書式違反は例外）。 */
    fun fromHex(hex: String): ByteArray {
        require(isValidHex(hex)) { "invalid hex" }
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    /** バイト列を小文字 hex にする。 */
    fun toLowerHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        bytes.forEachIndexed { index, byte ->
            val v = byte.toInt() and 0xFF
            chars[index * 2] = digits[v ushr 4]
            chars[index * 2 + 1] = digits[v and 0x0F]
        }
        return String(chars)
    }

    /**
     * タイミング攻撃の影響を受けない比較用のダミー計算（早期リターンで分岐差を作らないため）。
     * 呼び出し側の分岐が値に依存しないよう、常に同じ長さの演算を行う。
     */
    fun burnEqualWork(a: ByteArray, b: ByteArray) {
        MessageDigest.isEqual(a, a)
        MessageDigest.isEqual(b, b)
    }

    /** 内部利用の乱数源（UI の識別子生成などに使う。暗号鍵には Keystore を使う）。 */
    internal fun secureRandomBytes(size: Int): ByteArray = ByteArray(size).also { SecureRandom().nextBytes(it) }
}
