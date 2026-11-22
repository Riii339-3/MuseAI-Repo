// ASSUMPTION: 設計書 §4.3 のパイプラインを実装する:
//   (1) サイズ・エンコード検査 → (2) compile-only → (3) ASTRunner（acorn, ecmaVersion 2022）
//   → (4) RuleSet の適用。
// ASSUMPTION: 「Muse の別名化（R012）」はコード単位のテキスト走査では判定できないため、
//             acorn の AST で Identifier("Muse") が MemberExpression の object 以外に現れた時点で
//             R012 とする。これが設計書 §4.3 の「許可は Muse.x.y(...) と Muse.ctx.* の直接参照のみ」の実装。
// ASSUMPTION: api_id の検出は「静的メンバー式の連鎖」から行い、`Muse.a.b` の形を api_id `a.b` とする。
//             動的なプロパティ参照は R022 で拒否する。
// ASSUMPTION: 未知ノードは子を辿る（安全側で例外を投げない）。AST のデコード失敗は R001。
package app.muse.runtime.security.analysis

import app.muse.runtime.core.Tier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * 静的解析器（設計書 §4.3）。
 *
 * 静的解析は「安全の証明」ではなく「権限の下限の見積もりと早期拒否」である（設計書 §4.3）。
 * 真の強制は実行時ゲート（ExecutionScheduler / PermissionGate）が担う。
 *
 * INV-2: api_id → Tier の対応は [tierOf] として外から注入される（BridgeRegistry）。
 */
