// ASSUMPTION: 設計書 §1.5 / §2.5 の設定値の境界を検証する（DataStore / Keystore は起動しない）。
//             暗号化そのもの（AES-GCM）は実機（instrumented）で確認する（FACT-CHECK-NEEDED）。
//             ここでは設定の既定値と「同期可能」の判定条件だけを固定する。
package app.muse.runtime.sync

import app.muse.runtime.data.settings.SyncSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncSettingsRulesTest {

    @Test
    fun `同期間隔の下限は15分`() {
        assertEquals(15, SyncSettings.MIN_INTERVAL_MINUTES)
    }

    @Test
    fun `同期間隔の上限は24時間`() {
        assertEquals(1440, SyncSettings.MAX_INTERVAL_MINUTES)
    }

    @Test
    fun `既定の同期間隔は1時間`() {
        assertEquals(60, SyncSettings.DEFAULT_INTERVAL_MINUTES)
    }

    @Test
    fun `共有シークレットの最小長は32`() {
        assertEquals(32, SyncSettings.MIN_SECRET_LENGTH)
    }

    @Test
    fun `設定が揃うまで同期しない`() {
        val config = app.muse.runtime.data.settings.SyncConfig(
            enabled = true,
            intervalMinutes = 60,
            gasUrl = null,
            hasSharedSecret = false,
        )
        assertTrue(!config.isReady)
    }

    @Test
    fun `URL と有効化が揃えば同期可能`() {
        val config = app.muse.runtime.data.settings.SyncConfig(
            enabled = true,
            intervalMinutes = 60,
            gasUrl = "https://script.google.com/macros/s/x/exec",
            hasSharedSecret = true,
        )
        assertTrue(config.isReady)
    }
}
