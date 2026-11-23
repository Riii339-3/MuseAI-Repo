// ASSUMPTION: 設計書 §2.5 の取り込み規則 1〜5 をそのまま実装する。
//   1. entryId で照合し、bundle_sha256 が既存と同一なら no-op
//   2. 異なれば revision_no + 1 で追加し FETCHED として解析
//   3. tombstones またはシートから消えた entry は remote_state=TOMBSTONED、active は REVOKED
//   4. enabled=false は新リビジョンを作らず triggers.enabled を 0 にする（承認は維持）
//   5. 正規化は取り込み時に 1 回だけ（[SyncNormalizer]）、以降は正規化済みバイト列が唯一の真実
// ASSUMPTION: 「シートから消えた行」は「今回の応答 entries[] に含まれず、かつ tombstones にも無い
//             PRESENT な entry」と解釈する。ただし同期はカーソル方式（差分）であるため、
//             応答が差分の場合は削除と区別できない。そこで
//             - `tombstones` に含まれる entry は常に削除
//             - 全件同期（`cursor` が null の応答 = 初回/リセット）のときだけ「消えた行 = 削除」
//             とし、差分同期では削除しない（誤削除は復旧が難しいため fail-safe 側に倒す）。
//             この解釈は設計書 §2.5-3 の括弧書きを安全側に具体化したもの（要確認）。
// ASSUMPTION: 解析は Ingestor が同一処理内で行う（設計書 §2.3 の「FETCHED --解析-->」を
//             同期的に完了させる）。解析結果が REJECT なら REJECTED_STATIC、required_tier=0 なら
//             ACTIVE（AUTO_TIER0）、それ以外は PENDING_APPROVAL。
// ASSUMPTION: Tier 0 の自動承認は `activateRevision`（INV-7 の唯一の経路）を使い、
//             `approval_kind=AUTO_TIER0`、承認 MAC も同じ鍵で作る（実行時検証を通すため）。
// ASSUMPTION: `minAppVersion` が現在のアプリより大きい entry は取り込むが解析せず、
//             status=FETCHED のまま保持し `STATUS_VIOLATION` ではなく `SYNC_ANOMALY` を 1 回だけ記録する
//             （アップデート後に再解析できるようにする。設計書に規定が無いための保守的選択）。
// ASSUMPTION: 1 entry の失敗（不正 entryId・トリガー不正など）はその entry だけスキップし、
//             他の entry の取り込みは継続する（応答全体の破棄は「JSON/署名の破棄」に限定する）。
// INV-1: 解析・ハッシュに使うコードは正規化後の文字列のみ。DB へは正規化済みを保存する。
// INV-6: approval_records へは追記のみ。
// INV-7: status の書き込みは StatusMachine 検証 + CAS 更新のみ。ACTIVE 化は activateRevision。
// INV-8: security_events の detail にコード・URL・シークレットを入れない。
package app.muse.runtime.data.remote

import app.muse.runtime.core.EntryId
import app.muse.runtime.core.ScriptStatus
import app.muse.runtime.core.StatusMachine
import app.muse.runtime.core.Tier
import app.muse.runtime.bridge.tier0.EventApi
import app.muse.runtime.core.registry.BridgeRegistry
import app.muse.runtime.data.db.entity.ApprovalRecordEntity
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.data.db.entity.TriggerEntity
import app.muse.runtime.security.ApprovalMacPayload
import app.muse.runtime.security.CanonicalBundle
import app.muse.runtime.security.HashService
import app.muse.runtime.security.JsonArrayCodec
import app.muse.runtime.security.KeystoreMac
import app.muse.runtime.security.SecurityEventLogger
import app.muse.runtime.security.analysis.AnalysisResult
import app.muse.runtime.security.analysis.StaticAnalyzer
import java.util.Base64

/**
 * 取り込みの結果。
 */
