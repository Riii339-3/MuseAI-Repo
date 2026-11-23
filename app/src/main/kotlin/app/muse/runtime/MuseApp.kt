// ASSUMPTION: 設計書 §1.3 のとおり Application は初期化の入口を持つ。
//             P5 では「常駐の整備（アラーム・周期ジョブ・サービス起動）」までを行い、
//             AppContainer（設計書 §1.2 の手動DI、P6）の組み立ては差し込まれた
//             [RuntimeBridgeFactory] に委譲する。
// ASSUMPTION: 起動処理はメインスレッドをブロックしない（CoroutineScope で 1 回だけ）。
//             受信機から先に RuntimeBridgeHolder.get() が呼ばれた場合も動くよう、
//             ファクトリの登録だけは Application.onCreate で同期的に行う。
// INV-8: ログに GAS URL・共有シークレット・コード全文・画面テキストを出さない。
package app.muse.runtime

import android.app.Application
import android.util.Log
import app.muse.runtime.platform.RuntimeBridgeHolder
import app.muse.runtime.platform.RuntimeBridgeFactory
import app.muse.runtime.platform.RuntimeLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Muse Runtime の Application エントリポイント。
 */
class MuseApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        val factory = createRuntimeFactory()
        if (factory != null) {
            RuntimeBridgeHolder.install(factory)
        }
        appScope.launch {
            runCatching { RuntimeLifecycle.ensureRunning(this@MuseApp) }
                .onFailure { Log.w(TAG, "startup failed: ${it.javaClass.simpleName}") }
        }
        Log.i(TAG, "MuseApp started")
    }

    /**
     * 実行系のファクトリ。
     *
     * ASSUMPTION: P5 では `null`（未実装）。P6 の AppContainer 実装時にここを差し替え、
     *             `RuntimeBridgeHolder` に登録する。未登録時の受信機は
     *             [app.muse.runtime.platform.UninitializedRuntime] で安全に何もしない。
     */
    private fun createRuntimeFactory(): RuntimeBridgeFactory? = null

    private companion object {
        const val TAG = "MuseApp"
    }
}
