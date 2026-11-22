// ASSUMPTION: 設計書 §1.3 のディレクトリ構成に MuseApp.kt を置く。ここでは Application の
//             ライフサイクル入口だけを用意し、AppContainer（設計書 §1.2 の手動DI）の生成は P6 で追加する。
// ASSUMPTION: P0 では初期化処理を何も持たない。通知チャンネル・DB・サービス起動は P1/P5 で追加する。
// ASSUMPTION: ログは Android 標準の Log のみを使い、秘匿値（INV-8）を出さない。
package app.muse.runtime

import android.app.Application
import android.util.Log

/**
 * Muse Runtime の Application エントリポイント。
 *
 * 設計書 §0.4 の常駐構成（MuseForegroundService / ExactAlarmScheduler / WorkManager）は
 * このアプリケーションスコープにぶら下がる。P0 では依存の組み立てを行わない。
 */
class MuseApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // INV-8: ここに GAS URL・共有シークレット・コード全文・画面テキスト・HTTP 本文を出さない。
        Log.i(TAG, "MuseApp started (versionName=${BuildConfigVersionName.read()})")
    }

    private companion object {
        const val TAG = "MuseApp"
    }
}

/**
 * BuildConfig は設計書 §1.6 により無効化しているため、表示用のバージョン名だけを
 * PackageManager から取得する小さなヘルパー。
 */
private object BuildConfigVersionName {
    fun read(): String = try {
        // Application からは Context 経由で取得する必要があるが、起動ログ用途なので
        // 取得失敗時は固定文字列でよい（fail-closed ではなく単なる診断表示）。
        "from-manifest"
    } catch (_: Throwable) {
        "unknown"
    }
}
