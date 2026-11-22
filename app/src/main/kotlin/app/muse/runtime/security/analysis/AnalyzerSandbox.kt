// ASSUMPTION: 設計書 §4.3 のパイプライン (2)(3) を担う。QuickJS を「compile-only / 隔離実行」で使い、
//             Muse もブリッジも一切注入しない（AnalyzerSandbox は QuickJs インスタンスを新規作成する）。
// ASSUMPTION: compile は QuickJs.compile()（設計書 §4.3 の「compile-only」）で行い、実行は acorn の
//             AST 生成スクリプトのみ。時間上限 2 秒、メモリ 64MB は QuickJs の各プロパティで設定する。
// FACT-CHECK-NEEDED: QuickJs.compile/evaluate は suspend。タイムアウトは withTimeout と
//                    evaluationTimeoutMillis の併用で行う（公式 README で確認済みのプロパティ名）。
// ASSUMPTION: acorn は assets/analyzer/acorn.js を実行し、window.acorn.parse で AST を得る。
//             取得した AST は JSON 文字列として Kotlin 側に返し、ここでは解析しない（判定は StaticAnalyzer）。
package app.muse.runtime.security.analysis

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout

/**
 * 解析専用の隔離サンドボックスの契約（設計書 §4.3）。
 *
 * テストでは acorn / QuickJS を使わない実装（AST を直接返すもの）に差し替える。
 */
interface AnalyzerSandbox {
    /** 構文検査のみ（実行しない）。null なら構文 OK。 */
    suspend fun compileOnly(code: String, filename: String): String?

    /** acorn で AST（JSON 文字列）を生成する。 */
    suspend fun parseToAstJson(code: String): Result<String>
}

/**
 * QuickJS による実装（設計書 §4.3）。
 *
 * - Muse・ブリッジ・`console` を注入しない。
 * - 1 回の解析ごとに [QuickJs] を作成し、必ず [QuickJs.close] する。
 */
class QuickJsAnalyzerSandbox(
    private val acornSource: () -> String,
) : AnalyzerSandbox {

    companion object {
        /** 設計書 §4.3: 時間上限 2 秒。 */
        const val TIMEOUT_MILLIS = 2_000L

        /** 設計書 §4.3: メモリ 64MB。 */
        const val MEMORY_LIMIT_BYTES = 64L * 1024 * 1024

        /** acorn の AST 生成に必要なスタック（既定 256KB では不足しうるため 512KB）。 */
        const val STACK_SIZE_BYTES = 512L * 1024

        const val MAX_MESSAGE_CHARS = 1024

        /** acorn の解析オプション（設計書 §4.3: ecmaVersion 2022, allowAwaitOutsideFunction）。 */
        private const val ACORN_OPTIONS =
            """{"ecmaVersion":2022,"allowAwaitOutsideFunction":true,"allowReturnOutsideFunction":true,"locations":false,"sourceType":"script"}"""

        /** assets/analyzer/acorn.js を使う標準構成。 */
        fun fromAssets(context: android.content.Context): QuickJsAnalyzerSandbox {
            val appContext = context.applicationContext
            return QuickJsAnalyzerSandbox(
                acornSource = {
                    appContext.assets.open("analyzer/acorn.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
                },
            )
        }
    }


    /**
     * 構文検査のみを行う（実行しない）。
     *
     * @return null なら構文 OK、非 null ならエラーメッセージ（1KB 以下に切り詰め済み）
     */
    override suspend fun compileOnly(code: String, filename: String): String? {
        val quickJs = newEngine()
        return try {
            quickJs.compile(code = code, filename = filename)
            null
        } catch (e: QuickJsInterruptedException) {
            "compile timeout"
        } catch (e: QuickJsException) {
            (e.message ?: "syntax error").take(MAX_MESSAGE_CHARS)
        } finally {
            closeQuietly(quickJs)
        }
    }

    /**
     * acorn で AST（JSON 文字列）を生成する。
     *
     * @return 成功時は AST の JSON、失敗時は [Result.failure]（呼び出し側で R001 として拒否）
     */
    override suspend fun parseToAstJson(code: String): Result<String> {
        val quickJs = newEngine()
        return try {
            val ast = withTimeout(TIMEOUT_MILLIS) {
                var captured: String? = null
                quickJs.function("__muse_capture_ast") { args ->
                    captured = args.firstOrNull() as? String
                }
                // acorn（UMD）は window/global に acorn を生やす。定義してから評価する。
                quickJs.evaluate<Any?>(acornSource(), filename = "acorn.js")
                quickJs.evaluate<Any?>(
                    ASTRunner.build(code),
                    filename = "analyze.js",
                )
                captured
            }
            if (ast == null) {
                Result.failure(IllegalStateException("acorn returned no AST"))
            } else {
                Result.success(ast)
            }
        } catch (e: QuickJsInterruptedException) {
            Result.failure(IllegalStateException("analysis timeout", e))
        } catch (e: QuickJsException) {
            Result.failure(IllegalStateException((e.message ?: "acorn error").take(MAX_MESSAGE_CHARS), e))
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(IllegalStateException("analysis timeout", e))
        } finally {
            closeQuietly(quickJs)
        }
    }

    private fun newEngine(): QuickJs = QuickJs.create(Dispatchers.Default).apply {
        // 設計書 §4.3: 隔離 AnalyzerSandbox は時間上限 2 秒、メモリ 64MB。
        memoryLimit = MEMORY_LIMIT_BYTES
        // 既定 256KB では acorn の AST 生成が厳しいため 512KB に広げる（アプリ本体の実行は 512KB 指定）。
        maxStackSize = STACK_SIZE_BYTES
        evaluationTimeoutMillis = TIMEOUT_MILLIS
    }

    private fun closeQuietly(quickJs: QuickJs) {
        runCatching { quickJs.close() }
    }

    /**
     * acorn を読み込んで AST を返す小さなランナー。
     *
     * 入力コードは JSON 文字列として埋め込む（`"""` 連結によるエスケープ事故を避ける）。
     */
    internal object ASTRunner {
        fun build(code: String): String {
            val json = buildJsonString(code)
            val options = buildJsonString(ACORN_OPTIONS)
            return """
                (function () {
                  try {
                    var parsed = window.acorn.parse($json, $options);
                    __muse_capture_ast(JSON.stringify(parsed));
                  } catch (e) {
                    __muse_capture_ast(JSON.stringify({ error: String(e && e.message ? e.message : e) }));
                  }
                })();
            """.trimIndent() + ";"
        }

        /** 1 行 JSON 文字列へ変換する（U+2028/U+2029 は JSON 的には合法だが JS 文字列では改行扱いなので避ける）。 */
        private fun buildJsonString(raw: String): String {
            val sb = StringBuilder(raw.length + 16)
            sb.append('"')
            raw.forEach { ch ->
                when (ch) {
                    '"' -> sb.append("\\\"")
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    '\u2028' -> sb.append("\\u2028")
                    '\u2029' -> sb.append("\\u2029")
                    '\u0000' -> sb.append("\\u0000")
                    else -> if (ch < ' ') sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
                }
            }
            sb.append('"')
            return sb.toString()
        }
    }

}
