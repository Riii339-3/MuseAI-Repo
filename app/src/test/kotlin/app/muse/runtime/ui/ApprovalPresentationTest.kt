// ASSUMPTION: 設計書 §4.4-2 の必須表示項目が「実際に組み立てられること」を JVM で固定する。
//             画面そのもの（Compose）は instrumented の領域のため、ここでは
//             (1) ハッシュの 4 桁区切りが表示対象そのもの
//             (2) 権限の Tier が ApiIdTable と一致する（INV-2 の写し）
//             (3) R040（undeclaredUse / overDeclared）が行に反映される
//             (4) Tier 2 の通信先が manifest から読める
//             を検証する。
package app.muse.runtime.ui

import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.core.Tier
import app.muse.runtime.core.registry.ApiIdTable
import app.muse.runtime.data.repo.ScriptDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalPresentationTest {

    private fun detail(
        code: String = "Muse.log.info('hi');",
        sha: String = "a".repeat(64),
        requiredTier: Int = 1,
        permissions: List<String> = listOf("log.info", "http.get"),
        analysisJson: String = """{"undeclaredUse":["http.get"],"overDeclared":["log.info"]}""",
        triggersJson: String = """[{"key":"t1","type":"DAILY_AT","params":{"time":"07:30"}}]""",
        manifestJson: String = """{"networkAllowlist":["Api.Example.com","*.foo.dev"]}""",
        status: ScriptStatus = ScriptStatus.PENDING_APPROVAL,
    ) = ScriptDetail(
        revisionId = 42L,
        entryId = "weather:morning",
        displayName = "朝の天気",
        revisionNo = 3,
        status = status,
        statusReason = null,
        code = code,
        bundleSha256 = sha,
        manifestJson = manifestJson,
        triggersJson = triggersJson,
        analysisJson = analysisJson,
        requiredTier = requiredTier,
        requiredPermissions = permissions,
        approvedTier = null,
        approvedPermissions = emptyList(),
        approvedAt = null,
        approvalExpiresAt = null,
        fetchedAt = 1_700_000_000_000L,
    )

    @Test
    fun `表示ハッシュは 4 桁区切り`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        assertEquals(64 + 15, model.displayedSha256.length)
        assertTrue(model.displayedSha256.startsWith("aaaa aaaa"))
    }

    @Test
    fun `生ハッシュは 64 桁のまま`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        assertEquals(64, model.rawSha256.length)
        assertFalse(model.rawSha256.contains(" "))
    }

    @Test
    fun `権限の Tier は宣言表と一致する`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        model.permissions.forEach { row ->
            if (!row.apiId.startsWith("trigger:")) {
                assertEquals(row.apiId, ApiIdTable.all[row.apiId], row.tier)
            }
        }
    }

    @Test
    fun `日本語の説明が付く`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        assertEquals("承認済みドメインへの HTTP GET", model.permissions.first { it.apiId == "http.get" }.description)
    }

    @Test
    fun `R040 の未宣言使用が行に立つ`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        assertTrue(model.permissions.first { it.apiId == "http.get" }.undeclared)
    }

    @Test
    fun `R040 の過剰宣言が行に立つ`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        assertTrue(model.permissions.first { it.apiId == "log.info" }.overDeclared)
    }

    @Test
    fun `通信先は正規化されて昇順`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        assertEquals(listOf("*.foo.dev", "api.example.com"), model.networkAllowlist)
    }

    @Test
    fun `トリガーの条件が読める`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        assertEquals("毎日 07:30", model.triggers.single().condition)
    }

    @Test
    fun `Tier 2 は生体認証のみ`() {
        val model = ApprovalPresentation.from(detail(requiredTier = 2), ApiIdTable.descriptions)
        assertEquals(Tier.CRITICAL, model.tier)
        assertTrue(model.requiresBiometricOnly)
    }

    @Test
    fun `Tier 1 は生体認証のみではない`() {
        val model = ApprovalPresentation.from(detail(requiredTier = 1), ApiIdTable.descriptions)
        assertFalse(model.requiresBiometricOnly)
    }

    @Test
    fun `PENDING でなければ承認不可`() {
        val model = ApprovalPresentation.from(detail(status = ScriptStatus.ACTIVE), ApiIdTable.descriptions)
        assertFalse(model.canApprove)
    }

    @Test
    fun `PENDING なら承認可能`() {
        val model = ApprovalPresentation.from(detail(), ApiIdTable.descriptions)
        assertTrue(model.canApprove)
    }

    @Test
    fun `未知の権限は Tier 2 扱い（fail-safe 表示）`() {
        val model = ApprovalPresentation.from(
            detail(permissions = listOf("unknown.api")),
            ApiIdTable.descriptions,
        )
        assertEquals(Tier.CRITICAL, model.permissions.single().tier)
    }

    @Test
    fun `壊れた analysis_json でも落ちない`() {
        val model = ApprovalPresentation.from(detail(analysisJson = "{not json"), ApiIdTable.descriptions)
        assertEquals(2, model.permissions.size)
        assertFalse(model.permissions.any { it.undeclared })
    }

    @Test
    fun `壊れた triggers_json でも落ちない`() {
        val model = ApprovalPresentation.from(detail(triggersJson = "[[["), ApiIdTable.descriptions)
        assertTrue(model.triggers.isEmpty())
    }

    @Test
    fun `空の manifest は通信先なし`() {
        val model = ApprovalPresentation.from(detail(manifestJson = ""), ApiIdTable.descriptions)
        assertTrue(model.networkAllowlist.isEmpty())
    }
}
