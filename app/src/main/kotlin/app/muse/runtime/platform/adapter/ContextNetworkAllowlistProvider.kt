// ASSUMPTION: 設計書 §3.5 の `networkAllowlist` は [ExecutionContext.networkAllowlist] に載る
//             （検証で 1 回だけ読んだ manifest 由来 = INV-1）。HttpApi は
//             `NetworkAllowlistProvider`（同期の fun interface）で受け取るため、
//             実行文脈からそのまま取り出すアダプタを置く。
// INV-10: ここが http の allowlist の唯一の供給経路。ctx 以外から広げられない。
package app.muse.runtime.platform.adapter

import app.muse.runtime.bridge.tier2.NetworkAllowlistProvider
import app.muse.runtime.engine.ExecutionContext

/**
 * 実行文脈（承認済み manifest）から allowlist を供給する（設計書 §3.5）。
 */
object ContextNetworkAllowlistProvider : NetworkAllowlistProvider {
    override fun allowlistFor(ctx: ExecutionContext): Set<String> = ctx.networkAllowlist
}
