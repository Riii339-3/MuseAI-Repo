// ASSUMPTION: Compose の画面から AppContainer を引くための最小の受け渡し。
//             DI フレームワークを使わない方針（設計書 §1.2）のため、
//             Activity は [MuseApp.container] を読み、Compose へは CompositionLocal で渡す。
//             画面側はこの型だけを知り、Context から Application を辿らない。
// INV-8: ここで秘匿値を保持しない（値は毎回 SyncSettings から取得する）。
package app.muse.runtime

import androidx.compose.runtime.compositionLocalOf

/**
 * 画面から合成根を参照するための CompositionLocal。
 *
 * ASSUMPTION: 既定値は「未初期化」を表す例外を投げるラムダにせず、null を返す。
 *             プレビューやテストでクラッシュさせないため。画面側は必ず requireContainer() を通す。
 */
val LocalAppContainer = compositionLocalOf<AppContainer?> { null }

/** 画面から合成根を取り出す（未設定は明示的なエラーにする）。必ず @Composable 内で呼ぶ。 */
@androidx.compose.runtime.Composable
fun requireContainer(): AppContainer =
    LocalAppContainer.current ?: error("AppContainer is not provided by the Activity")
