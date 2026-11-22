// ASSUMPTION: 設計書 §4.7 / §5.2 P3 の BridgeRegistryContractTest。
//             「設計書 §3 の全 api_id と Tier が一致」を 3 方向から検証する:
//             (1) 本番の宣言表 [ApiIdTable] とテスト用コピー [TestTierTable] の一致
//             (2) [DefaultBridgeRegistry] の init 検査（宣言表との過不足なし）
//             (3) 名前空間・api_id 形式・トリガー Tier の規則
//             （実装ハンドラの api_id は Context 依存のため、本番では AppContainer が
//               Registry を組み立てる時点で同じ init 検査が走る = 起動時の fail-fast）
package app.muse.runtime.bridge

import app.muse.runtime.analysis.TestTierTable
import app.muse.runtime.core.Tier
import app.muse.runtime.core.registry.ApiIdTable
import app.muse.runtime.core.registry.DefaultBridgeRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.function.ThrowingRunnable
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeRegistryContractTest {

    private val registry: DefaultBridgeRegistry get() = TestApiCatalog.registry()

    /** 例外とメッセージを検証する（JUnit 4.13 の assertThrows では型のみのため自前で包む）。 */
    /** Pair の等価判定（nullable な第1要素も比較できるよう型を明示する）。 */
    private fun assertPairEquals(expected: Pair<String?, String>, actual: Pair<String?, String>?) {
        assertEquals(expected, actual)
    }

    private fun assertFailsWithMessage(block: () -> Unit): String {
        val error = assertThrows(IllegalStateException::class.java, ThrowingRunnable { block() })
        return error.message.orEmpty()
    }

    @Test
    fun declaredTableMatchesDesignCopyInTests() {
        assertEquals(TestTierTable.all, ApiIdTable.all)
    }

    @Test
    fun registryContainsExactlyTheDesignedApiIds() {
        val actual = registry.all().map { it.apiId }.toSet()
        assertEquals(TestTierTable.all.keys.sorted(), actual.sorted())
    }

    @Test
    fun everyApiIdHasTheDesignedTier() {
        TestTierTable.all.forEach { (apiId, tier) ->
            assertEquals("tier mismatch for $apiId", tier, registry.tierOf(apiId))
        }
    }

    @Test
    fun everyApiIdMatchesNamingPattern() {
        registry.all().forEach { descriptor ->
            assertTrue(
                "invalid apiId: ${descriptor.apiId}",
                ApiDescriptor.API_ID_PATTERN.matches(descriptor.apiId),
            )
        }
    }

    @Test
    fun registryIsSortedAndHasNoDuplicates() {
        val ids = registry.all().map { it.apiId }
        assertEquals(ids.sorted(), ids)
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun registryRejectsUnknownApiId() {
        assertNull(registry.tierOf("evil.run"))
        assertNull(registry.find("a11y.destroyAll"))
        assertNotNull(registry.find("a11y.click"))
        assertThrows(IllegalArgumentException::class.java, ThrowingRunnable {
            // 形式違反の api_id は ApiDescriptor の生成時点で拒否される（INV-2）
            ApiDescriptor(
                apiId = "A11y.Click",
                tier = Tier.CRITICAL,
                isAsync = true,
                argSchema = ArgSchema(),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { _, _ -> null },
            )
        })
    }

    @Test
    fun registryRejectsMissingApiInDeclaredTable() {
        // 実装から 1 件抜けた Registry は構築できない（fail-fast）
        val descriptors = ApiIdTable.all
            .filterKeys { it != "http.post" }
            .map { (apiId, tier) ->
                ApiDescriptor(
                    apiId = apiId,
                    tier = tier,
                    isAsync = true,
                    argSchema = ArgSchema(),
                    rateLimit = null,
                    androidPermissions = emptySet(),
                    handler = { _, _ -> null },
                )
            }
        val message = assertFailsWithMessage { DefaultBridgeRegistry(descriptors) }
        assertTrue(message, message.contains("http.post"))
    }

    @Test
    fun registryRejectsTierMismatch() {
        val descriptors = ApiIdTable.all.map { (apiId, tier) ->
            ApiDescriptor(
                apiId = apiId,
                tier = if (apiId == "a11y.click") Tier.SAFE else tier,
                isAsync = true,
                argSchema = ArgSchema(),
                rateLimit = null,
                androidPermissions = emptySet(),
                handler = { _, _ -> null },
            )
        }
        val message = assertFailsWithMessage { DefaultBridgeRegistry(descriptors) }
        assertTrue(message, message.contains("a11y.click"))
    }

    @Test
    fun onlyExpectedApiIdsAreCritical() {
        val critical = registry.all().filter { it.tier == Tier.CRITICAL }.map { it.apiId }.toSet()
        assertEquals(TestTierTable.all.filterValues { it == Tier.CRITICAL }.keys, critical)
    }

    @Test
    fun a11yAndHttpAreAlwaysCritical() {
        // 設計書 §3.6: a11y.* / http.* は Tier 2（Tier の引き下げは設計書の変更を要する）
        registry.all().forEach { descriptor ->
            val expected = when {
                descriptor.apiId.startsWith("a11y.") -> Tier.CRITICAL
                descriptor.apiId.startsWith("http.") -> Tier.CRITICAL
                descriptor.apiId == "clipboard.read" -> Tier.CRITICAL
                descriptor.apiId.startsWith("alarm.") -> Tier.ELEVATED
                descriptor.apiId.startsWith("app.") -> Tier.ELEVATED
                descriptor.apiId.startsWith("tts.") -> Tier.ELEVATED
                descriptor.apiId == "clipboard.write" -> Tier.ELEVATED
                descriptor.apiId.startsWith("audio.set") -> Tier.ELEVATED
                else -> Tier.SAFE
            }
            assertEquals(descriptor.apiId, expected, descriptor.tier)
        }
    }

    @Test
    fun triggerTiersMatchDesign() {
        assertEquals(Tier.SAFE, registry.triggerTierOf("MANUAL"))
        assertEquals(Tier.SAFE, registry.triggerTierOf("AT_TIME"))
        assertEquals(Tier.SAFE, registry.triggerTierOf("CUSTOM_EVENT"))
        assertEquals(Tier.CRITICAL, registry.triggerTierOf("APP_FOREGROUND"))
        assertNull(registry.triggerTierOf("UNKNOWN_TRIGGER"))
    }

    @Test
    fun everyTriggerTypeInDesignHasATier() {
        // 設計書 §2.4 の 11 種別
        val types = listOf(
            "MANUAL", "ON_BOOT", "ON_SYNC_DONE", "AT_TIME", "DAILY_AT", "EVERY",
            "BATTERY", "NETWORK_CHANGED", "SCREEN", "CUSTOM_EVENT", "APP_FOREGROUND",
        )
        types.forEach { type -> assertNotNull(type, registry.triggerTierOf(type)) }
        assertEquals(types.toSet(), ApiIdTable.triggerTiers.keys)
    }

    @Test
    fun splitApiIdHandlesNestedNames() {
        assertPairEquals("a11y" to "click", DefaultBridgeRegistry.splitApiId("a11y.click"))
        assertPairEquals("audio" to "getVolume", DefaultBridgeRegistry.splitApiId("audio.getVolume"))
        // 設計書 §3.3 の `sleep` は Muse 直下
        assertPairEquals(null to "sleep", DefaultBridgeRegistry.splitApiId("sleep"))
        assertNull(DefaultBridgeRegistry.splitApiId(".bad"))
        assertNull(DefaultBridgeRegistry.splitApiId("bad."))
    }
}
