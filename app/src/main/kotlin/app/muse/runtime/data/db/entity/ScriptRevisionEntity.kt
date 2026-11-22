// ASSUMPTION: 設計書 §2.2 の全列を実装する。`status` は TEXT（ScriptStatus.name）、
//             `required_tier` / `approved_tier` は INTEGER（Tier.level）。
// ASSUMPTION: 制約 UNIQUE(entry_id, bundle_sha256) / UNIQUE(entry_id, revision_no) と INDEX(status) を
//             Room の @Index(unique = true) で宣言する。
// ASSUMPTION: 「status=ACTIVE なら approved_* がすべて非NULL」はリポジトリ層の
//             activateRevision() トランザクションで強制する（設計書 §2.2 の注記どおり）。
package app.muse.runtime.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus

/**
 * 不変リビジョン（設計書 §2.2 `script_revisions`）。
 *
 * コードは上書きしない。1文字でも違えば新リビジョンとして追加する（設計書 §0.1-4）。
 */
@Entity(
    tableName = "script_revisions",
    foreignKeys = [
        ForeignKey(
            entity = ScriptEntryEntity::class,
            parentColumns = ["entry_id"],
            childColumns = ["entry_id"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["entry_id", "bundle_sha256"], unique = true),
        Index(value = ["entry_id", "revision_no"], unique = true),
        Index(value = ["status"]),
        Index(value = ["entry_id"]),
    ],
)
data class ScriptRevisionEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "revision_id")
    val revisionId: Long = 0L,

    @ColumnInfo(name = "entry_id")
    val entryId: EntryId,

    /** entry 内の連番（1 起点）。 */
    @ColumnInfo(name = "revision_no")
    val revisionNo: Int,

    /** 正規化後の JS 全文（UTF-8 / 改行 LF / BOM なし / 256KB 以下）。 */
    @ColumnInfo(name = "code")
    val code: String,

    /** キーソート済み正規化 JSON。 */
    @ColumnInfo(name = "manifest_json")
    val manifestJson: String,

    /** 正規化トリガー定義（`triggers` テーブルの元データ）。 */
    @ColumnInfo(name = "triggers_json")
    val triggersJson: String,

    /** CanonicalBundle の SHA-256（hex 64文字）。 */
    @ColumnInfo(name = "bundle_sha256")
    val bundleSha256: String,

    /** 検出 API・禁止構文・警告。 */
    @ColumnInfo(name = "analysis_json")
    val analysisJson: String,

    /** 0..2（使用 API とトリガーの最大）。 */
    @ColumnInfo(name = "required_tier")
    val requiredTier: Int,

    /** api_id の昇順配列 JSON。 */
    @ColumnInfo(name = "required_permissions_json")
    val requiredPermissionsJson: String,

    @ColumnInfo(name = "status")
    val status: ScriptStatus,

    @ColumnInfo(name = "status_reason")
    val statusReason: String?,

    /** `AUTO_TIER0` / `USER_BIOMETRIC` / `USER_DEVICE_CREDENTIAL`。 */
    @ColumnInfo(name = "approval_kind")
    val approvalKind: String?,

    /** 承認された最大 Tier。 */
    @ColumnInfo(name = "approved_tier")
    val approvedTier: Int?,

    /** 承認された api_id 配列 JSON（実行時ゲートの基準: INV-3）。 */
    @ColumnInfo(name = "approved_permissions_json")
    val approvedPermissionsJson: String?,

    /** 承認時点で再計算したハッシュ（hex 64文字）。 */
    @ColumnInfo(name = "approved_bundle_sha256")
    val approvedBundleSha256: String?,

    /** Keystore HMAC-SHA256（base64）。 */
    @ColumnInfo(name = "approved_mac")
    val approvedMac: String?,

    @ColumnInfo(name = "approved_at")
    val approvedAt: Long?,

    /** Tier 2 のみ。既定は承認から90日。 */
    @ColumnInfo(name = "approval_expires_at")
    val approvalExpiresAt: Long?,

    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long,
) {
    companion object {
        /** 設計書 §2.2: code は 256KB 以下。 */
        const val MAX_CODE_BYTES = 256 * 1024

        const val APPROVAL_KIND_AUTO_TIER0 = "AUTO_TIER0"
        const val APPROVAL_KIND_USER_BIOMETRIC = "USER_BIOMETRIC"
        const val APPROVAL_KIND_USER_DEVICE_CREDENTIAL = "USER_DEVICE_CREDENTIAL"
    }
}