data class IngestResult(
    /** 新規に作成したリビジョン数。 */
    val added: Int,
    /** 内容が同一で何もしなかった数。 */
    val unchanged: Int,
    /** 解析で拒否した数。 */
    val rejected: Int,
    /** Tier 0 として自動承認（ACTIVE 化）した数。 */
    val autoApproved: Int,
    /** 承認待ちになった数。 */
    val pendingApproval: Int,
    /** 削除（tombstone）を適用した数。 */
    val tombstoned: Int,
    /** enabled=false を反映した数。 */
    val disabled: Int,
    /** スキップした数（不正 entryId・minAppVersion 不足等）。 */
    val skipped: Int,
    /** 承認待ちになったリビジョン（通知に使う）。 */
    val pendingRevisionIds: List<Long>,
) {
    companion object {
        val EMPTY = IngestResult(0, 0, 0, 0, 0, 0, 0, 0, emptyList())
    }
}

/**
 * 同期応答の取り込み（設計書 §2.5）。
 */
interface ScriptIngestor {
    /**
     * @param fullSync 応答が全件（リクエスト時に cursor が無かった）か。
     *                 true のときだけ「応答から消えた行の削除」を行う。
     */
    suspend fun ingest(envelope: SyncEnvelope, fullSync: Boolean): IngestResult
}

/**
 * 標準実装。
 *
 * @param store 永続化のポート（[RoomIngestStore] が本番実装）
 * @param analyzer INV-2: Tier 表は BridgeRegistry から注入された StaticAnalyzer
 * @param registry Tier の判定（トリガーの Tier）に使う
 * @param appVersionCode `minAppVersion` の比較に使う
 */
