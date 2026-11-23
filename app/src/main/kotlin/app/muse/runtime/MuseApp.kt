// ASSUMPTION: 設計書 §1.3 のとおり Application は初期化の入口を持つ。
//             P6 では AppContainer（手動 DI）をここで 1 回だけ作り、
//             [RuntimeBridgeHolder] に本物の [AppRuntimeBridge] を登録する。
// ASSUMPTION: 受信機は Application より先に呼ばれることがあるため、ファクトリの登録は
//             onCreate 内で同期的に行う。重い初期化（DB・QuickJS）は遅延（by lazy）で、
//             実際に使う瞬間まで走らない。
// ASSUMPTION: 常駐の整備（アラーム・周期ジョブ・サービス起動）はメインスレッドを
//             ブロックしないようコルーチンで行う。
// INV-8: ログに GAS URL・共有シークレット・コード全文・画面テキストを出さない。
package app.muse.runtime

import android.app.Application
import android.util.Log
import app.muse.runtime.platform.RuntimeBridgeFactory
import app.muse.runtime.platform.RuntimeBridgeHolder
import app.muse.runtime.platform.RuntimeLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Muse Runtime の Application エントリポイント。
 */
class MuseApp : Application() {

    /** プロセス内の合成根（遅延初期化）。 */
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        val created = AppContainer(this)
        container = created
        // 受信機・Worker・サービスはここから本物の実行系を引く（P5 の契約）
        RuntimeBridgeHolder.install(
            RuntimeBridgeFactory { AppRuntimeBridge(created) },
        )
        appScope.launch {
            runCatching { RuntimeLifecycle.ensureRunning(this@MuseApp) }
                .onFailure { Log.w(TAG, "startup failed: ${it.javaClass.simpleName}") }
        }
        Log.i(TAG, "MuseApp started")
    }

    override fun onTerminate() {
        // ASSUMPTION: 実機では呼ばれない（エミュレータのみ）。リソース解放はプロセス終了に任せる。
        super.onTerminate()
    }

    private companion object {
        const val TAG = "MuseApp"
    }
}
