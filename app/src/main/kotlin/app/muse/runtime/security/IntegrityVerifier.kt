// ASSUMPTION: 設計書 §4.5 のプリフライト 1〜6 を実装する。順序は変えない（fail-closed）。
// ASSUMPTION: ステップ1の「DBから revision を1回だけ読み、以降再読込しない」を守るため、
//             このクラスは DB 読み取りを1回だけ行い、以降は RevisionSnapshot のメモリ上バイト列を使う（INV-1）。
// ASSUMPTION: ステップ3の期限切れ、ステップ4のハッシュ不一致、ステップ5のMAC不一致は
//             status を書き換える（EXPIRED / SUSPENDED）＋ security_events 追記まで行い、
//             その結果を Blocked で返す。status 書き換えは DAO の CAS（ACTIVE からのみ）で行う（INV-7）。
// ASSUMPTION: ステップ6の静的解析の再実行は「解析器の注入」が必須のため、[StaticAnalysisGate]
//             として抽象化し、P3 の ExecutionScheduler が実装を渡す（ここでは null = 未実施は失敗扱い）。
package app.muse.runtime.security

import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.data.db.dao.ScriptEntryDao
import app.muse.runtime.data.db.dao.ScriptRevisionDao
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.ExecutionLogEntity.Outcome
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import app.muse.runtime.data.db.entity.SecurityEventEntity
import java.util.Base64

/**
 * プリフライト検証の結果（設計書 §4.5）。
 */
sealed interface VerifyResult {

    /**
     * 実行してよい。
     *
     * INV-1: [codeUtf8] はハッシュ検証した CanonicalBundle のバイト列から直接得たもの。
     * ここから先で DB を読み直してはならない。
     */
    data class Ok(
        val revision: RevisionSnapshot,
        /** 実行に渡すコード（検証済みバンドル内の code フィールドと同じバイト列）。 */
        val codeUtf8: ByteArray,
        val granted: Set<String>,
    ) : VerifyResult {
        override fun equals(other: Any?): Boolean =
            other is Ok && revision == other.revision && granted == other.granted && codeUtf8.contentEquals(other.codeUtf8)

        override fun hashCode(): Int = 31 * (31 * revision.hashCode() + granted.hashCode()) + codeUtf8.contentHashCode()
    }

    /** 実行しない。 */
    data class Blocked(
        val outcome: String,
        val reason: String,
    ) : VerifyResult
}

/**
 * 検証時点で固定したリビジョンのスナップショット（設計書 §4.5-1）。
 */
data class RevisionSnapshot(
    val revisionId: Long,
    val entryId: String,
    val revisionNo: Int,
    val code: String,
    val manifestJson: String,
    val triggersJson: String,
    val bundleSha256Hex: String,
    val requiredTier: Int,
    val requiredPermissions: List<String>,
    val approvedTier: Int?,
    val approvedPermissions: List<String>,
    val approvedBundleSha256Hex: String?,
    val approvedMacBase64: String?,
    val approvedAt: Long?,
    val approvalExpiresAt: Long?,
    val status: ScriptStatus,
    /** CanonicalBundle を 1 回だけ構築した結果（以降 DB を読まない）。 */
    val bundle: CanonicalBundle,
) {
    companion object {
        fun from(entity: ScriptRevisionEntity): RevisionSnapshot = RevisionSnapshot(
            revisionId = entity.revisionId,
            entryId = entity.entryId.value,
            revisionNo = entity.revisionNo,
            code = entity.code,
            manifestJson = entity.manifestJson,
            triggersJson = entity.triggersJson,
            bundleSha256Hex = entity.bundleSha256,
            requiredTier = entity.requiredTier,
            requiredPermissions = JsonArrayCodec.decodeStringList(entity.requiredPermissionsJson),
            approvedTier = entity.approvedTier,
            approvedPermissions = entity.approvedPermissionsJson?.let(JsonArrayCodec::decodeStringList).orEmpty(),
            approvedBundleSha256Hex = entity.approvedBundleSha256,
            approvedMacBase64 = entity.approvedMac,
            approvedAt = entity.approvedAt,
            approvalExpiresAt = entity.approvalExpiresAt,
            status = entity.status,
            bundle = CanonicalBundle(
                entryId = entity.entryId,
                code = entity.code,
                manifestJson = entity.manifestJson,
                triggersJson = entity.triggersJson,
            ),
        )
    }
}

/**
 * 実行時検証（設計書 §4.5 / INV-1・INV-5）。
 */
interface IntegrityVerifier {
    suspend fun verify(revisionId: Long): VerifyResult
}

/**
 * ステップ6（静的解析の再実行）の抽象。
 *
 * 設計書 §4.5-6: 「検出した api_id が approved_permissions の部分集合であること、
 * 現在の RuleSet で REJECT でないこと」。ExecutionScheduler が StaticAnalyzer を用いて実装する。
 */
fun interface StaticAnalysisGate {
    /**
     * @return null なら通過、非 null なら拒否理由（秘匿値を含まない）
     */
    suspend fun recheck(snapshot: RevisionSnapshot): String?
}

/**
 * 標準実装。
 *
 * @param clock 時刻源（テスト用に差し替え可能）
 */