class DefaultScriptIngestor(
    private val store: IngestStore,
    private val analyzer: StaticAnalyzer,
    private val registry: BridgeRegistry,
    private val mac: KeystoreMac,
    private val securityEvents: SecurityEventLogger,
    private val appVersionCode: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) : ScriptIngestor {

    override suspend fun ingest(envelope: SyncEnvelope, fullSync: Boolean): IngestResult {
        var added = 0
        var unchanged = 0
        var rejected = 0
        var autoApproved = 0
        var pendingApproval = 0
        var disabled = 0
        var skipped = 0
        val pendingIds = mutableListOf<Long>()

        val receivedIds = envelope.entries.mapNotNull { dto -> EntryId.parseOrNull(dto.entryId) }.toSet()

        envelope.entries.forEach { dto ->
            val result = runCatching { ingestEntry(dto) }.getOrNull()
            when (result) {
                // runCatching の失敗（DB 例外等）は 1 entry だけスキップする
                null -> skipped++
                EntryOutcome.Skipped -> skipped++
                EntryOutcome.Unchanged -> {
                    unchanged++
                    if (!dto.enabled) disabled += applyDisabled(dto.entryId)
                }
                EntryOutcome.Rejected -> {
                    added++
                    rejected++
                }
                EntryOutcome.Activated -> {
                    added++
                    autoApproved++
                }
                is EntryOutcome.Pending -> {
                    added++
                    pendingApproval++
                    pendingIds += result.revisionId
                }
            }
        }

        // 設計書 §2.5-3: tombstones（常に適用）＋ 全件同期時のみ「消えた行」
        var tombstoned = 0
        val explicitTombstones = envelope.tombstones.mapNotNull { EntryId.parseOrNull(it) }.toSet()
        val missing = if (fullSync) {
            store.listPresentEntryIds()
                .filter { it !in receivedIds && it !in explicitTombstones }
                .toSet()
        } else {
            emptySet()
        }
        (explicitTombstones + missing).forEach { entryId ->
            tombstone(entryId)
            tombstoned++
        }

        return IngestResult(
            added = added,
            unchanged = unchanged,
            rejected = rejected,
            autoApproved = autoApproved,
            pendingApproval = pendingApproval,
            tombstoned = tombstoned,
            disabled = disabled,
            skipped = skipped,
            pendingRevisionIds = pendingIds,
        )
    }

    /** 1 entry の取り込み結果（集計用）。 */
    private sealed interface EntryOutcome {
        data object Unchanged : EntryOutcome

        data object Rejected : EntryOutcome

        data object Activated : EntryOutcome

        data class Pending(val revisionId: Long) : EntryOutcome

        data object Skipped : EntryOutcome
    }

    private suspend fun ingestEntry(dto: SyncEntryDto): EntryOutcome {
        val entryId = EntryId.parseOrNull(dto.entryId) ?: return EntryOutcome.Skipped
        if (dto.minAppVersion > appVersionCode) {
            securityEvents.log(
                type = SecurityEventEntity.Type.SYNC_ANOMALY,
                entryId = entryId.value,
                revisionId = null,
                detail = "entry requires app version >= ${dto.minAppVersion}",
            )
            return EntryOutcome.Skipped
        }

        // ---- 5. 正規化（1 回だけ）----
        val code = SyncNormalizer.normalizeCode(dto.code)
        val manifestJson = SyncNormalizer.normalizeManifest(dto)
        val triggersJson = SyncNormalizer.normalizeTriggers(dto.triggers)
        val bundle = CanonicalBundle(
            entryId = entryId,
            code = code,
            manifestJson = manifestJson,
            triggersJson = triggersJson,
        )
        val bundleSha = HashService.bundleSha256Hex(bundle)

        // ---- 1. 同一内容なら no-op ----
        val existing = store.findRevisionBySha(entryId, bundleSha)
        if (existing != null) {
            ensureEntryRow(entryId, dto.name)
            return EntryOutcome.Unchanged
        }

        // ---- 2. revision_no + 1 で追加 ----
        val analysis = analyzer.analyze(code, dto.declaredPermissions.distinct().sorted(), dto.triggers.map { it.type })
        val triggerTiers = dto.triggers.mapNotNull { trigger ->
            trigger.requiredTier ?: registry.triggerTierOf(trigger.type)?.level
        }
        val requiredTier: Tier = maxTier(analysis, triggerTiers)
        val now = clock()
        val revisionNo = (store.latestRevision(entryId)?.revisionNo ?: 0) + 1

        val revision = ScriptRevisionEntity(
            revisionId = 0L,
            entryId = entryId,
            revisionNo = revisionNo,
            code = code,
            manifestJson = manifestJson,
            triggersJson = triggersJson,
            bundleSha256 = bundleSha,
            analysisJson = analysis.toJson(),
            requiredTier = requiredTier.level,
            requiredPermissionsJson = JsonArrayCodec.encode(analysis.requiredPermissions),
            status = ScriptStatus.FETCHED,
            statusReason = null,
            approvalKind = null,
            approvedTier = null,
            approvedPermissionsJson = null,
            approvedBundleSha256 = null,
            approvedMac = null,
            approvedAt = null,
            approvalExpiresAt = null,
            fetchedAt = now,
        )

        val revisionId = store.transaction {
            ensureEntryRowInTransaction(entryId, dto.name, now)
            val inserted = store.insertRevisionIgnoringConflict(revision)
            if (inserted == 0L) return@transaction null
            // トリガー行（承認・実行の基礎）。required_tier は 2.4 の表とシート指定の大きい方。
            store.insertTriggers(
                dto.triggers.map { trigger -> toTriggerEntity(inserted, trigger) },
            )
            // 新リビジョン到着時は同じ entry の承認待ちを置換（設計書 §2.3 SUPERSEDED）
            store.pendingRevisionIds(entryId)
                .filter { pendingId -> pendingId != inserted }
                .forEach { pendingId ->
                    store.updateStatus(
                        revisionId = pendingId,
                        expectedStatus = ScriptStatus.PENDING_APPROVAL,
                        newStatus = ScriptStatus.SUPERSEDED,
                        reason = "SUPERSEDED_BY_NEW_REVISION",
                    )
                }
            store.setLatestRevision(entryId, inserted, now)
            inserted
        } ?: return EntryOutcome.Unchanged

        // ---- 解析結果の反映（FETCHED -> REJECTED_STATIC / ACTIVE / PENDING_APPROVAL）----
        if (!analysis.isAccepted) {
            transition(revisionId, ScriptStatus.REJECTED_STATIC, analysis.rejectReason ?: "STATIC_REJECT")
            securityEvents.log(
                type = SecurityEventEntity.Type.STATIC_REJECT,
                entryId = entryId.value,
                revisionId = revisionId,
                detail = analysis.rejectedBy.joinToString(",").take(256),
            )
            return EntryOutcome.Rejected
        }

        return if (requiredTier == Tier.SAFE) {
            activateTierZero(revisionId, entryId, revisionNo, bundleSha, analysis, now)
            EntryOutcome.Activated
        } else {
            transition(revisionId, ScriptStatus.PENDING_APPROVAL, null)
            EntryOutcome.Pending(revisionId)
        }
    }

    /** Tier 0 の自動承認（設計書 §2.3 / INV-7）。 */
    private suspend fun activateTierZero(
        revisionId: Long,
        entryId: EntryId,
        revisionNo: Int,
        bundleSha: String,
        analysis: AnalysisResult,
        now: Long,
    ) {
        StatusMachine.requireTransition(ScriptStatus.FETCHED, ScriptStatus.ACTIVE, StatusMachine.Actor.INGESTOR)
        val permissions = analysis.requiredPermissions
        val macPayload = ApprovalMacPayload.build(
            entryId = entryId,
            revisionId = revisionId,
            approvedBundleSha256Hex = bundleSha,
            approvedTier = Tier.SAFE.level,
            approvedPermissions = permissions,
            approvedAt = now,
            approvalExpiresAt = null,
        )
        val macBase64 = Base64.getEncoder().encodeToString(mac.sign(macPayload))
        store.transaction {
            val updated = store.activateRevision(
                revisionId = revisionId,
                expectedStatus = ScriptStatus.FETCHED,
                approvalKind = ScriptRevisionEntity.APPROVAL_KIND_AUTO_TIER0,
                approvedTier = Tier.SAFE.level,
                approvedPermissionsJson = JsonArrayCodec.encode(permissions),
                approvedBundleSha256 = bundleSha,
                approvedMac = macBase64,
                approvedAt = now,
                approvalExpiresAt = null,
            )
            // CAS 失敗（既に状態が変わった）は何もしない: 承認記録も書かない
            if (updated != 1) return@transaction
            store.supersedeOtherActive(entryId, revisionId, "SUPERSEDED_BY_NEW_REVISION")
            store.setActiveRevision(entryId, revisionId, now)
            store.insertApprovalRecord(
                ApprovalRecordEntity(
                    entryId = entryId.value,
                    revisionId = revisionId,
                    decision = ApprovalRecordEntity.DECISION_AUTO_APPROVED_TIER0,
                    bundleSha256 = bundleSha,
                    tier = Tier.SAFE.level,
                    permissionsJson = JsonArrayCodec.encode(permissions),
                    authMethod = ApprovalRecordEntity.AUTH_NONE,
                    appVersionCode = appVersionCode,
                    decidedAt = now,
                    note = "auto-approved tier0 (revision $revisionNo)",
                ),
            )
        }
    }

    /** 状態遷移（CAS）。 */
    private suspend fun transition(revisionId: Long, to: ScriptStatus, reason: String?): Boolean {
        // 取り込み直後の状態は必ず FETCHED（この関数は解析結果の反映にだけ使う）
        StatusMachine.requireTransition(ScriptStatus.FETCHED, to, StatusMachine.Actor.INGESTOR)
        return store.updateStatus(
            revisionId = revisionId,
            expectedStatus = ScriptStatus.FETCHED,
            newStatus = to,
            reason = reason,
        ) == 1
    }

    /** `enabled=false` の反映（設計書 §2.5-4）。承認は維持する。 */
    private suspend fun applyDisabled(rawEntryId: String): Int {
        val entryId = EntryId.parseOrNull(rawEntryId) ?: return 0
        val entry = store.entry(entryId) ?: return 0
        val revisionId = entry.activeRevisionId ?: entry.latestRevisionId ?: return 0
        store.setTriggersEnabled(revisionId, false)
        return 1
    }

    /** tombstone の適用（設計書 §2.5-3）。 */
    private suspend fun tombstone(entryId: EntryId) {
        val entry = store.entry(entryId) ?: return
        if (entry.remoteState == ScriptEntryEntity.REMOTE_TOMBSTONED) return
        val now = clock()
        store.transaction {
            val rows = store.revokeEntry(entryId, "REMOTE_TOMBSTONED")
            if (rows > 0) {
                store.insertApprovalRecord(
                    ApprovalRecordEntity(
                        entryId = entryId.value,
                        revisionId = entry.activeRevisionId ?: 0L,
                        decision = ApprovalRecordEntity.DECISION_REVOKED,
                        bundleSha256 = "",
                        tier = 0,
                        permissionsJson = JsonArrayCodec.encode(emptyList()),
                        authMethod = ApprovalRecordEntity.AUTH_NONE,
                        appVersionCode = appVersionCode,
                        decidedAt = now,
                        note = "remote tombstone",
                    ),
                )
            }
            store.setRemoteState(entryId, ScriptEntryEntity.REMOTE_TOMBSTONED, now)
            store.clearActiveRevision(entryId, now)
            store.setTriggersEnabled(entry.latestRevisionId ?: 0L, false)
        }
    }

    private suspend fun ensureEntryRow(entryId: EntryId, displayName: String) {
        if (store.entry(entryId) != null) return
        ensureEntryRowInTransaction(entryId, displayName, clock())
    }

    private suspend fun ensureEntryRowInTransaction(entryId: EntryId, displayName: String, now: Long) {
        val existing = store.entry(entryId)
        if (existing == null) {
            store.upsertEntry(
                ScriptEntryEntity(
                    entryId = entryId,
                    displayName = displayName,
                    remoteState = ScriptEntryEntity.REMOTE_PRESENT,
                    latestRevisionId = null,
                    activeRevisionId = null,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        } else {
            if (existing.remoteState != ScriptEntryEntity.REMOTE_PRESENT) {
                store.setRemoteState(entryId, ScriptEntryEntity.REMOTE_PRESENT, now)
            }
            if (existing.displayName != displayName) {
                store.renameEntry(entryId, displayName, now)
            }
        }
    }

    private fun toTriggerEntity(revisionId: Long, trigger: SyncTriggerDto): TriggerEntity {
        val tier = trigger.requiredTier ?: registry.triggerTierOf(trigger.type)?.level ?: 0
        return TriggerEntity(
            revisionId = revisionId,
            triggerKey = trigger.key,
            type = trigger.type,
            paramsJson = SyncNormalizer.sortKeys(EventApi.toJson(trigger.params)).toString(),
            requiredTier = tier,
            priority = trigger.priority,
            enabled = trigger.enabled,
            misfirePolicy = trigger.misfirePolicy ?: TriggerEntity.MISFIRE_FIRE_ONCE,
            minIntervalMs = trigger.minIntervalMs ?: DEFAULT_MIN_INTERVAL_MS,
        )
    }

    /** 使用 API の Tier とトリガーの Tier の大きい方（設計書 §2.2）。 */
    private fun maxTier(analysis: AnalysisResult, triggerTiers: List<Int>): Tier {
        val apiTier = analysis.requiredTier { apiId -> registry.tierOf(apiId) }
        val triggerLevel = triggerTiers.maxOrNull() ?: 0
        val triggerTier = Tier.fromLevelOrNull(triggerLevel) ?: Tier.CRITICAL
        // 未知レベルは CRITICAL として扱う（fail-closed）。既知なら両者の大きい方。
        return Tier.ordered.firstOrNull { it.level >= apiTier.level && it.level >= triggerTier.level }
            ?: Tier.CRITICAL
    }

    companion object {
        /** 設計書 §2.4 の既定値（60 秒）。 */
        const val DEFAULT_MIN_INTERVAL_MS = 60_000L
    }
}
