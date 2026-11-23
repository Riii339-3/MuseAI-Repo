// ASSUMPTION: 設計書 §2.5 の `sig` は「generatedAt と正規化した entries の HMAC-SHA256」。
//             共有シークレットは設定画面で入力し、Keystore の AES-GCM 鍵で暗号化して DataStore に保存する
//             （[SyncSettings]）。ここは HMAC の計算と比較だけを行う。
// ASSUMPTION: `sig` のエンコードは hex（64文字）または base64 の両方を受理する
//             （シート側の実装ゆれを吸収する。どちらも 32 バイトに復号できた場合のみ受理）。
// ASSUMPTION: 共有シークレットが未設定の場合:
//             - `sig` が無い → 受理（署名なし運用）
//             - `sig` がある → 検証不能のため拒否（fail-closed。誤設定を黙って通さない）
// ASSUMPTION: 比較は定数時間（HashService.constantTimeEquals）。
// INV-5: 検証はすべて fail-closed。例外・復号失敗は「不一致」として扱う。
// INV-8: 例外・ログにシークレットと sig の値を出さない。
package app.muse.runtime.data.remote

import app.muse.runtime.security.HashService
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * `sig` の検証結果。
 */
sealed interface SignatureResult {
    /** 検証成功（または署名なし運用）。 */
    data object Valid : SignatureResult

    /** 署名が無い（共有シークレット未設定）。 */
    data object Absent : SignatureResult

    /** 不一致・検証不能（応答全体を破棄し SYNC_ANOMALY を記録する）。 */
    data class Invalid(val reason: String) : SignatureResult
}

/**
 * 同期応答の署名検証（設計書 §2.5）。
 */
interface SyncSignatureVerifier {
    suspend fun verify(envelope: SyncEnvelope): SignatureResult
}

/**
 * 標準実装。
 *
 * @param secretProvider 共有シークレット（未設定なら null）
 */
class HmacSyncSignatureVerifier(
    private val secretProvider: suspend () -> String?,
) : SyncSignatureVerifier {

    override suspend fun verify(envelope: SyncEnvelope): SignatureResult {
        val signature = envelope.sig
        if (signature.isNullOrBlank()) return SignatureResult.Absent
        val secret = try {
            secretProvider()
        } catch (e: Exception) {
            return SignatureResult.Invalid("secret unavailable")
        }
        if (secret.isNullOrEmpty()) return SignatureResult.Invalid("signature present but secret is not configured")
        val expected = try {
            hmacSha256(secret.toByteArray(Charsets.UTF_8), SyncNormalizer.signaturePayload(envelope))
        } catch (e: Exception) {
            return SignatureResult.Invalid("signature computation failed")
        }
        val actual = decodeSignature(signature)
            ?: return SignatureResult.Invalid("signature is not hex or base64")
        return if (HashService.constantTimeEquals(expected, actual)) {
            SignatureResult.Valid
        } else {
            SignatureResult.Invalid("signature mismatch")
        }
    }

    /** hex（64文字）または base64（32 バイト）を復号する。 */
    private fun decodeSignature(raw: String): ByteArray? {
        val trimmed = raw.trim()
        if (HashService.isValidHex(trimmed) && trimmed.length == 64) {
            return runCatching { HashService.fromHex(trimmed) }.getOrNull()
        }
        return runCatching { java.util.Base64.getDecoder().decode(trimmed) }
            .getOrNull()
            ?.takeIf { it.size == 32 }
    }

    private fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message)
    }
}
