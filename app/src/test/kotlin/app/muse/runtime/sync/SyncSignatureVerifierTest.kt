// ASSUMPTION: 設計書 §2.5 の sig 検証（HMAC-SHA256）を検証する。
//             不一致・検証不能は Invalid（応答全体を破棄する側に倒す）。
package app.muse.runtime.sync

import app.muse.runtime.data.remote.HmacSyncSignatureVerifier
import app.muse.runtime.data.remote.SignatureResult
import app.muse.runtime.data.remote.SyncDtos
import app.muse.runtime.data.remote.SyncNormalizer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class SyncSignatureVerifierTest {

    private val secret = "0123456789abcdef0123456789abcdef"

    @Test
    fun `正しい hex 署名を受理`() {
        val raw = response(generatedAt = 100)
        val envelope = SyncDtos.decode(raw)
        val sig = hex(hmac(secret, SyncNormalizer.signaturePayload(envelope)))
        val result = verify(response(generatedAt = 100, sig = sig), secret)
        assertEquals(SignatureResult.Valid, result)
    }

    @Test
    fun `正しい base64 署名を受理`() {
        val envelope = SyncDtos.decode(response(generatedAt = 100))
        val sig = Base64.getEncoder().encodeToString(hmac(secret, SyncNormalizer.signaturePayload(envelope)))
        assertEquals(SignatureResult.Valid, verify(response(generatedAt = 100, sig = sig), secret))
    }

    @Test
    fun `署名なしは Absent`() {
        assertEquals(SignatureResult.Absent, verify(response(generatedAt = 100), secret))
    }

    @Test
    fun `内容を変えた署名は Invalid`() {
        val envelope = SyncDtos.decode(response(generatedAt = 100))
        val sig = hex(hmac(secret, SyncNormalizer.signaturePayload(envelope)))
        val result = verify(response(generatedAt = 100, sig = sig, code = "Muse.log.warn('y');"), secret)
        assertTrue(result is SignatureResult.Invalid)
    }

    @Test
    fun `別の鍵の署名は Invalid`() {
        val envelope = SyncDtos.decode(response(generatedAt = 100))
        val sig = hex(hmac("ffffffffffffffffffffffffffffffff", SyncNormalizer.signaturePayload(envelope)))
        assertTrue(verify(response(generatedAt = 100, sig = sig), secret) is SignatureResult.Invalid)
    }

    @Test
    fun `署名があるのにシークレット未設定なら Invalid`() {
        val envelope = SyncDtos.decode(response(generatedAt = 100))
        val sig = hex(hmac(secret, SyncNormalizer.signaturePayload(envelope)))
        assertTrue(verify(response(generatedAt = 100, sig = sig), null) is SignatureResult.Invalid)
    }

    @Test
    fun `hex でも base64 でもない署名は Invalid`() {
        assertTrue(verify(response(generatedAt = 100, sig = "!!!not-a-signature!!!"), secret) is SignatureResult.Invalid)
    }

    @Test
    fun `シークレット取得の例外は Invalid`() {
        val envelope = SyncDtos.decode(response(generatedAt = 100))
        val sig = hex(hmac(secret, SyncNormalizer.signaturePayload(envelope)))
        val verifier = HmacSyncSignatureVerifier({ throw IllegalStateException("keystore unavailable") })
        val result = runBlocking { verifier.verify(SyncDtos.decode(response(generatedAt = 100, sig = sig))) }
        assertTrue(result is SignatureResult.Invalid)
    }

    private fun verify(raw: String, secret: String?): SignatureResult {
        val verifier = HmacSyncSignatureVerifier({ secret })
        return runBlocking { verifier.verify(SyncDtos.decode(raw)) }
    }

    private fun hmac(key: String, message: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(message)
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun response(generatedAt: Long, sig: String? = null, code: String = "Muse.log.info('x');"): String {
        val sigField = if (sig == null) "" else ",\"sig\":\"$sig\""
        return "{\"schemaVersion\":1,\"generatedAt\":$generatedAt," +
            "\"entries\":[{\"entryId\":\"ns:path\",\"name\":\"n\",\"enabled\":true," +
            "\"code\":\"$code\",\"triggers\":[],\"declaredPermissions\":[]," +
            "\"networkAllowlist\":[],\"minAppVersion\":0}]$sigField}"
    }
}
