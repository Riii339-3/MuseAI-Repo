// ASSUMPTION: 設計書 §3.1 のとおり「実行ごとに新規の QuickJS インスタンス」を作り、終了時に必ず破棄する。
//             memoryLimit 32MB、スタック 512KB、評価タイムアウトは実行コンテキストの値。
// ASSUMPTION: ブリッジ関数の入口で必ず
//             (1) PermissionGate.check（未承認は E_PERMISSION_DENIED + PERMISSION_VIOLATION 記録 + 実行停止）
//             (2) RateLimiter（api_id 単位）
//             (3) 実行コンテキストのブリッジ/Tier2 回数上限
//             を行う（INV-4）。ハンドラは引数検証と本体処理だけを書く。
// ASSUMPTION: JS へ渡す戻り値は素の型（null/Boolean/Int/Long/Double/String/List/Map）に限定する。
//             それ以外は E_INTERNAL（fail-closed）。
// ASSUMPTION: `Muse` は 1 回の define で名前空間と関数を作る（同じ名前を複数回 define すると
//             上書きになるため、ツリー全体を組み立ててから 1 回で注入する）。
// ASSUMPTION: `console.log` は `Muse.log.info` の別名（§3.1）。未承認なら定義しない。
// ASSUMPTION: freeze は `Object.freeze` による deep-freeze（設計書 §3.1）。
// ASSUMPTION: QuickJS の評価は `withTimeout` で打ち切り、`interruptEvaluation()` を併用する
//             （評価中の無限ループと、async 関数待ちの両方を打ち切るため）。
// ASSUMPTION: スクリプト本体は「async 関数本体として実行」するため、
//             `return` を許すラッパー `(async function(){ <code> })()` を作らずに、
//             quickjs-kt の `allowReturnOutsideFunction` 相当が無いので **トップレベル await を許可**し、
//             戻り値は捨てる（§3.1）。`return` 文は E_INTERNAL ではなく SCRIPT_ERROR として扱う。
// INV-1: 評価するコードは検証済みバイト列から直接デコードした文字列のみ（DB 再読込なし）。
// INV-2: Tier の判断は BridgeRegistry のみ。
// INV-3: 注入は granted のみ。
// INV-4: 全入口でゲートと引数検証。
// INV-5: 失敗は fail-closed。
package app.muse.runtime.engine

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.BridgeInstaller
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.bridge.MuseException
import app.muse.runtime.bridge.RateLimiter
import app.muse.runtime.core.registry.BridgeRegistry
import app.muse.runtime.core.registry.SandboxBindingTarget
import app.muse.runtime.data.db.entity.BridgeCallLogEntity
import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.security.GateDecision
import app.muse.runtime.security.PermissionGate
import app.muse.runtime.security.SecurityEventLogger
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.AsyncFunctionBinding
import com.dokar.quickjs.binding.FunctionBinding
import com.dokar.quickjs.binding.ObjectBindingScope
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest

/**
 * ブリッジ呼び出しの監査記録先（実行ログにバッファし、実行後に永続化する）。
 */
interface BridgeAuditSink {
    fun record(
        apiId: String,
        tier: Int,
        argsDigest: String,
        argsSummary: String,
        result: String,
    )
}

/** 監査記録を捨てる実装（テスト・無効化時）。 */
object NoopBridgeAuditSink : BridgeAuditSink {
    override fun record(apiId: String, tier: Int, argsDigest: String, argsSummary: String, result: String) = Unit
}

/**
 * サンドボックスの生成とブリッジ注入（設計書 §3.1 / INV-3・INV-4）。
 */
