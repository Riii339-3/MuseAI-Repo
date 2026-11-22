// ASSUMPTION: 設計書 §4.2 のとおり Android Keystore の HMAC-SHA256 鍵（エクスポート不可）で
//             approved_mac を作る。実行時にユーザー認証は要求しない（setUserAuthenticationRequired(false)）、
//             バックグラウンド実行のため。
// ASSUMPTION: StrongBox はデバイス依存のため「可能なら」試行し、失敗時は TEE にフォールバックする
//             （設計書 §4.2「可能ならStrongBox」）。
// ASSUMPTION: 鍵が消失した場合（再インストール・署名変更）は鍵を再生成しても検証は必ず失敗する。
//             呼び出し側（IntegrityVerifier）はそれを受けて MAC_INVALID → SUSPENDED とする。
// FACT-CHECK-NEEDED: KeyGenParameterSpec.Builder#setIsStrongBoxBacked は API 28 以降。
//                    本アプリの minSdk は 31 のため利用可能だが、実機での StrongBox 有無はデバイス依存。
package app.muse.runtime.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Log
import app.muse.runtime.core.EntryId
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * 承認 MAC の生成・検証（設計書 §4.2）。
 *
 * データベース自体の改ざん検出を担う。鍵は端末外へ出せないため、DB を差し替えても MAC は作れない。
 */
interface KeystoreMac {
    /** メッセージの HMAC-SHA256 を返す。 */
    fun sign(message: ByteArray): ByteArray

    /** 定数時間で検証する（fail-closed: 例外・鍵不在は false）。 */
    fun verify(message: ByteArray, mac: ByteArray): Boolean
}

/**
 * Android Keystore 実装。
 *
 * - 鍵エイリアスは [KEY_ALIAS]。アプリ内で唯一の承認鍵。
 * - 初回 [sign] / [verify] で鍵を生成する（アプリ初回起動時に生成されるのと同じ）。
 */
class AndroidKeystoreMac(
    private val keyAlias: String = KEY_ALIAS,
) : KeystoreMac {

    private val lock = Any()

    @Volatile
    private var cachedKey: SecretKey? = null

    override fun sign(message: ByteArray): ByteArray {
        val mac = Mac.getInstance(ALGORITHM)
        mac.init(requireKey())
        return mac.doFinal(message)
    }

    override fun verify(message: ByteArray, mac: ByteArray): Boolean = try {
        val expected = sign(message)
        java.security.MessageDigest.isEqual(expected, mac)
    } catch (t: Throwable) {
        // 鍵不在・StrongBox 失敗・プロバイダ例外はすべて検証失敗として扱う（INV-5）。
        Log.w(TAG, "MAC verification failed closed: ${t.javaClass.simpleName}")
        false
    }

    private fun requireKey(): SecretKey =
        cachedKey ?: synchronized(lock) {
            cachedKey ?: loadOrCreateKey().also { cachedKey = it }
        }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return generateKey()
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE)
        fun build(strongBox: Boolean): KeyGenParameterSpec =
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .apply { if (strongBox) setIsStrongBoxBacked(true) }
                .build()

        return try {
            generator.init(build(strongBox = true))
            generator.generateKey()
        } catch (e: StrongBoxUnavailableException) {
            Log.i(TAG, "StrongBox unavailable, falling back to TEE")
            regenerating(generator, build(strongBox = false))
        } catch (e: java.security.ProviderException) {
            Log.i(TAG, "StrongBox rejected (${e.javaClass.simpleName}), falling back to TEE")
            regenerating(generator, build(strongBox = false))
        }
    }

    private fun regenerating(generator: KeyGenerator, spec: KeyGenParameterSpec): SecretKey {
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "KeystoreMac"
        const val KEY_ALIAS = "muse_approval_hmac_v1"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALGORITHM = "HmacSHA256"
    }
}

/**
 * 承認 MAC の入力（設計書 §4.2）を組み立てる。
 *
 * ```
 * HMAC-SHA256(K_approval,
 *   ASCII("MUSE-APPROVAL-v1") + field(entryId) + uint64(revision_id)
 *   + rawBytes(approved_bundle_sha256) + uint8(approved_tier)
 *   + field(join(sorted approved_permissions, comma))
 *   + uint64(approved_at) + uint64(approval_expires_at or 0))
 * ```
 */
object ApprovalMacPayload {

    /**
     * @param approvedBundleSha256Hex 承認時に再計算したハッシュ（小文字 hex 64文字）
     */
    fun build(
        entryId: EntryId,
        revisionId: Long,
        approvedBundleSha256Hex: String,
        approvedTier: Int,
        approvedPermissions: Collection<String>,
        approvedAt: Long,
        approvalExpiresAt: Long?,
    ): ByteArray {
        require(HashService.isValidHex(approvedBundleSha256Hex)) { "approved hash must be 64-char lowercase hex" }
        require(approvedTier in 0..2) { "approvedTier out of range" }

        val out = ByteArrayOutputStream()
        out.write(CanonicalBundle.APPROVAL_MAGIC)
        writeField(out, entryId.value)
        writeUInt64BE(out, revisionId)
        out.write(HashService.fromHex(approvedBundleSha256Hex))
        out.write(approvedTier and 0xFF)
        writeField(out, approvedPermissions.sorted().joinToString(","))
        writeUInt64BE(out, approvedAt)
        writeUInt64BE(out, approvalExpiresAt ?: 0L)
        return out.toByteArray()
    }

    private fun writeField(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        writeUInt64BE(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeUInt64BE(out: ByteArrayOutputStream, value: Long) {
        require(value >= 0) { "value must be non-negative" }
        for (shift in 56 downTo 0 step 8) {
            out.write(((value ushr shift) and 0xFF).toInt())
        }
    }
}
