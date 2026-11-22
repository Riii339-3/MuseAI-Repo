// ASSUMPTION: 設計書 §3.7 の最小インターフェースを実装する。`argSchema` は
//             実行時検証の「宣言」であり、実検証は各ハンドラ先頭で JsArgs により行う（INV-4）。
// ASSUMPTION: `RateLimit` は「スクリプト実行 1 回あたり」の回数制限（設計書 §3.1）。
//             時間窓（例: 通知 25 件/時、vibrate 10 回/時）は半減期方式ではなく
//             「実行開始時刻からのスライディング窓」ではなく単純な固定窓で近似せず、
//             設計書の表現どおり「スクリプトごと」の窓として [RateLimit.perMillis] を持つ。
// ASSUMPTION: `androidPermissions` は実行時に要求する Android 権限の集合。付与状況の判定は
//             ハンドラが行い、不足は E_OS_RESTRICTED を返す。
package app.muse.runtime.bridge

import app.muse.runtime.core.Tier
import app.muse.runtime.engine.ExecutionContext

/**
 * 1 つのブリッジ API の定義（設計書 §3.7）。
 *
 * INV-2: api_id → Tier の対応は [app.muse.runtime.core.registry.BridgeRegistry] の
 * この型のインスタンスだけが持つ。他の場所で api_id と Tier を対応付けない。
 *
 * @property apiId `a11y.click` のような一意キー
 * @property tier 権限段階
 * @property isAsync JS 側で Promise を返すか（`asyncFunction` で注入するか）
 * @property argSchema 引数の宣言（型・範囲・長さ）
 * @property rateLimit 実行 1 回あたりの回数制限（null は無制限）
 * @property androidPermissions 必要な Android 権限
 * @property handler 実装
 */
data class ApiDescriptor(
    val apiId: String,
    val tier: Tier,
    val isAsync: Boolean,
    val argSchema: ArgSchema,
    val rateLimit: RateLimit?,
    val androidPermissions: Set<String>,
    val handler: BridgeHandler,
) {
    init {
        require(API_ID_PATTERN.matches(apiId)) { "invalid apiId: $apiId" }
    }

    companion object {
        /**
         * `namespace.function` 形式（設計書 §3 の表記）。
         *
         * 設計書 §3.3 の `sleep` のみ 1 セグメント（`Muse.sleep`）。それ以外は `ns.fn` の 2 セグメント。
         */
        val API_ID_PATTERN = Regex("^[a-z][a-zA-Z0-9]*(\\.[a-z][a-zA-Z0-9]*)*$")
    }
}

/**
 * 引数 1 つの宣言。
 */
data class ArgSpec(
    val name: String,
    val type: ArgType,
    val required: Boolean = true,
    /** 文字列の最大文字数。 */
    val maxChars: Int? = null,
    /** 数値の範囲。 */
    val range: LongRange? = null,
    /** 配列の最大件数。 */
    val maxItems: Int? = null,
)

/** 引数の型（JS 側の値から検証する）。 */
enum class ArgType {
    STRING,
    INT,
    NUMBER,
    BOOLEAN,
    OBJECT,
    STRING_ARRAY,
}

/**
 * 引数全体の宣言。
 */
data class ArgSchema(
    /** 位置引数（順序は JS の呼び出し順）。 */
    val args: List<ArgSpec> = emptyList(),
    /** 宣言に無い余分な引数を拒否するか（既定: 拒否しない。設計書に規定が無いため寛容側に倒す）。 */
    val rejectExtraArgs: Boolean = false,
)

/**
 * レート制限（設計書 §3.1 / §3.3 の各注記）。
 *
 * @property maxCalls 窓内の最大回数
 * @property windowMillis 窓の長さ（既定は実行 1 回 = 実行中ずっと、を表す [PER_EXECUTION]）
 */
data class RateLimit(
    val maxCalls: Int,
    val windowMillis: Long = PER_EXECUTION,
) {
    companion object {
        /** スクリプト実行 1 回あたりの上限（時間窓なし）。 */
        const val PER_EXECUTION = -1L

        /** 1 分あたり。 */
        fun perMinute(maxCalls: Int): RateLimit = RateLimit(maxCalls, 60_000L)

        /** 1 時間あたり。 */
        fun perHour(maxCalls: Int): RateLimit = RateLimit(maxCalls, 3_600_000L)

        /** 1 秒あたり。 */
        fun perSecond(maxCalls: Int): RateLimit = RateLimit(maxCalls, 1_000L)
    }
}

/**
 * ブリッジ関数の実装（設計書 §3.7）。
 *
 * INV-4: 入口で必ず `PermissionGate.check` と引数検証を行う。ゲートの呼び出しは
 * [app.muse.runtime.engine.ScriptRunner] が全 API 共通で行うため、ハンドラは
 * 「ゲート済み」の前提で引数検証と本体処理だけを書く。
 */
fun interface BridgeHandler {
    suspend fun invoke(ctx: ExecutionContext, args: List<Any?>): Any?
}
