// ASSUMPTION: ユニットテストでは acorn（QuickJS ネイティブ）を実行できないため、
//             ESTree（acorn の出力形式）を組み立てる小さなビルダーを用意する。
//             StaticAnalyzer の AST 走査ロジックを、acorn と同形の入力で検証する目的。
// FACT-CHECK-NEEDED: 実際の acorn 出力との一致（"computed" の有無、"loc" の省略可否など）は
//                    P3 の instrumented test で確認する。
package app.muse.runtime

import app.muse.runtime.security.analysis.AnalyzerSandbox
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * ESTree ノードの最小ビルダー（テスト専用）。
 */
object Estree {

    fun identifier(name: String): JsonObject = buildJsonObject {
        put("type", "Identifier")
        put("name", name)
    }

    fun literal(value: String): JsonObject = buildJsonObject {
        put("type", "Literal")
        put("value", value)
    }

    fun member(obj: JsonObject, property: String, computed: Boolean = false): JsonObject = buildJsonObject {
        put("type", "MemberExpression")
        put("object", obj)
        put("property", if (computed) literal(property) else identifier(property))
        put("computed", computed)
        put("optional", false)
    }

    fun call(callee: JsonObject, vararg args: JsonElement): JsonObject = buildJsonObject {
        put("type", "CallExpression")
        put("callee", callee)
        put("arguments", buildJsonArray { args.forEach { add(it) } })
        put("optional", false)
    }

    fun new(callee: JsonObject, vararg args: JsonElement): JsonObject = buildJsonObject {
        put("type", "NewExpression")
        put("callee", callee)
        put("arguments", buildJsonArray { args.forEach { add(it) } })
    }

    fun exprStatement(expression: JsonElement): JsonObject = buildJsonObject {
        put("type", "ExpressionStatement")
        put("expression", expression)
    }

    fun variable(kind: String, name: String, init: JsonElement): JsonObject = buildJsonObject {
        put("type", "VariableDeclaration")
        put("kind", kind)
        putJsonArray("declarations") {
            addJsonObject {
                put("type", "VariableDeclarator")
                put("id", identifier(name))
                put("init", init)
            }
        }
    }

    fun variableWithPattern(kind: String, pattern: JsonObject, init: JsonElement): JsonObject = buildJsonObject {
        put("type", "VariableDeclaration")
        put("kind", kind)
        putJsonArray("declarations") {
            addJsonObject {
                put("type", "VariableDeclarator")
                put("id", pattern)
                put("init", init)
            }
        }
    }

    fun program(vararg body: JsonElement): JsonObject = buildJsonObject {
        put("type", "Program")
        put("sourceType", "script")
        put("body", buildJsonArray { body.forEach { add(it) } })
    }

    fun objectPattern(vararg names: String): JsonObject = buildJsonObject {
        put("type", "ObjectPattern")
        putJsonArray("properties") {
            names.forEach { name ->
                addJsonObject {
                    put("type", "Property")
                    put("key", identifier(name))
                    put("value", identifier(name))
                    put("kind", "init")
                    put("computed", false)
                    put("shorthand", true)
                }
            }
        }
    }

    fun functionDeclaration(name: String, vararg params: String, body: JsonObject = buildJsonObject {
        put("type", "BlockStatement")
        put("body", buildJsonArray { })
    }): JsonObject = buildJsonObject {
        put("type", "FunctionDeclaration")
        put("id", identifier(name))
        putJsonArray("params") { params.forEach { add(identifier(it)) } }
        put("body", body)
    }

    fun withStatement(obj: JsonElement, body: JsonElement): JsonObject = buildJsonObject {
        put("type", "WithStatement")
        put("object", obj)
        put("body", body)
    }

    fun whileTrue(): JsonObject = buildJsonObject {
        put("type", "WhileStatement")
        put("test", buildJsonObject { put("type", "Literal"); put("value", true) })
        put("body", buildJsonObject { put("type", "BlockStatement"); put("body", buildJsonArray { }) })
    }

    fun awaitExpression(argument: JsonElement): JsonObject = buildJsonObject {
        put("type", "AwaitExpression")
        put("argument", argument)
    }

    fun importExpression(source: String): JsonObject = buildJsonObject {
        put("type", "ImportExpression")
        put("source", literal(source))
    }

    fun toStringJson(node: JsonObject): String = node.toString()
}

/**
 * 与えた AST をそのまま返すテスト用サンドボックス。
 */
class FixtureSandbox(
    private val ast: JsonObject,
    private val compileError: String? = null,
    private val rejectAst: Boolean = false,
) : AnalyzerSandbox {

    override suspend fun compileOnly(code: String, filename: String): String? = compileError

    override suspend fun parseToAstJson(code: String): Result<String> {
        if (rejectAst) return Result.failure(IllegalStateException("no fixture"))
        return Result.success(ast.toString())
    }
}
