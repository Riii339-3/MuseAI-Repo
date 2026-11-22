// ASSUMPTION: quickjs-kt のバインディングは JS の値を Kotlin 側で
//   null / Boolean / Int / Long / Double / String / List<*> / Map<String,*> / JsObject
//   として渡す（公式 README と builtinTypes.kt の型写像で確認）。
//   このファイルは「JS から来た値を信用しない」ための読み取りヘルパーで、
//   型・範囲・長さの検証を行い、違反は必ず MuseError.invalidArg にする（INV-4）。
// ASSUMPTION: 数値は Int / Long / Double のいずれでも来るため、Long が必要な場面では
//   整数値のみを受け付け（小数は E_INVALID_ARG）、範囲外は拒否する。
package app.muse.runtime.bridge

/**
 * JS から渡る値の読み取り。
 *
 * ここでは「型の取り出し」だけを行い、業務上の上限（件数・文字数）は各 ApiDescriptor が検証する。
 */
object JsArgs {

    /** 引数配列を位置指定で読む。 */
    class Reader(private val args: List<Any?>) {

        fun size(): Int = args.size

        fun raw(index: Int): Any? = args.getOrNull(index)

        /** 文字列。null/未指定は [required] が false なら null。 */
        fun string(index: Int, name: String, required: Boolean = true, maxChars: Int = Int.MAX_VALUE): String? {
            val value = args.getOrNull(index)
            if (value == null) {
                if (required) throw MuseError.invalidArg("$name is required")
                return null
            }
            if (value !is String) throw MuseError.invalidArg("$name must be a string")
            if (value.length > maxChars) throw MuseError.invalidArg("$name is too long")
            return value
        }

        /** 真偽値。 */
        fun boolean(index: Int, name: String, required: Boolean = true): Boolean? {
            val value = args.getOrNull(index)
            if (value == null) {
                if (required) throw MuseError.invalidArg("$name is required")
                return null
            }
            return value as? Boolean ?: throw MuseError.invalidArg("$name must be a boolean")
        }

        /** 整数（Long）。小数・範囲外・非数値は E_INVALID_ARG。 */
        fun long(index: Int, name: String, required: Boolean = true, range: LongRange? = null): Long? {
            val value = args.getOrNull(index) ?: run {
                if (required) throw MuseError.invalidArg("$name is required")
                return null
            }
            val asLong = toLongOrNull(value) ?: throw MuseError.invalidArg("$name must be an integer")
            if (range != null && asLong !in range) throw MuseError.invalidArg("$name is out of range")
            return asLong
        }

        /** 整数（Int）。 */
        fun int(index: Int, name: String, required: Boolean = true, range: IntRange? = null): Int? {
            val value = long(index, name, required) ?: return null
            if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) throw MuseError.invalidArg("$name is out of range")
            val asInt = value.toInt()
            if (range != null && asInt !in range) throw MuseError.invalidArg("$name is out of range")
            return asInt
        }

        /** 文字列配列（最大 [maxItems] 件）。 */
        fun stringList(index: Int, name: String, maxItems: Int, required: Boolean = true): List<String>? {
            val value = args.getOrNull(index) ?: run {
                if (required) throw MuseError.invalidArg("$name is required")
                return null
            }
            if (value !is List<*>) throw MuseError.invalidArg("$name must be an array")
            if (value.size > maxItems) throw MuseError.invalidArg("$name has too many items")
            return value.mapIndexed { i, item ->
                item as? String ?: throw MuseError.invalidArg("$name[$i] must be a string")
            }
        }

        /** オブジェクト（Map）。 */
        fun objectMap(index: Int, name: String, required: Boolean = true): Map<String, Any?>? {
            val value = args.getOrNull(index) ?: run {
                if (required) throw MuseError.invalidArg("$name is required")
                return null
            }
            @Suppress("UNCHECKED_CAST")
            return value as? Map<String, Any?> ?: throw MuseError.invalidArg("$name must be an object")
        }
    }

    /** JS の数値を Long に変換する。小数・NaN・Infinity は null。 */
    fun toLongOrNull(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        is Double -> if (value.isFinite() && value == Math.floor(value) && Math.abs(value) <= 9.0e15) value.toLong() else null
        is Float -> if (value.isFinite() && value == Math.floor(value.toDouble())) value.toLong() else null
        is String -> value.toLongOrNull()
        else -> null
    }

    /** JS の数値を Int に変換する（範囲外は null）。 */
    fun toIntOrNull(value: Any?): Int? {
        val asLong = toLongOrNull(value) ?: return null
        if (asLong < Int.MIN_VALUE || asLong > Int.MAX_VALUE) return null
        return asLong.toInt()
    }
}
