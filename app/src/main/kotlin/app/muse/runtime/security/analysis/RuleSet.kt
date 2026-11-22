// ASSUMPTION: 設計書 §4.3 の表をそのままデータ化する。判定ロジックは StaticAnalyzer、
//             ここは「何を禁止するか」の宣言だけを持つ（変更は version の更新を伴う）。
// ASSUMPTION: R023 の「識別子内の非ASCII」は、正規表現でなく文字単位の走査で判定する
//             （文字列リテラル・コメント内の日本語は許可する）。
// ASSUMPTION: RuleSet の version は「解析結果の互換性識別子」。設計書 §4.6 の
//             「RuleSet.version が上がったら既存 ACTIVE を全件再解析」に使う。
package app.muse.runtime.security.analysis

/**
 * 静的解析のルール定義（設計書 §4.3）。
 */
object RuleSet {

    /** このルールセットのバージョン。ルールを変えたら必ず上げる（設計書 §4.6）。 */
    const val VERSION: Int = 1

    /** 設計書 §4.3 のルール ID。 */
    object Rules {
        const val R001_SIZE_OR_SYNTAX = "R001"
        const val R010_API_DETECT = "R010"
        const val R011_UNKNOWN_API = "R011"
        const val R012_MUSE_ALIAS = "R012"
        const val R020_DYNAMIC_CODE = "R020"
        const val R021_GLOBAL_ESCAPE = "R021"
        const val R022_COMPUTED_MEMBER = "R022"
        const val R023_DISGUISE_CHARS = "R023"
        const val R040_DECLARATION_DIFF = "R040"
    }

    /** R020: 動的コード生成・評価。 */
    val FORBIDDEN_IDENTIFIERS: Set<String> = setOf(
        "eval",
        "Function",
        "require",
        "importScripts",
    )

    /** R021: グローバル脱出・プロトタイプ操作。 */
    val FORBIDDEN_GLOBALS: Set<String> = setOf(
        "globalThis",
        "window",
        "self",
        "Reflect",
        "Proxy",
        "with",
        "__proto__",
        "Object.getPrototypeOf",
        "Object.setPrototypeOf",
        "Object.defineProperty",
        "Object.defineProperties",
    )

    /** R012: Muse を値として使うことを示すキーワード（代入・分割代入・引数渡し）。 */
    val MUSE_ALIAS_FORBIDDEN_KEYWORDS: Set<String> = setOf(
        "const",
        "let",
        "var",
        "function",
    )

    /** 擬似権限の接頭辞（トリガー種別）。 */
    const val TRIGGER_PERMISSION_PREFIX = "trigger:"

    /** R023: 双方向制御文字。 */
    val BIDI_CONTROL_CHARS: Set<Char> = setOf(
        '\u202A', '\u202B', '\u202C', '\u202D', '\u202E',
        '\u2066', '\u2067', '\u2068', '\u2069',
    )

    /** R023: ゼロ幅文字。 */
    val ZERO_WIDTH_CHARS: Set<Char> = setOf(
        '\u200B', '\u200C', '\u200D', '\u2060', '\uFEFF',
    )

    /** 1 実行あたりのコード上限（設計書 §2.2: 256KB）。 */
    const val MAX_CODE_BYTES: Int = 256 * 1024
}
