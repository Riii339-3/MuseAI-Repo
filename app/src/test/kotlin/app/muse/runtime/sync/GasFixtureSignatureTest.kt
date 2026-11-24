// ASSUMPTION: P7 の GAS サンプル（docs/gas/Code.gs）が本アプリの署名検証と「1 バイトも違わない」
//             正規化を行うことを保証するための固定テスト。
//             fixture_response.json の sig は、GAS 側の canonicalize_() と同じ手順
//             （entry をキーソート → 配列 → ルートのキーソート → `generatedAt + "\n" + entries`）で
//             事前計算した HMAC-SHA256（hex）を埋め込んである。
//             このテストが緑である限り、GAS の実装と Kotlin の正規化は一致している。
//             逆に Kotlin 側の正規化を変えるとこのテストが落ち、GAS 側の更新漏れを検出する。
package app.muse.runtime.sync

import app.muse.runtime.data.remote.HmacSyncSignatureVerifier
import app.muse.runtime.data.remote.SignatureResult
import app.muse.runtime.data.remote.SyncDtos
import app.muse.runtime.data.remote.SyncNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GasFixtureSignatureTest {

    private val secret = "0123456789abcdef0123456789abcdef"

    private fun fixture(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("gas/fixture_response.json")) {
            "gas/fixture_response.json is missing"
        }.bufferedReader(Charsets.UTF_8).use { it.readText() }

    @Test
    fun `GAS の署名は検証を通る`() {
        val envelope = SyncDtos.decode(fixture())
        val verifier = HmacSyncSignatureVerifier { secret }
        assertEquals(
            SignatureResult.Valid,
            kotlinx.coroutines.runBlocking { verifier.verify(envelope) },
        )
    }

    @Test
    fun `署名を 1 文字変えると失効する`() {
        // 末尾の 1 文字（hex の最後）だけを変える。
        // 同じ文字に置き換えると「改変していない」ことになるため、必ず別の文字にする。
        val raw = fixture()
        val sigStart = raw.indexOf("\"sig\":\"") + "\"sig\":\"".length
        val sigEnd = raw.indexOf('"', sigStart)
        val last = raw[sigEnd - 1]
        val replacement = if (last == '0') '1' else '0'
        val tampered = raw.substring(0, sigEnd - 1) + replacement + raw.substring(sigEnd)
        val envelope = SyncDtos.decode(tampered)
        val verifier = HmacSyncSignatureVerifier { secret }
        assertTrue(kotlinx.coroutines.runBlocking { verifier.verify(envelope) } is SignatureResult.Invalid)
    }

    @Test
    fun `generatedAt を変えると失効する`() {
        val raw = fixture().replace("1763942400000", "1763942400001")
        val verifier = HmacSyncSignatureVerifier { secret }
        assertTrue(kotlinx.coroutines.runBlocking { verifier.verify(SyncDtos.decode(raw)) } is SignatureResult.Invalid)
    }

    @Test
    fun `entries の 1 文字変更は失効する`() {
        val raw = fixture().replace("おはようございます", "おはようこんばんは")
        val verifier = HmacSyncSignatureVerifier { secret }
        assertTrue(kotlinx.coroutines.runBlocking { verifier.verify(SyncDtos.decode(raw)) } is SignatureResult.Invalid)
    }

    @Test
    fun `署名対象の正規化は決定的`() {
        val envelope = SyncDtos.decode(fixture())
        val first = SyncNormalizer.signaturePayload(envelope)
        val second = SyncNormalizer.signaturePayload(SyncDtos.decode(fixture()))
        assertEquals(first.toList(), second.toList())
    }

    @Test
    fun `署名対象は generatedAt と改行で始まる`() {
        val envelope = SyncDtos.decode(fixture())
        val payload = SyncNormalizer.signaturePayload(envelope).toString(Charsets.UTF_8)
        assertTrue(payload.startsWith("1763942400000\n["))
    }
}
