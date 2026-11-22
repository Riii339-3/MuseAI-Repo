// ASSUMPTION: 追記専用（設計書 §2.2 / INV-6）。DAO には INSERT と SELECT だけを定義する。
// ASSUMPTION: FK は張らない（監査記録は entry/revision が消えても残す）。設計書の列定義に
//             「FKなし」の明記は無いが、security_events と同じ方針を採る（§2.1 の注記に準拠）。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 承認・拒否・停止の監査履歴（設計書 §2.2 `approval_records`）。**追記専用**。
 */
@Entity(
    tableName = "approval_records",
    indices = [
        Index(value = ["entry_id"]),
        Index(value = ["revision_id"]),
        Index(value = ["decided_at"]),
    ],
)
data class ApprovalRecordEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,

    @ColumnInfo(name = "entry_id")
    val entryId: String,

    @ColumnInfo(name = "revision_id")
    val revisionId: Long,

    /** `APPROVED` `AUTO_APPROVED_TIER0` `REJECTED` `REVOKED` `SUSPENDED` `EXPIRED`。 */
    @ColumnInfo(name = "decision")
    val decision: String,

    @ColumnInfo(name = "bundle_sha256")
    val bundleSha256: String,

    @ColumnInfo(name = "tier")
    val tier: Int,

    @ColumnInfo(name = "permissions_json")
    val permissionsJson: String,

    /** `BIOMETRIC` `DEVICE_CREDENTIAL` `NONE`。 */
    @ColumnInfo(name = "auth_method")
    val authMethod: String,

    @ColumnInfo(name = "app_version_code")
    val appVersionCode: Int,

    @ColumnInfo(name = "decided_at")
    val decidedAt: Long,

    @ColumnInfo(name = "note")
    val note: String? = null,
) {
    companion object {
        const val DECISION_APPROVED = "APPROVED"
        const val DECISION_AUTO_APPROVED_TIER0 = "AUTO_APPROVED_TIER0"
        const val DECISION_REJECTED = "REJECTED"
        const val DECISION_REVOKED = "REVOKED"
        const val DECISION_SUSPENDED = "SUSPENDED"
        const val DECISION_EXPIRED = "EXPIRED"

        /** 承認以外は ACTIVE 化に使わない。 */
        const val AUTH_BIOMETRIC = "BIOMETRIC"
        const val AUTH_DEVICE_CREDENTIAL = "DEVICE_CREDENTIAL"
        const val AUTH_NONE = "NONE"
    }
}