class SandboxFactory(
    private val registry: BridgeRegistry,
    private val securityEvents: SecurityEventLogger,
    private val auditSink: BridgeAuditSink = NoopBridgeAuditSink,
    private val jobDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    private val installer = BridgeInstaller(registry)

    /** 監査シンクだけを差し替えた複製を作る（実行ごとのバッファリング用）。 */
    fun copyWithAuditSink(sink: BridgeAuditSink): SandboxFactory = SandboxFactory(
        registry = registry,
        securityEvents = securityEvents,
        auditSink = sink,
        jobDispatcher = jobDispatcher,
    )

    /**
     * 新しい QuickJS を作成し、承認済み API を注入する。
     *
     * @param gate 実行開始時に確定した承認スナップショットに基づくゲート（INV-1）
     * @param rateLimiter 実行 1 回分のレート制限（実行ごとに新規作成する）
     */
    suspend fun create(
        ctx: ExecutionContext,
        gate: PermissionGate,
        rateLimiter: RateLimiter = RateLimiter(),
    ): Sandbox {
        val quickJs = QuickJs.create(jobDispatcher).apply {
            memoryLimit = MEMORY_LIMIT_BYTES
            maxStackSize = STACK_SIZE_BYTES
            evaluationTimeoutMillis = ctx.timeoutMillis
        }
        try {
            val target = QuickJsBindingTarget(quickJs)
            val installed = installer.install(target, ctx.grantedApiIds, ctx) { descriptor, args ->
                invoke(ctx, gate, descriptor, args, rateLimiter)
            }
            target.commit()
            defineConsoleAlias(quickJs, installed)
            try {
                quickJs.evaluate<Any?>(FREEZE_SCRIPT, filename = "muse-freeze.js", asModule = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // deep-freeze に失敗した Muse は注入してはならない（fail-closed: 設計書 §3.1）
                throw MuseError.internalError("failed to freeze Muse namespace")
            }
            return Sandbox(quickJs, installed, ctx)
        } catch (t: Throwable) {
            runCatching { quickJs.close() }
            if (t is CancellationException) throw t
            throw MuseError.fromThrowable(t)
        }
    }

    /** `console.log` → `Muse.log.info` の別名（§3.1）。未承認なら定義しない。 */
    private suspend fun defineConsoleAlias(quickJs: QuickJs, installed: Set<String>) {
        if ("log.info" !in installed) return
        quickJs.evaluate<Any?>(
            "globalThis.console = { log: function () { " +
                "var parts = []; for (var i = 0; i < arguments.length; i++) { parts.push(String(arguments[i])); } " +
                "return Muse.log.info(parts.join(' ')); } };",
            filename = "muse-console.js",
        )
    }

    /**
     * ブリッジ呼び出しの共通入口（INV-4）。
     */
    internal suspend fun invoke(
        ctx: ExecutionContext,
        gate: PermissionGate,
        descriptor: ApiDescriptor,
        args: List<Any?>,
        rateLimiter: RateLimiter,
    ): Any? {
        // (1) 権限ゲート（INV-3 / INV-4）
        when (val decision = gate.check(descriptor.apiId, descriptor.tier)) {
            is GateDecision.Allowed -> Unit
            is GateDecision.Denied -> {
                securityEvents.log(
                    type = SecurityEventEntity.Type.PERMISSION_VIOLATION,
                    entryId = ctx.entryId,
                    revisionId = ctx.revisionId,
                    detail = "api=${descriptor.apiId} reason=${decision.reason.name}",
                )
                auditSink.record(
                    descriptor.apiId,
                    descriptor.tier.level,
                    EMPTY_DIGEST,
                    "",
                    BridgeCallLogEntity.RESULT_DENIED,
                )
                throw MuseError.permissionDenied("${descriptor.apiId} is not approved")
            }
        }
        // (2) レート制限（api_id 単位）
        rateLimiter.acquire(descriptor.apiId, descriptor.rateLimit)
        // (3) 実行回数の上限（全体 / Tier 2）
        ctx.countBridgeCall(descriptor.tier.level)
        val digest = digestArgs(args)
        val summary = summarize(args)
        return try {
            val result = descriptor.handler.invoke(ctx, args)
            auditSink.record(descriptor.apiId, descriptor.tier.level, digest, summary, BridgeCallLogEntity.RESULT_OK)
            normalizeReturn(result)
        } catch (e: MuseException) {
            val result = if (e.code == MuseError.E_RATE_LIMITED) {
                BridgeCallLogEntity.RESULT_RATE_LIMITED
            } else {
                BridgeCallLogEntity.RESULT_ERROR
            }
            auditSink.record(descriptor.apiId, descriptor.tier.level, digest, summary, result)
            throw e
        } catch (e: Throwable) {
            auditSink.record(descriptor.apiId, descriptor.tier.level, digest, summary, BridgeCallLogEntity.RESULT_ERROR)
            throw MuseError.fromThrowable(e)
        }
    }

    /** JS に返せる型だけを許可する（fail-closed）。 */
    private fun normalizeReturn(value: Any?): Any? = when (value) {
        null, is Boolean, is Int, is Long, is Double, is Float, is String -> value
        is List<*> -> value.map { normalizeReturn(it) }
        is Map<*, *> -> value.entries.associate { (k, v) ->
            val key = k as? String ?: throw MuseError.internalError("non-string map key")
            key to normalizeReturn(v)
        }
        else -> throw MuseError.internalError("unsupported return type")
    }

    /** 引数の型シグネチャの SHA-256（監査用。値そのものは保存しない: INV-8）。 */
    private fun digestArgs(args: List<Any?>): String {
        val text = args.joinToString("|") { it?.javaClass?.simpleName ?: "null" }
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** 引数のサマリ（INV-8: 文字列は 48 文字まで、値の全文は残さない）。 */
    private fun summarize(args: List<Any?>): String =
        args.joinToString(", ") { value ->
            when (value) {
                is String -> value.take(48)
                is Number, is Boolean -> value.toString()
                is Map<*, *> -> "{..${value.size}}"
                is List<*> -> "[..${value.size}]"
                null -> "null"
                else -> value.javaClass.simpleName
            }
        }.take(BridgeCallLogEntity.MAX_SUMMARY_CHARS)

    /**
     * QuickJs へのバインディング実装。
     *
     * `Muse.<ns>.<fn>` を組み立て、[commit] で 1 回だけ QuickJS へ注入する。
     */
    private inner class QuickJsBindingTarget(
        private val quickJs: QuickJs,
    ) : SandboxBindingTarget {

        /** namespace（null は Muse 直下）。 */
        private val namespaces = sortedMapOf<String, MutableList<BoundFunction>>()

        private val rootFunctions = mutableListOf<BoundFunction>()

        private var jsContext: Map<String, Any?> = emptyMap()

        private inner class BoundFunction(
            val name: String,
            val isAsync: Boolean,
            val invoke: suspend (List<Any?>) -> Any?,
        )

        override fun defineFunction(
            namespace: String?,
            function: String,
            isAsync: Boolean,
            invoke: suspend (args: List<Any?>) -> Any?,
        ) {
            val bound = BoundFunction(function, isAsync, invoke)
            if (namespace == null) {
                rootFunctions += bound
            } else {
                namespaces.getOrPut(namespace) { mutableListOf() } += bound
            }
        }

        override fun defineContext(ctx: Map<String, Any?>) {
            jsContext = ctx
        }

        /** `Muse` を 1 回だけ定義する（freeze 前に呼ぶ）。 */
        suspend fun commit() {
            val snapshot = namespaces.mapValues { it.value.toList() }
            val rootSnapshot = rootFunctions.toList()
            val context = jsContext
            quickJs.define("Muse") {
                // Muse.ctx（設計書 §3.1）: 読み取り専用・deep-freeze。null 値は公開しない。
                define("ctx") { defineMap(context) }
                // 設計書 §3.3 の `sleep` は Muse 直下の関数
                rootSnapshot.forEach { fn -> defineFunctionBinding(fn) }
                snapshot.forEach { (namespaceName, functions) ->
                    define(namespaceName) {
                        functions.forEach { fn -> defineFunctionBinding(fn) }
                    }
                }
            }
        }

        /**
         * [BoundFunction] を DSL へ写す（SAM 明示でオーバーロードの曖昧さを避ける）。
         *
         * ASSUMPTION: `isAsync = false` のブリッジ（log.* / time.* / device.* 等）のハンドラは
         * 中断しない（DB・ネットワーク・delay を呼ばない）契約とし、[runBlocking] で同一スレッド上で
         * 直接実行する。中断した場合は実行スレッドを塞ぐため、同期 API の実装で suspend を呼ばないこと。
         * この契約は ApiIdTable の Tier 0 同期 API の実装（LogcatScriptLogSink 等）で守られている。
         */
        private fun ObjectBindingScope.defineFunctionBinding(fn: BoundFunction) {
            if (fn.isAsync) {
                asyncFunction(fn.name, AsyncFunctionBinding { args -> fn.invoke(args.toList()) })
            } else {
                function(fn.name, FunctionBinding { args -> runBlocking { fn.invoke(args.toList()) } })
            }
        }

        /**
         * Map を JS オブジェクトとして定義する（キーは読み取り専用・列挙可）。
         *
         * ASSUMPTION: `Muse.ctx` に null を入れない（null はキー自体を省略する）。
         */
        private fun ObjectBindingScope.defineMap(map: Map<String, Any?>) {
            map.forEach { (key, value) ->
                when (value) {
                    null -> Unit
                    is Map<*, *> -> {
                        @Suppress("UNCHECKED_CAST")
                        val nested = value as Map<String, Any?>
                        define(key) { defineMap(nested) }
                    }
                    else -> property<Any?>(key) {
                        writable = false
                        configurable = false
                        enumerable = true
                        getter { value }
                    }
                }
            }
        }
    }

    /**
     * サンドボックス本体（実行・破棄）。
     */
    class Sandbox internal constructor(
        private val quickJs: QuickJs,
        /** 注入した api_id（監査・表示用）。 */
        val installedApiIds: Set<String>,
        val ctx: ExecutionContext,
    ) {
        /**
         * JS を評価する（トップレベル await 可）。
         *
         * @param code 検証済みのコード（INV-1: この文字列以外を評価しない）
         */
        suspend fun evaluate(code: String): SandboxResult {
            val result = withTimeoutOrNull(ctx.timeoutMillis + SHUTDOWN_GRACE_MILLIS) {
                try {
                    // 設計書 §3.1: スクリプト全文を async 関数本体として実行（トップレベル await 可）。
                    // 戻り値は無視する。
                    quickJs.evaluate<Any?>(code, filename = "script.js", asModule = false)
                    SandboxResult.Completed
                } catch (e: CancellationException) {
                    // withTimeout による打ち切りは握り潰さず、上の withTimeoutOrNull に判定させる
                    throw e
                } catch (e: Throwable) {
                    SandboxResult.Failed(e)
                }
            }
            if (result == null) {
                // ネイティブ側の評価を確実に止める（無限ループ対策）
                runCatching { quickJs.interruptEvaluation() }
                return SandboxResult.TimedOut
            }
            return result
        }

        /** 資源の解放（必ず呼ぶ）。二重 close は無視する。 */
        fun dispose() {
            runCatching { quickJs.close() }
        }

        val bridgeCallCount: Int get() = ctx.bridgeCallCount
    }

    /** 1 回の評価の結果。 */
    sealed interface SandboxResult {
        /** 正常終了（戻り値は破棄: §3.1）。 */
        data object Completed : SandboxResult

        /** タイムアウト。 */
        data object TimedOut : SandboxResult

        /** JS 例外。 */
        data class Failed(val error: Throwable?) : SandboxResult
    }

    companion object {
        /** 設計書 §3.1: QuickJS memoryLimit 32MB。 */
        const val MEMORY_LIMIT_BYTES = 32L * 1024 * 1024

        /** 設計書 §3.1: スタック 512KB。 */
        const val STACK_SIZE_BYTES = 512L * 1024

        /** interrupt 後に評価が戻るまでの猶予。 */
        private const val SHUTDOWN_GRACE_MILLIS = 2_000L

        private const val EMPTY_DIGEST = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

        /** 名前空間の deep-freeze（設計書 §3.1）。 */
        private const val FREEZE_SCRIPT = """
            (function () {
              function deepFreeze(o) {
                if (o && (typeof o === 'object' || typeof o === 'function')) {
                  Object.getOwnPropertyNames(o).forEach(function (k) { deepFreeze(o[k]); });
                  Object.freeze(o);
                }
                return o;
              }
              if (typeof Muse !== 'undefined') { deepFreeze(Muse); }
            })();
        """
    }
}
