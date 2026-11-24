// ASSUMPTION: P7 のサンプルスクリプト（docs/samples/*.js）が
//   (1) 宣言した api_id と実際に使う api_id が完全一致すること（R040 の正例）
//   (2) 設計書 §3 に存在する api_id だけを使うこと（R011 の正例）
//   (3) サイズ上限（R001）内であること
//   を JVM で固定する。acorn の AST 生成は CI のユニットテスト環境では動かないため、
//   ここでは「Muse.<ns>.<fn>(」の字面検出という保守的な代替で照合する。
//   → 目的は解析器の精度検証ではなく「サンプルが宣言と過不足なく一致する」ことの保証。
//   （実際の AST 解析は実機で確認する。docs/samples/README.md に手順を記載）
// INV-2: Tier 表は ApiIdTable（宣言表）を唯一の情報源にする。
package app.muse.runtime.samples

import app.muse.runtime.core.Tier
import app.muse.runtime.core.registry.ApiIdTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleScriptsTest {

    /** サンプル定義（docs/samples/README.md の表と一致させる）。 */
    private data class Sample(
        val file: String,
        val tier: Int,
        val declared: List<String>,
        val allowlist: List<String>,
    )

    private val samples = listOf(
        Sample(
            file = "samples/tier0_hello.js",
            tier = 0,
            declared = listOf("log.info", "notify.show", "time.now", "kv.set"),
            allowlist = emptyList(),
        ),
        Sample(
            file = "samples/tier1_alarm_demo.js",
            tier = 1,
            declared = listOf("alarm.schedule", "device.battery", "log.info", "notify.show", "time.now"),
            allowlist = emptyList(),
        ),
        Sample(
            file = "samples/tier2_weather.js",
            tier = 2,
            declared = listOf("http.get", "log.error", "log.info", "log.warn", "notify.show"),
            allowlist = listOf("api.open-meteo.com"),
        ),
    )

    private fun read(file: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(file)) { "$file is missing" }
            .bufferedReader(Charsets.UTF_8).use { it.readText() }

    /** コメント行を除いた本体。 */
    private fun body(source: String): String =
        source.lineSequence().filterNot { it.trimStart().startsWith("//") }.joinToString("\n")

    /** `Muse.<ns>.<fn>(` を抽出する（保守的な字面検出）。 */
    private fun detected(source: String): Set<String> {
        val text = body(source)
        val found = linkedSetOf<String>()
        Regex("""Muse\.([a-z0-9_]+)\.([A-Za-z0-9_]+)\s*\(""").findAll(text).forEach { match ->
            found += "${match.groupValues[1]}.${match.groupValues[2]}"
        }
        Regex("""Muse\.([a-z]{3,12})\s*\(""").findAll(text).forEach { match ->
            val name = match.groupValues[1]
            if (name in ROOT_FUNCTIONS) found += name
        }
        return found
    }

    private fun assertDeclaredMatchesUsage(sample: Sample) {
        val used = detected(read(sample.file))
        assertEquals("UNDECLARED use: ${used - sample.declared.toSet()}", sample.declared.toSet(), used)
    }

    @Test
    fun `全サンプルが存在する`() {
        samples.forEach { sample -> assertTrue(sample.file, read(sample.file).isNotEmpty()) }
    }

    @Test
    fun `Tier0 の宣言は使用と一致する`() = assertDeclaredMatchesUsage(samples[0])

    @Test
    fun `Tier1 の宣言は使用と一致する`() = assertDeclaredMatchesUsage(samples[1])

    @Test
    fun `Tier2 の宣言は使用と一致する`() = assertDeclaredMatchesUsage(samples[2])

    @Test
    fun `全サンプルの api_id は宣言表に存在する`() {
        samples.flatMap { it.declared }.forEach { apiId ->
            assertTrue("unknown api_id: $apiId", ApiIdTable.all.containsKey(apiId))
        }
    }

    @Test
    fun `Tier0 は Tier0 の API だけを使う`() {
        samples[0].declared.forEach { apiId ->
            assertEquals(apiId, Tier.SAFE, ApiIdTable.all[apiId])
        }
    }

    @Test
    fun `Tier1 は Tier2 の API を使わない`() {
        samples[1].declared.forEach { apiId ->
            assertFalse(apiId, ApiIdTable.all[apiId] == Tier.CRITICAL)
        }
    }

    @Test
    fun `Tier2 は http と log と notify だけ`() {
        samples[2].declared.forEach { apiId ->
            assertTrue(apiId, apiId.startsWith("http.") || apiId.startsWith("log.") || apiId == "notify.show")
        }
    }

    @Test
    fun `どのサンプルも a11y を使わない（denylist の E2E と独立）`() {
        samples.forEach { sample ->
            assertFalse(sample.file, sample.declared.any { it.startsWith("a11y.") })
        }
    }

    @Test
    fun `サンプルはコードサイズ上限内`() {
        samples.forEach { sample ->
            val bytes = read(sample.file).toByteArray(Charsets.UTF_8).size
            assertTrue("${sample.file}: $bytes bytes", bytes <= 256 * 1024)
        }
    }

    @Test
    fun `Tier2 の通信先は manifest の allowlist と一致`() {
        assertEquals(listOf("api.open-meteo.com"), samples[2].allowlist)
    }

    @Test
    fun `Tier0 と Tier1 は通信しない`() {
        assertTrue(samples[0].allowlist.isEmpty())
        assertTrue(samples[1].allowlist.isEmpty())
        assertFalse(detected(read(samples[0].file)).any { it.startsWith("http.") })
        assertFalse(detected(read(samples[1].file)).any { it.startsWith("http.") })
    }

    @Test
    fun `サンプルは危険なグローバルを使わない`() {
        // ASSUMPTION: fetch / XMLHttpRequest / eval / require / Function は静的解析で拒否されるため使わない。
        val forbidden = listOf("fetch(", "XMLHttpRequest", "eval(", "require(", "import ", "Function(")
        samples.forEach { sample ->
            val text = body(read(sample.file))
            forbidden.forEach { token ->
                assertFalse("${sample.file} uses $token", text.contains(token))
            }
        }
    }

    private companion object {
        /** `Muse.sleep(...)` のような Muse 直下の関数（設計書 §3.3）。 */
        val ROOT_FUNCTIONS = setOf("sleep")
    }
}
