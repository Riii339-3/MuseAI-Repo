// ASSUMPTION: 設計書 §3.1 の「承認済み api_id だけを注入」「deep-freeze」「console.log は Muse.log.info の別名」
//             「Muse.ctx は読み取り専用」を実装する。
// ASSUMPTION: 注入後に [SandboxBindingTarget] を commit し、1 つの `Muse` オブジェクトへまとめてから freeze する
//             （同じ名前を複数回 define すると上書きになるため、必ず 1 回で作る）。
// ASSUMPTION: 注入の失敗（定義名の衝突等）は実行全体の失敗として扱う（fail-closed）。
package app.muse.runtime.bridge

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.core.registry.BridgeRegistry
import app.muse.runtime.core.registry.SandboxBindingTarget
import app.muse.runtime.engine.ExecutionContext

/**
 * ブリッジの注入（設計書 §3.1 / INV-3）。
 */
class BridgeInstaller(
    private val registry: BridgeRegistry,
) {

    /**
     * 承認済み API と `Muse.ctx` を sandbox に注入する。
     *
     * @param granted INV-3: 承認済み api_id のみ
     * @param invoke INV-4 のインターセプタ
     * @return 実際に注入した api_id（監査用）
     */
    fun install(
        sandbox: SandboxBindingTarget,
        granted: Set<String>,
        ctx: ExecutionContext,
        invoke: suspend (ApiDescriptor, List<Any?>) -> Any?,
    ): Set<String> {
        sandbox.defineContext(ctx.toJsCtx())
        return registry.installInto(sandbox, granted, ctx, invoke)
    }

    /** 承認されずに呼ばれた api_id か（静的解析と実行時の突合・監査用）。 */
    fun isApproved(granted: Set<String>, apiId: String): Boolean = apiId in granted
}
