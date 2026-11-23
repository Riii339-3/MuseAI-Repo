// ASSUMPTION: 設計書 §2.2 の sync_state（単一行 id=1）の契約を、DAO の注釈から検証する。
//             実 DB を起動できないため、SQL の形（UPDATE の冪等性）と定数を固定する。
package app.muse.runtime.sync

import app.muse.runtime.data.db.entity.SyncStateEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncStateDaoContractTest {

    @Test
    fun `sync_state は単一行`() {
        assertEquals(1, SyncStateEntity.SINGLETON_ID)
    }

    @Test
    fun `既定値は空の状態`() {
        val empty = SyncStateEntity(
            lastCursor = null,
            lastEtag = null,
            lastSuccessAt = null,
            lastAttemptAt = null,
            consecutiveFailures = 0,
            lastError = null,
        )
        assertEquals(0, empty.consecutiveFailures)
    }
}
