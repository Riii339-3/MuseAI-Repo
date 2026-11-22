// ASSUMPTION: 設計書 §2.3 の遷移図に無い遷移は作らない（例: FETCHED -> REVOKED は許可しない。
//             取得直後の解析は Ingestor 内で同期的に完了するため、削除は解析結果に対して適用する）。
// ASSUMPTION: 遷移の「実行者」を [Actor] で限定する。ACTIVE へ遷移できるのは
//             ApprovalManager（Tier0 は Ingestor）だけであり、INV-7 を型で表現する。
package app.muse.runtime.core

/**
 * リビジョン状態の遷移表（設計書 §2.3）。
 *
 * - 許可されていない遷移は [IllegalStatusTransitionException]。
 * - 同じ状態への遷移（自己遷移）は常に不許可。
 * - ACTIVE への遷移は [Actor.INGESTOR]（Tier 0 自動承認）または [Actor.APPROVAL_MANAGER]（端末認証）だけ。
 *
 * INV-7: このクラスを経由せず `status` を書かない。DB 更新は `ScriptRevisionDao` の
 * 条件付き更新（CAS）だけを使い、呼び出し前にここで検証する。
 */
object StatusMachine {

    /**
     * 遷移の実行者。
     *
     * - [INGESTOR]: 同期・取り込み（解析結果の反映、Tier0 自動承認、置換、リモート削除）。
     * - [APPROVAL_MANAGER]: 承認・拒否・取消・再承認。
     * - [RUNTIME_GUARD]: 実行時プリフライト（ハッシュ/MAC 不一致、権限違反、期限検出）。
     * - [SYSTEM]: RuleSet バージョン更新に伴う全件再解析などの保守処理。
     */
    enum class Actor {
        INGESTOR,
        APPROVAL_MANAGER,
        RUNTIME_GUARD,
        SYSTEM,
    }

    /** 遷移を許可する実行者。null は「その遷移自体が存在しない」。 */
    private fun allowedActors(from: ScriptStatus, to: ScriptStatus): Set<Actor>? = when (from) {
        ScriptStatus.FETCHED -> when (to) {
            ScriptStatus.REJECTED_STATIC -> setOf(Actor.INGESTOR)
            // Tier 0 の自動承認のみ。Tier 1 以上は PENDING_APPROVAL を経る。
            ScriptStatus.ACTIVE -> setOf(Actor.INGESTOR)
            ScriptStatus.PENDING_APPROVAL -> setOf(Actor.INGESTOR)
            else -> null
        }

        ScriptStatus.PENDING_APPROVAL -> when (to) {
            ScriptStatus.ACTIVE -> setOf(Actor.APPROVAL_MANAGER)
            ScriptStatus.REJECTED_USER -> setOf(Actor.APPROVAL_MANAGER)
            // 同じ entry に新リビジョンが到着した（古い承認を防ぐ）。
            ScriptStatus.SUPERSEDED -> setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER)
            ScriptStatus.REVOKED -> setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER)
            else -> null
        }

        ScriptStatus.ACTIVE -> when (to) {
            ScriptStatus.SUSPENDED -> setOf(Actor.RUNTIME_GUARD, Actor.SYSTEM)
            ScriptStatus.EXPIRED -> setOf(Actor.RUNTIME_GUARD, Actor.SYSTEM)
            // 新リビジョンの ACTIVE 化に伴う置換。
            ScriptStatus.SUPERSEDED -> setOf(Actor.APPROVAL_MANAGER, Actor.INGESTOR)
            ScriptStatus.REVOKED -> setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER)
            else -> null
        }

        ScriptStatus.SUSPENDED -> when (to) {
            // 再承認（現在の DB 内容を再表示して再ハッシュ）。
            ScriptStatus.ACTIVE -> setOf(Actor.APPROVAL_MANAGER)
            ScriptStatus.REVOKED -> setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER)
            else -> null
        }

        ScriptStatus.EXPIRED -> when (to) {
            // 再承認。
            ScriptStatus.ACTIVE -> setOf(Actor.APPROVAL_MANAGER)
            ScriptStatus.REVOKED -> setOf(Actor.INGESTOR, Actor.APPROVAL_MANAGER)
            else -> null
        }

        // 終端状態（設計書 §2.3 の「終端」注記）。ここから出る遷移は存在しない。
        ScriptStatus.REJECTED_STATIC,
        ScriptStatus.REJECTED_USER,
        ScriptStatus.SUPERSEDED,
        ScriptStatus.REVOKED,
        -> null
    }

    /** 遷移可能か。 */
    fun canTransition(from: ScriptStatus, to: ScriptStatus, actor: Actor): Boolean {
        if (from == to) return false
        return actor in (allowedActors(from, to) ?: return false)
    }

    /** 遷移を検証し、許可されない場合は例外。 */
    fun requireTransition(from: ScriptStatus, to: ScriptStatus, actor: Actor) {
        if (!canTransition(from, to, actor)) {
            throw IllegalStatusTransitionException(from, to, actor)
        }
    }

    /** [from] から到達し得る状態（表示・テスト用）。 */
    fun reachableFrom(from: ScriptStatus): Set<ScriptStatus> =
        ScriptStatus.entries.filter { it != from && allowedActors(from, it) != null }.toSet()

    /** [to] へ遷移してよい実行者（存在しない遷移なら空集合）。 */
    fun actorsFor(from: ScriptStatus, to: ScriptStatus): Set<Actor> =
        if (from == to) emptySet() else allowedActors(from, to).orEmpty()

    /** ACTIVE への遷移を許される実行者か（INV-7 の表明）。 */
    fun canActivate(actor: Actor): Boolean =
        actor == Actor.INGESTOR || actor == Actor.APPROVAL_MANAGER
}

/** 設計書 §2.3 の遷移表に反する遷移を試みた。 */
class IllegalStatusTransitionException(
    val from: ScriptStatus,
    val to: ScriptStatus,
    val actor: StatusMachine.Actor,
) : IllegalStateException(
    "illegal status transition: ${from.name} -> ${to.name} by ${actor.name}",
)