class StaticAnalyzer(
    private val sandbox: AnalyzerSandbox,
    private val tierOf: (String) -> Tier?,
    private val ruleSetVersion: Int = RuleSet.VERSION,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = false }

    /**
     * 生バイト列から解析する主経路。
     *
     * @param declaredPermissions シートで宣言された api_id（参考情報。承認範囲を広げない）
     * @param triggerTypes リビジョンのトリガー種別（擬似権限 `trigger:<TYPE>` を加える）
     */
    suspend fun analyze(
        codeUtf8: ByteArray,
        declaredPermissions: List<String>,
        triggerTypes: List<String>,
    ): AnalysisResult {
        // (1) サイズ・エンコード検査（R001）
        if (codeUtf8.size > RuleSet.MAX_CODE_BYTES) {
            return rejected("code size ${codeUtf8.size} bytes exceeds ${RuleSet.MAX_CODE_BYTES}")
        }
        if (codeUtf8.any { it == 0.toByte() }) {
            return rejected("code contains NUL")
        }
        val code = try {
            StrictUtf8.decode(codeUtf8)
        } catch (e: CharacterCodingException) {
            return rejected("invalid UTF-8")
        }
        return analyzeDecoded(code, declaredPermissions, triggerTypes)
    }

    /** 正規化済み文字列を受け取る経路（テスト・既に UTF-8 検証済みの呼び出し用）。 */
    suspend fun analyze(
        code: String,
        declaredPermissions: List<String>,
        triggerTypes: List<String>,
    ): AnalysisResult = analyze(code.toByteArray(Charsets.UTF_8), declaredPermissions, triggerTypes)

    private suspend fun analyzeDecoded(
        code: String,
        declaredPermissions: List<String>,
        triggerTypes: List<String>,
    ): AnalysisResult {
        if (code.isBlank()) return rejected("empty code")

        // R023 は AST より先に見る（不可視文字はパーサにも影響しうる）
        disguiseCheck(code)?.let { return it }

        // (2) compile-only（実行しない）
        val compileError = sandbox.compileOnly(code, "script.js")
        if (compileError != null) return rejected("syntax error: $compileError")

        // (3) acorn で AST
        val astJson = sandbox.parseToAstJson(code).getOrElse { t ->
            return rejected("parse failed: ${t.message ?: t.javaClass.simpleName}")
        }
        val ast = runCatching { json.parseToJsonElement(astJson) }.getOrElse {
            return rejected("ast decode failed")
        }
        if (ast !is JsonObject) return rejected("ast is not an object")

        val findings = Findings()
        Walker(findings).walk(ast)

        // (4) RuleSet の適用
        val rejects = buildList {
            if (findings.museAlias) {
                add(RuleSet.Rules.R012_MUSE_ALIAS to "Muse を値として使用（別名化・分割代入・引数渡し）")
            }
            if (findings.computedMuseAccess) {
                add(RuleSet.Rules.R022_COMPUTED_MEMBER to "Muse への computed member access")
            }
            findings.dynamicCode.distinct().sorted().forEach { add(RuleSet.Rules.R020_DYNAMIC_CODE to it) }
            findings.globalEscape.distinct().sorted().forEach { add(RuleSet.Rules.R021_GLOBAL_ESCAPE to it) }
            findings.calledApis.sorted().filter { tierOf(it) == null }.forEach {
                add(RuleSet.Rules.R011_UNKNOWN_API to "未知の api: $it")
            }
        }

        val detected = findings.calledApis.sorted()
        val declared = declaredPermissions.distinct().sorted()
        val undeclared = detected.filter { it !in declared }
        val overDeclared = declared.filter { it !in detected }
        val triggerPermissions = triggerTypes.map { RuleSet.TRIGGER_PERMISSION_PREFIX + it }.distinct().sorted()

        val warnings = buildList {
            if (undeclared.isNotEmpty()) {
                add(AnalysisResult.Warning("UNDECLARED_USE", "宣言に無い権限: ${undeclared.joinToString(", ")}", true))
            }
            if (overDeclared.isNotEmpty()) {
                add(AnalysisResult.Warning("OVER_DECLARED", "未使用の宣言: ${overDeclared.joinToString(", ")}", false))
            }
            if (findings.loopCount > 0) {
                add(
                    AnalysisResult.Warning(
                        "LOOP_DETECTED",
                        "ループ ${findings.loopCount} 箇所。停止性は解析しない（実行時タイムアウトで担保）",
                        false,
                    ),
                )
            }
            if (findings.topLevelAwait) {
                add(AnalysisResult.Warning("TOP_LEVEL_AWAIT", "トップレベル await を使用", false))
            }
        }

        val reason = rejects.firstOrNull()?.second
        return AnalysisResult(
            rejectedBy = rejects.map { it.first },
            rejectReason = reason?.take(AnalysisResult.MAX_REASON_CHARS),
            detectedApis = detected,
            overDeclared = overDeclared,
            undeclaredUse = undeclared,
            triggerPermissions = triggerPermissions,
            warnings = warnings,
            ruleSetVersion = ruleSetVersion,
        )
    }

    private fun rejected(reason: String): AnalysisResult =
        AnalysisResult.rejected(RuleSet.Rules.R001_SIZE_OR_SYNTAX, reason, ruleSetVersion)

    private fun rejected(rule: String, reason: String): AnalysisResult =
        AnalysisResult.rejected(rule, reason, ruleSetVersion)

    // ---------------------------------------------------------------------
    // R023: 見た目偽装文字（双方向制御・ゼロ幅・識別子内の非 ASCII）
    // ---------------------------------------------------------------------

    private fun disguiseCheck(code: String): AnalysisResult? {
        var mode = ScanMode.CODE
        var escaped = false

        code.forEachIndexed { index, ch ->
            if (ch in RuleSet.BIDI_CONTROL_CHARS) {
                return rejected(RuleSet.Rules.R023_DISGUISE_CHARS, "bidi control char at offset $index")
            }
            if (ch in RuleSet.ZERO_WIDTH_CHARS) {
                return rejected(RuleSet.Rules.R023_DISGUISE_CHARS, "zero-width char at offset $index")
            }
            when (mode) {
                ScanMode.LINE_COMMENT -> if (ch == '\n') mode = ScanMode.CODE
                ScanMode.BLOCK_COMMENT -> if (ch == '*' && code.getOrNull(index + 1) == '/') mode = ScanMode.BLOCK_COMMENT_END
                ScanMode.BLOCK_COMMENT_END -> mode = ScanMode.CODE
                ScanMode.STRING -> when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' || ch == '\'' || ch == '`' -> mode = ScanMode.CODE
                }
                ScanMode.CODE -> {
                    when {
                        ch == '/' && code.getOrNull(index + 1) == '/' -> mode = ScanMode.LINE_COMMENT
                        ch == '/' && code.getOrNull(index + 1) == '*' -> mode = ScanMode.BLOCK_COMMENT
                        ch == '"' || ch == '\'' || ch == '`' -> mode = ScanMode.STRING
                        isIdentifierStart(ch) && identHasNonAscii(code, index) -> {
                            return rejected(RuleSet.Rules.R023_DISGUISE_CHARS, "non-ASCII identifier at offset $index")
                        }
                    }
                }
            }
        }
        return null
    }

    private fun identHasNonAscii(code: String, start: Int): Boolean {
        var i = start
        while (i < code.length && isIdentifierPart(code[i])) {
            if (code[i].code > 0x7F) return true
            i++
        }
        return false
    }

    private fun isIdentifierStart(ch: Char): Boolean = ch == '_' || ch == '$' || ch.isLetter()

    private fun isIdentifierPart(ch: Char): Boolean = ch == '_' || ch == '$' || ch.isLetterOrDigit()

    private enum class ScanMode { CODE, STRING, LINE_COMMENT, BLOCK_COMMENT, BLOCK_COMMENT_END }

    // ---------------------------------------------------------------------
    // AST 走査
    // ---------------------------------------------------------------------

    internal class Findings {
        val calledApis = sortedSetOf<String>()
        val dynamicCode = mutableListOf<String>()
        val globalEscape = mutableListOf<String>()
        var museAlias = false
        var computedMuseAccess = false
        var loopCount = 0
        var topLevelAwait = false
    }

    /**
     * ESTree の walker。
     *
     * @param parentStack 直近の親ノード種別（Muse の使用文脈を判定する）
     */
    private class Walker(private val findings: Findings) {

        private val parentTypes = ArrayDeque<String>()

        fun walk(node: JsonElement) {
            when (node) {
                is JsonArray -> node.forEach { walk(it) }
                is JsonObject -> walkObject(node)
                else -> Unit
            }
        }

        private fun walkObject(node: JsonObject) {
            val type = node.string("type") ?: return

            when (type) {
                "Program" -> Unit
                "AwaitExpression" -> if (parentTypes.none { it == "FunctionDeclaration" || it == "FunctionExpression" || it == "ArrowFunctionExpression" }) {
                    findings.topLevelAwait = true
                }
                "WhileStatement", "DoWhileStatement", "ForStatement", "ForOfStatement", "ForInStatement" ->
                    findings.loopCount++
                "ImportExpression" -> findings.dynamicCode += "dynamic import()"
                "WithStatement" -> findings.globalEscape += "with 文"
                "MemberExpression" -> handleMember(node)
                "CallExpression", "NewExpression" -> handleCall(node)
                "Identifier" -> handleIdentifier(node)
                else -> Unit
            }

            parentTypes.addLast(type)
            node.forEach { (key, value) ->
                if (key == "type" || key == "start" || key == "end" || key == "loc" || value is JsonPrimitive) return@forEach
                walk(value)
            }
            parentTypes.removeLast()
        }

        private fun handleMember(node: JsonObject) {
            // R022: Muse を根とする任意のメンバー式で、動的プロパティ（computed / 文字列リテラル）を検出する。
            //      `Muse['a11y']` も `Muse.kv[0]`（根が Muse のチェーン）も同じ規則で拒否する。
            if (node.isDynamicProperty() && chainRootIs(node, "Muse")) {
                findings.computedMuseAccess = true
            }

            // R021: 禁止グローバルの「根」を検出する（`globalThis` も `globalThis.x` も `Reflect.ownKeys` も）。
            val root = chainRoot(node)
            if (root != null && root in RuleSet.FORBIDDEN_GLOBALS) {
                findings.globalEscape += root
            }
            // `Object.getPrototypeOf` 等は 2 段のパスで判定する。
            val path = memberPath(node)
            if (path != null && path in RuleSet.FORBIDDEN_GLOBALS) {
                findings.globalEscape += path
            }

            // R010: Muse.a.b 形式の権限検出
            if (path != null) {
                museApiId(node)?.let { findings.calledApis += it }
            }
        }

        /** メンバー式チェーンの根の識別子名（`Muse.a.b` → "Muse"）。 */
        private fun chainRoot(node: JsonObject): String? {
            var current: JsonObject = node
            while (true) {
                val obj = current["object"] as? JsonObject ?: return null
                when (obj.string("type")) {
                    "Identifier" -> return obj.string("name")
                    "MemberExpression" -> current = obj
                    else -> return null
                }
            }
        }

        /** チェーンの根が指定の識別子か。 */
        private fun chainRootIs(node: JsonObject, name: String): Boolean = chainRoot(node) == name

        private fun handleCall(node: JsonObject) {
            val callee = node["callee"] as? JsonObject ?: return
            val name = callee.string("name")
            if (name != null && name in RuleSet.FORBIDDEN_IDENTIFIERS) {
                findings.dynamicCode += "$name()"
            }
            if (name != null && name in RuleSet.FORBIDDEN_GLOBALS) {
                findings.globalEscape += name
            }
            if (callee.string("type") == "MemberExpression") {
                chainRoot(callee)?.let { root ->
                    if (root in RuleSet.FORBIDDEN_GLOBALS) findings.globalEscape += root
                }
                memberPath(callee)?.let { path ->
                    if (path in RuleSet.FORBIDDEN_GLOBALS) findings.globalEscape += path
                }
                if (callee.memberName() == "constructor") findings.dynamicCode += ".constructor() 経由の関数生成"
            }
            // `new Proxy(...)` など NewExpression の callee が識別子の場合も検出済み
        }

        /**
         * `Muse` の「値としての使用」を検出する（R012）。
         *
         * 許可: MemberExpression の object 側（`Muse.a11y.click` の `Muse`）のみ。
         * それ以外（変数初期化・引数・分割代入・プロパティ値・条件式）はすべて R012。
         */
        private fun handleIdentifier(node: JsonObject) {
            if (!node.isIdentifier("Muse")) return
            val parent = parentTypes.lastOrNull() ?: return
            val allowed = when (parent) {
                "MemberExpression" -> true
                "ExpressionStatement" -> true
                else -> false
            }
            if (!allowed) findings.museAlias = true
        }

        /** `Muse.ns.fn` を api_id `ns.fn` にする。`Muse.ctx.*`、単段（`Muse.a11y`）は除外。 */
        private fun museApiId(node: JsonObject): String? {
            val path = memberPath(node) ?: return null
            if (!path.startsWith("Muse.")) return null
            val rest = path.removePrefix("Muse.")
            val segments = rest.split('.')
            if (segments.size != 2) return null
            val namespace = segments[0]
            if (namespace == "ctx") return null
            return rest
        }

        private fun memberPath(node: JsonObject): String? {
            val obj = node["object"] as? JsonObject ?: return null
            val computed = node["computed"]?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: false
            if (computed) return null
            val propName = node.staticMemberName() ?: return null
            return when (obj.string("type")) {
                "Identifier" -> obj.string("name")?.let { "$it.$propName" }
                "MemberExpression" -> memberPath(obj)?.let { "$it.$propName" }
                "ThisExpression" -> "this.$propName"
                else -> null
            }
        }

        /**
         * 静的に解決できる文字列メンバー名（api_id 検出・禁止グローバル判定用）。
         *
         * 数値リテラル（`arr[0]`）は権限名になり得ないため null を返す。
         */
        private fun JsonObject.staticMemberName(): String? {
            val property = this["property"] ?: return null
            if (property is JsonPrimitive) return property.contentOrNull?.takeIf { property.isString }
            if (property !is JsonObject) return null
            return when (property.string("type")) {
                "Identifier", "PrivateIdentifier" -> property.string("name")
                "Literal" -> {
                    val primitive = property["value"] as? JsonPrimitive ?: return null
                    if (primitive.isString) primitive.contentOrNull else null
                }
                else -> null
            }
        }

        /**
         * MemberExpression のプロパティ名を取り出す。
         *
         * ESTree では `property` は Identifier / Literal / PrivateIdentifier のノードであり、
         * プリミティブではない（acorn の出力に合わせる）。
         */
        /** `Muse[...]` / `Muse['x']` のような動的アクセスか。 */
        private fun JsonObject.isDynamicProperty(): Boolean {
            val computed = (this["computed"] as? JsonPrimitive)?.booleanOrNull ?: false
            if (computed) return true
            val property = this["property"]
            return property is JsonObject && property.string("type") == "Literal"
        }

        private fun JsonObject.memberName(): String? {
            val property = this["property"] ?: return null
            if (property is JsonPrimitive) return property.contentOrNull
            if (property !is JsonObject) return null
            return when (property.string("type")) {
                "Identifier", "PrivateIdentifier" -> property.string("name")
                "Literal" -> (property["value"] as? JsonPrimitive)?.contentOrNull
                else -> null
            }
        }

        private fun JsonObject.isIdentifier(name: String): Boolean =
            string("type") == "Identifier" && string("name") == name

        private fun JsonObject.string(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull
    }

    /** 厳密 UTF-8 デコード（不正バイト列を例外にする）。 */
    private object StrictUtf8 {
        fun decode(bytes: ByteArray): String =
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
    }
}
