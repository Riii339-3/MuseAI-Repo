// ASSUMPTION: 設計書 §3.1 のエラーコード集合をそのまま列挙する。
// ASSUMPTION: JS 側には `Error` として伝播し、`name = "MuseError"`, `code = E_*` を持たせる。
//             quickjs-kt の型写像で kotlin.Error が JS の Error に変換されるため、
//             メッセージは「code: message」形式にして秘匿値を含めない（INV-8）。
// ASSUMPTION: JS に渡すメッセージには引数の実値・HTTP 本文・画面テキストを含めない。
package app.muse.runtime.bridge

/**
 * ブリッジ API が投げるエラー（設計書 §3.1）。
 *
 * @property code [Code] の文字列値
 */
class MuseException(
    val code: String,
    override val message: String,
) : RuntimeException("$code: $message")

/** エラーコードの定義（設計書 §3.1）。 */
object MuseError {

    const val E_PERMISSION_DENIED = "E_PERMISSION_DENIED"
    const val E_INVALID_ARG = "E_INVALID_ARG"
    const val E_UNAVAILABLE = "E_UNAVAILABLE"
    const val E_RATE_LIMITED = "E_RATE_LIMITED"
    const val E_TIMEOUT = "E_TIMEOUT"
    const val E_OS_RESTRICTED = "E_OS_RESTRICTED"
    const val E_NOT_FOUND = "E_NOT_FOUND"
    const val E_QUOTA = "E_QUOTA"
    const val E_INTERNAL = "E_INTERNAL"

    val all: List<String> = listOf(
        E_PERMISSION_DENIED, E_INVALID_ARG, E_UNAVAILABLE, E_RATE_LIMITED, E_TIMEOUT,
        E_OS_RESTRICTED, E_NOT_FOUND, E_QUOTA, E_INTERNAL,
    )

    fun invalidArg(message: String): MuseException = MuseException(E_INVALID_ARG, message)

    fun permissionDenied(message: String = "not approved"): MuseException =
        MuseException(E_PERMISSION_DENIED, message)

    fun unavailable(message: String): MuseException = MuseException(E_UNAVAILABLE, message)

    fun rateLimited(message: String): MuseException = MuseException(E_RATE_LIMITED, message)

    fun timeout(message: String = "operation timed out"): MuseException = MuseException(E_TIMEOUT, message)

    fun osRestricted(message: String): MuseException = MuseException(E_OS_RESTRICTED, message)

    fun notFound(message: String): MuseException = MuseException(E_NOT_FOUND, message)

    fun quota(message: String): MuseException = MuseException(E_QUOTA, message)

    fun internalError(message: String = "internal error"): MuseException = MuseException(E_INTERNAL, message)

    /** 任意の例外を MuseException に落とす（fail-closed。秘匿値は含めない）。 */
    fun fromThrowable(t: Throwable): MuseException = when (t) {
        is MuseException -> t
        else -> internalError(t.javaClass.simpleName)
    }
}
