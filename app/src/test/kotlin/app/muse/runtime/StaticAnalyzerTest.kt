// ASSUMPTION: 設計書 §4.7 StaticAnalyzerTest。各ルールの正例・負例と、難読化例
//             （Muse['a11y'], const m = Muse, eval をプロパティ経由で呼ぶ, ゼロ幅文字での識別子偽装）を検証する。
// ASSUMPTION: acorn の実行（QuickJS ネイティブ）はユニットテスト環境では不可のため、
//             acorn と同形の ESTree を組み立てて StaticAnalyzer の判定ロジックだけを検証する
//             （AST 生成そのものは P3 の instrumented test で確認。FACT-CHECK-NEEDED）。
// ASSUMPTION: Tier 表は BridgeRegistry（P3）から注入される。テストでは設計書 §3 の全 api_id を
//             最小の辞書として渡す（INV-2 を壊さない: これはテスト用の偽レジストリ）。
package app.muse.runtime

import app.muse.runtime.analysis.TestTierTable
import app.muse.runtime.core.Tier
import app.muse.runtime.security.analysis.AnalysisResult
import app.muse.runtime.security.analysis.RuleSet
import app.muse.runtime.security.analysis.StaticAnalyzer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StaticAnalyzerTest {

    private fun analyzer(ast: JsonObject, compileError: String? = null) = StaticAnalyzer(
        sandbox = FixtureSandbox(ast, compileError),
        tierOf = { TestTierTable.tierOf(it) },
    )

    private fun analyze(ast: JsonObject, declared: List<String> = emptyList(), triggers: List<String> = emptyList()): AnalysisResult =
        runBlocking { analyzer(ast).analyze(SOURCE, declared, triggers) }

    private fun assertRejected(result: AnalysisResult, rule: String) {
        assertFalse("拒否されるべき: ${result.rejectedBy} / ${result.rejectReason}", result.isAccepted)
        assertTrue("rule $rule expected but was ${result.rejectedBy}", rule in result.rejectedBy)
    }

    @Test
    fun `R011 未知のapiは拒否`() {
        val ast = Estree.program(Estree.exprStatement(Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "a11y"), "unknownThing"))))
        assertRejected(analyze(ast), RuleSet.Rules.R011_UNKNOWN_API)
    }

    @Test
    fun `R010 検出したapiから権限とTierを導出する`() {
        val ast = Estree.program(
            Estree.variable("const", "v", Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "device"), "battery"))),
            Estree.exprStatement(Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "a11y"), "click"), Estree.literal("x"))),
        )
        val result = analyze(ast, triggers = listOf("MANUAL", "APP_FOREGROUND"))
        assertTrue("rejected: ${result.rejectedBy}", result.isAccepted)
        assertEquals(listOf("a11y.click", "device.battery"), result.detectedApis)
        assertEquals(Tier.CRITICAL, result.requiredTier { TestTierTable.tierOf(it) })
        assertEquals(listOf("a11y.click", "device.battery", "trigger:APP_FOREGROUND", "trigger:MANUAL"), result.requiredPermissions)
        // 宣言が無いので UNDECLARED_USE が赤警告（R040）
        assertTrue(result.undeclaredUse.containsAll(listOf("a11y.click", "device.battery")))
        assertTrue(result.warnings.any { it.code == "UNDECLARED_USE" && it.isRed })
    }

    @Test
    fun `R040 宣言したが未使用は警告`() {
        val ast = Estree.program(Estree.exprStatement(Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "device"), "battery"))))
        val result = analyze(ast, declared = listOf("device.battery", "http.get"))
        assertTrue(result.isAccepted)
        assertEquals(listOf("http.get"), result.overDeclared)
        assertTrue(result.warnings.any { it.code == "OVER_DECLARED" && !it.isRed })
    }

    @Test
    fun `R012 Museの別名化は拒否`() {
        val alias = Estree.program(Estree.variable("const", "m", Estree.identifier("Muse")))
        assertRejected(analyze(alias), RuleSet.Rules.R012_MUSE_ALIAS)

        val destructuring = Estree.program(
            Estree.variableWithPattern("const", Estree.objectPattern("a11y"), Estree.identifier("Muse")),
        )
        assertRejected(analyze(destructuring), RuleSet.Rules.R012_MUSE_ALIAS)

        val asArgument = Estree.program(
            Estree.functionDeclaration("f", "x"),
            Estree.exprStatement(Estree.call(Estree.identifier("f"), Estree.identifier("Muse"))),
        )
        assertRejected(analyze(asArgument), RuleSet.Rules.R012_MUSE_ALIAS)
    }

    @Test
    fun `R022 Museへの文字列computed accessは拒否`() {
        val bracket = Estree.program(
            Estree.exprStatement(
                Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "a11y", computed = true), "click")),
            ),
        )
        assertRejected(analyze(bracket), RuleSet.Rules.R022_COMPUTED_MEMBER)
    }

    @Test
    fun `R022 Museへの数値computed accessは拒否`() {
        // `Muse.kv[0]` は Muse 直下の数値インデックス。Muse への動的アクセスとして拒否する。
        val numeric = Estree.program(
            Estree.exprStatement(Estree.member(Estree.member(Estree.identifier("Muse"), "kv"), "0", computed = true)),
        )
        assertRejected(analyze(numeric), RuleSet.Rules.R022_COMPUTED_MEMBER)
    }

    @Test
    fun `R020 動的コードは拒否`() {
        assertRejected(
            analyze(Estree.program(Estree.exprStatement(Estree.call(Estree.identifier("eval"), Estree.literal("1+1"))))),
            RuleSet.Rules.R020_DYNAMIC_CODE,
        )
        assertRejected(
            analyze(Estree.program(Estree.exprStatement(Estree.new(Estree.identifier("Function"), Estree.literal("return 1"))))),
            RuleSet.Rules.R020_DYNAMIC_CODE,
        )
        assertRejected(
            analyze(Estree.program(Estree.exprStatement(Estree.call(Estree.identifier("Function"))))),
            RuleSet.Rules.R020_DYNAMIC_CODE,
        )
        assertRejected(
            analyze(Estree.program(Estree.exprStatement(Estree.importExpression("x")))),
            RuleSet.Rules.R020_DYNAMIC_CODE,
        )
        assertRejected(
            analyze(Estree.program(Estree.exprStatement(Estree.call(Estree.identifier("require"), Estree.literal("fs"))))),
            RuleSet.Rules.R020_DYNAMIC_CODE,
        )
        assertRejected(
            analyze(Estree.program(Estree.exprStatement(Estree.call(Estree.identifier("importScripts"), Estree.literal("x"))))),
            RuleSet.Rules.R020_DYNAMIC_CODE,
        )
        assertRejected(
            analyze(
                Estree.program(
                    Estree.exprStatement(
                        Estree.call(
                            Estree.call(
                                Estree.member(Estree.identifier("x"), "constructor"),
                                Estree.literal("return 1"),
                            ),
                        ),
                    ),
                ),
            ),
            RuleSet.Rules.R020_DYNAMIC_CODE,
        )
    }

    @Test
    fun `R021 globalThis_window_selfは拒否`() {
        assertRejected(analyze(Estree.program(Estree.exprStatement(Estree.member(Estree.identifier("globalThis"), "x")))), RuleSet.Rules.R021_GLOBAL_ESCAPE)
        assertRejected(analyze(Estree.program(Estree.exprStatement(Estree.call(Estree.member(Estree.identifier("window"), "alert"))))), RuleSet.Rules.R021_GLOBAL_ESCAPE)
        assertRejected(analyze(Estree.program(Estree.exprStatement(Estree.call(Estree.member(Estree.identifier("self"), "postMessage"))))), RuleSet.Rules.R021_GLOBAL_ESCAPE)
    }

    @Test
    fun `R021 Reflect_Proxy_protoは拒否`() {
        assertRejected(analyze(Estree.program(Estree.exprStatement(Estree.call(Estree.member(Estree.identifier("Reflect"), "ownKeys"))))), RuleSet.Rules.R021_GLOBAL_ESCAPE)
        assertRejected(analyze(Estree.program(Estree.exprStatement(Estree.new(Estree.identifier("Proxy"))))), RuleSet.Rules.R021_GLOBAL_ESCAPE)
        assertRejected(analyze(Estree.program(Estree.exprStatement(Estree.member(Estree.identifier("__proto__"), "x")))), RuleSet.Rules.R021_GLOBAL_ESCAPE)
    }

    @Test
    fun `R021 Objectのプロトタイプ操作は拒否`() {
        listOf("getPrototypeOf", "setPrototypeOf", "defineProperty").forEach { name ->
            assertRejected(
                analyze(Estree.program(Estree.exprStatement(Estree.call(Estree.member(Estree.identifier("Object"), name))))),
                RuleSet.Rules.R021_GLOBAL_ESCAPE,
            )
        }
    }

    @Test
    fun `R021 with文は拒否`() {
        assertRejected(
            analyze(
                Estree.program(
                    buildJsonObject {
                        put("type", "WithStatement")
                        put("object", Estree.identifier("obj"))
                        put("body", Estree.exprStatement(Estree.literal("x")))
                    },
                ),
            ),
            RuleSet.Rules.R021_GLOBAL_ESCAPE,
        )
    }

    @Test
    fun `R023 見た目偽装文字は拒否`() {
        val zeroWidth = Estree.program(Estree.variable("const", "a", Estree.literal("x")))
        assertRejected(runBlocking { analyzer(zeroWidth).analyze("const a\u200B= 1;", emptyList(), emptyList()) }, RuleSet.Rules.R023_DISGUISE_CHARS)
        assertRejected(runBlocking { analyzer(zeroWidth).analyze("const a\u202Eb = 1;", emptyList(), emptyList()) }, RuleSet.Rules.R023_DISGUISE_CHARS)
        assertRejected(runBlocking { analyzer(zeroWidth).analyze("const Ａbc = 1;", emptyList(), emptyList()) }, RuleSet.Rules.R023_DISGUISE_CHARS)
    }

    @Test
    fun `R023 文字列やコメント内の日本語は許可`() {
        val ast = Estree.program(Estree.variable("const", "s", Estree.literal("こんにちは")))
        val result = runBlocking {
            analyzer(ast).analyze("// 日本語のコメント\nconst s = 'こんにちは';", emptyList(), emptyList())
        }
        assertTrue("rejected: ${result.rejectedBy} / ${result.rejectReason}", result.isAccepted)
    }

    @Test
    fun `サンドボックスが構文エラーを返したらR001`() {
        val ast = Estree.program()
        val result = runBlocking {
            analyzer(ast, compileError = "unexpected token").analyze(SOURCE, emptyList(), emptyList())
        }
        assertRejected(result, RuleSet.Rules.R001_SIZE_OR_SYNTAX)
    }

    @Test
    fun `サイズ超過とNULはR001`() {
        val ast = Estree.program()
        val big = "a".repeat(RuleSet.MAX_CODE_BYTES + 1)
        assertRejected(runBlocking { analyzer(ast).analyze(big, emptyList(), emptyList()) }, RuleSet.Rules.R001_SIZE_OR_SYNTAX)
        assertRejected(runBlocking { analyzer(ast).analyze("var a = 1;\u0000", emptyList(), emptyList()) }, RuleSet.Rules.R001_SIZE_OR_SYNTAX)
    }

    @Test
    fun `不正なUTF8バイト列はR001`() {
        val ast = Estree.program()
        val invalid = byteArrayOf(0xC3.toByte(), 0x28)
        assertRejected(runBlocking { analyzer(ast).analyze(invalid, emptyList(), emptyList()) }, RuleSet.Rules.R001_SIZE_OR_SYNTAX)
    }

    @Test
    fun `Muse_ctxの参照は権限ではない`() {
        val ast = Estree.program(
            Estree.variable("const", "id", Estree.member(Estree.member(Estree.identifier("Muse"), "ctx"), "entryId")),
        )
        val result = analyze(ast)
        assertTrue(result.isAccepted)
        assertTrue(result.detectedApis.isEmpty())
    }

    @Test
    fun `ループとトップレベルawaitは警告のみ`() {
        val ast = Estree.program(
            Estree.whileTrue(),
            Estree.exprStatement(Estree.awaitExpression(Estree.literal("x"))),
        )
        val result = analyze(ast)
        assertTrue(result.isAccepted)
        assertTrue(result.warnings.any { it.code == "LOOP_DETECTED" })
        assertTrue(result.warnings.any { it.code == "TOP_LEVEL_AWAIT" })
    }

    @Test
    fun `解析結果のJSONは決定論的`() {
        val ast = Estree.program(Estree.exprStatement(Estree.call(Estree.member(Estree.member(Estree.identifier("Muse"), "device"), "battery"))))
        val a = analyze(ast).toJson()
        val b = analyze(ast).toJson()
        assertEquals(a, b)
        assertTrue(a.startsWith("{\"detectedApis\":"))
    }

    private companion object {
        const val SOURCE = "Muse.log.info('x');"
    }
}