class DefaultIntegrityVerifier(
    private val revisionDao: ScriptRevisionDao,
    private val entryDao: ScriptEntryDao,
    private val mac: KeystoreMac,
    private val securityEvents: SecurityEventLogger,
    private val analysisGate: StaticAnalysisGate?,
    private val clock: () -> Long = System::currentTimeMillis,
) : IntegrityVerifier {

    override suspend fun verify(revisionId: Long): VerifyResult {
        // ---- 1. DB から 1 回だけ読む（以降 DB を再読込しない: INV-1）----
        val revision = revisionDao.getById(revisionId)
            ?: return block(Outcome.BLOCKED_STATUS, "revision not found")
        val snapshot = RevisionSnapshot.from(revision)
        val entry: ScriptEntryEntity = entryDao.get(revision.entryId)
            ?: return block(Outcome.BLOCKED_STATUS, "entry not found")

        // ---- 2. status == ACTIVE かつ entry.active_revision_id == revision_id ----
        if (snapshot.status != ScriptStatus.ACTIVE) {
            return block(Outcome.BLOCKED_STATUS, "status is ${snapshot.status.name}")
        }
        if (entry.activeRevisionId != revisionId) {
            return block(Outcome.BLOCKED_STATUS, "revision is not the active revision")
        }

        // ---- 3. 承認期限 ----
        val expiresAt = snapshot.approvalExpiresAt
        if (expiresAt != null && clock() >= expiresAt) {
            revisionDao.suspendFrom(
                revisionId = revisionId,
                expectedStatus = ScriptStatus.ACTIVE,
                newStatus = ScriptStatus.EXPIRED,
                reason = "APPROVAL_EXPIRED",
            )
            securityEvents.log(
                type = SecurityEventEntity.Type.EXPIRED,
                entryId = snapshot.entryId,
                revisionId = revisionId,
                detail = "approval expired",
            )
            return block(Outcome.BLOCKED_EXPIRED, "approval expired")
        }

        // ---- 4. ハッシュ再計算（メモリ上のバイト列から）----
        val actualHashHex = HashService.bundleSha256Hex(snapshot.bundle)
        if (!HashService.constantTimeEqualsHex(snapshot.approvedBundleSha256Hex, actualHashHex)) {
            suspend(revisionId, snapshot.entryId, SecurityEventEntity.Type.HASH_MISMATCH, "bundle hash mismatch")
            return block(Outcome.BLOCKED_HASH, "bundle hash mismatch")
        }

        // ---- 5. MAC 検証（Keystore 鍵。定数時間）----
        val macBytes = snapshot.approvedMacBase64?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
        if (macBytes == null || !verifyMac(snapshot, macBytes)) {
            suspend(revisionId, snapshot.entryId, SecurityEventEntity.Type.MAC_INVALID, "approval mac invalid")
            return block(Outcome.BLOCKED_MAC, "approval mac invalid")
        }

        // ---- 6. 静的解析の再実行（キャッシュ不可）----
        val gate = analysisGate ?: run {
            suspend(revisionId, snapshot.entryId, SecurityEventEntity.Type.STATIC_REJECT, "analysis gate not configured")
            return block(Outcome.INTERNAL_ERROR, "analysis gate not configured")
        }
        val rejectReason = gate.recheck(snapshot)
        if (rejectReason != null) {
            suspend(revisionId, snapshot.entryId, SecurityEventEntity.Type.STATIC_REJECT, rejectReason)
            return block(Outcome.BLOCKED_PERMISSION, rejectReason)
        }

        // 検証済みバイト列のみを返す（以降の実行で DB を使わない）
        // 検証したバンドルから code フィールドだけを取り出す（再エンコードしない: INV-1）
        val codeUtf8 = extractCodeField(snapshot)
        return VerifyResult.Ok(
            revision = snapshot,
            codeUtf8 = codeUtf8,
            granted = snapshot.approvedPermissions.toSet(),
        )
    }

    /**
     * `MUSE-BUNDLE-v1\n` + field(entryId) + field(code) ... から code のバイト列を取り出す。
     *
     * ハッシュ計算に使った [RevisionSnapshot.bundle] のバイト列をそのまま切り出すため、
     * 「検証したバイト列と実行するバイト列が同一」であることが保証される（INV-1）。
     */
    private fun extractCodeField(snapshot: RevisionSnapshot): ByteArray {
        val bytes = snapshot.bundle.toBytes()
        val codeStart = CanonicalBundle.headerSize(app.muse.runtime.core.EntryId.parse(snapshot.entryId))
        // code の長さ接頭辞（uint64 BE）
        var codeLength = 0L
        for (i in 0 until 8) {
            codeLength = (codeLength shl 8) or (bytes[codeStart + i].toLong() and 0xFF)
        }
        require(codeLength >= 0 && codeLength <= Int.MAX_VALUE) { "invalid code length" }
        val dataStart = codeStart + 8
        val dataEnd = dataStart + codeLength.toInt()
        require(dataEnd <= bytes.size) { "truncated bundle" }
        return bytes.copyOfRange(dataStart, dataEnd)
    }

    private fun verifyMac(snapshot: RevisionSnapshot, macBytes: ByteArray): Boolean {
        val approvedTier = snapshot.approvedTier ?: return false
        val payload = ApprovalMacPayload.build(
            entryId = app.muse.runtime.core.EntryId.parse(snapshot.entryId),
            revisionId = snapshot.revisionId,
            approvedBundleSha256Hex = snapshot.approvedBundleSha256Hex ?: return false,
            approvedTier = approvedTier,
            approvedPermissions = snapshot.approvedPermissions,
            approvedAt = snapshot.approvedAt ?: return false,
            approvalExpiresAt = snapshot.approvalExpiresAt,
        )
        return mac.verify(payload, macBytes)
    }

    private suspend fun suspend(revisionId: Long, entryId: String, type: String, detail: String) {
        revisionDao.suspendFrom(
            revisionId = revisionId,
            expectedStatus = ScriptStatus.ACTIVE,
            newStatus = ScriptStatus.SUSPENDED,
            reason = type,
        )
        securityEvents.log(type = type, entryId = entryId, revisionId = revisionId, detail = detail)
    }

    private fun block(outcome: String, reason: String): VerifyResult = VerifyResult.Blocked(outcome, reason)
}
