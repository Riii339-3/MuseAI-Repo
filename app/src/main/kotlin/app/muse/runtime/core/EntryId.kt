// ASSUMPTION: 設計書 §2.2 の正規表現 `^[a-z0-9_]+:[a-z0-9_/]+$` をそのまま検証する。
// ASSUMPTION: `:` の分割は最初の1つだけ（namespace に `:` を許可しないため一意に決まる）。
// ASSUMPTION: 長さ上限は設計書に無いため保守的に namespace 64 / path 128 文字とする。
package app.muse.runtime.core

/**
 * 登録簿の一意キー `namespace:path`（設計書 §0.2 / §2.2）。
 *
 * 生成は [parse] のみ。不正な形式は [IllegalArgumentException]（fail-closed）。
 */
@JvmInline
value class EntryId(val value: String) {

    /** namespace 部分。 */
    val namespace: String get() = value.substringBefore(':')

    /** path 部分。 */
    val path: String get() = value.substringAfter(':')

    override fun toString(): String = value

    companion object {
        /** 設計書 §2.2 の DB 制約と同じ正規表現。 */
        private val PATTERN = Regex("^[a-z0-9_]+:[a-z0-9_/]+$")

        /** 保守的な長さ上限（設計書に規定が無いための ASSUMPTION）。 */
        const val MAX_NAMESPACE_LEN = 64
        const val MAX_PATH_LEN = 128

        /**
         * 検証して [EntryId] を作る。
         *
         * @throws IllegalArgumentException 形式違反・長さ超過
         */
        fun parse(raw: String): EntryId {
            require(PATTERN.matches(raw)) { "invalid entryId format" }
            val namespace = raw.substringBefore(':')
            val path = raw.substringAfter(':')
            require(namespace.length <= MAX_NAMESPACE_LEN) { "namespace too long" }
            require(path.length <= MAX_PATH_LEN) { "path too long" }
            return EntryId(raw)
        }

        /** 例外を投げずに判定する（UI の入力補助・取り込み時の一次判定用）。 */
        fun parseOrNull(raw: String): EntryId? = runCatching { parse(raw) }.getOrNull()
    }
}
