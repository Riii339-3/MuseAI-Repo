// ASSUMPTION: 設計書 §1.3 の `AppContainer.kt` = 手動 DI の合成根（フレームワークを使わない）。
//             プロセス内で 1 インスタンスだけ作り、[MuseApp] が保持する。
// ASSUMPTION: P6 では「配線」だけを行う。新しいビジネスロジックは書かず、
//             P1〜P5 の部品を設計書 §0.2 のデータフロー順に接続する。
// ASSUMPTION: AndroidKeystoreMac の鍵エイリアスは 1 つ（編集・承認で共用）。
//             承認 MAC と Sync 設定の暗号化で別エイリアスを使うのは P2 の方針どおり
//             （KeystoreSecretCipher が独自に持つ）。
// ASSUMPTION: 解析器のサンドボックスは 1 個を使い回す（acorn の読み込みコストを毎回払わない）。
//             StaticAnalyzer の実装は「リクエストごとに新しい QuickJs」を作るので、
//             sandbox オブジェクト自体はステートレスに扱える。
// ASSUMPTION: `TriggerRegistrar.computeNextFireAt` は DefaultTriggerRegistrar の公開関数から
//             ExactAlarmScheduler へ渡す（「次の1件」方式の単一情報源）。
// INV-2: Tier 表は DefaultBridgeRegistry（ApiIdTable）だけ。ここで Tier を書かない。
// INV-6: approval_records / security_events に UPDATE/DELETE の経路を作らない。
// INV-8: ここで秘匿値をログに出さない。
package app.muse.runtime

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.tier0.AudioReadApi
import app.muse.runtime.bridge.tier0.DeviceApi
import app.muse.runtime.bridge.tier0.EventApi
import app.muse.runtime.bridge.tier0.KvApi
import app.muse.runtime.bridge.tier0.LogApi
import app.muse.runtime.bridge.tier0.LogcatScriptLogSink
import app.muse.runtime.bridge.tier0.NotifyApi
import app.muse.runtime.bridge.tier0.SleepApi
import app.muse.runtime.bridge.tier0.TimeApi
import app.muse.runtime.bridge.tier1.AlarmApi
import app.muse.runtime.bridge.tier1.AppApi
import app.muse.runtime.bridge.tier1.AudioApi
import app.muse.runtime.bridge.tier1.ClipboardWriteApi
import app.muse.runtime.bridge.tier1.DefaultPackageDenylist
import app.muse.runtime.bridge.tier1.TtsApi
import app.muse.runtime.bridge.tier2.A11yApi
import app.muse.runtime.bridge.tier2.A11yBridge
import app.muse.runtime.bridge.tier2.ClipboardReadApi
import app.muse.runtime.bridge.tier2.HttpApi
import app.muse.runtime.core.bus.DefaultEventBus
import app.muse.runtime.core.bus.DefaultEventDispatcher
import app.muse.runtime.core.bus.EventBus
import app.muse.runtime.core.registry.DefaultBridgeRegistry
import app.muse.runtime.core.registry.DefaultScriptRegistrar
import app.muse.runtime.core.registry.DefaultTriggerRegistrar
import app.muse.runtime.core.registry.ScriptRegistrar
import app.muse.runtime.core.registry.TriggerRegistrar
import app.muse.runtime.data.db.MuseDatabase
import app.muse.runtime.data.remote.DefaultScriptIngestor
import app.muse.runtime.data.remote.DefaultScriptSynchronizer
import app.muse.runtime.data.remote.HmacSyncSignatureVerifier
import app.muse.runtime.data.remote.OkHttpSheetApiClient
import app.muse.runtime.data.remote.RoomIngestStore
import app.muse.runtime.data.remote.RoomSyncStateStore
import app.muse.runtime.data.repo.DefaultExecutionLogRepository
import app.muse.runtime.data.repo.DefaultKvRepository
import app.muse.runtime.data.repo.ApprovalTriggerHooks
import app.muse.runtime.data.repo.DefaultScriptRepository
import app.muse.runtime.data.repo.ExecutionLogRepository
import app.muse.runtime.data.repo.ScriptRepository
import app.muse.runtime.data.settings.EncryptedSyncSettings
import app.muse.runtime.data.settings.SyncSettings
import app.muse.runtime.engine.ExecutionScheduler
import app.muse.runtime.engine.SandboxFactory
import app.muse.runtime.engine.ScriptRunner
import app.muse.runtime.platform.adapter.BusScriptEventSink
import app.muse.runtime.platform.adapter.ContextNetworkAllowlistProvider
import app.muse.runtime.platform.adapter.A11yServiceBridge
import app.muse.runtime.platform.adapter.AndroidTtsEngine
import app.muse.runtime.platform.adapter.OkHttpHttpTransport
import app.muse.runtime.platform.adapter.RoomScriptAlarmStore
import app.muse.runtime.platform.alarm.ExactAlarmScheduler
import app.muse.runtime.platform.a11y.MuseAccessibilityService
import app.muse.runtime.platform.notification.Notifier
import app.muse.runtime.security.AndroidKeystoreMac
import app.muse.runtime.security.DefaultApprovalManager
import app.muse.runtime.security.DefaultIntegrityVerifier
import app.muse.runtime.security.StaticAnalysisGate
import app.muse.runtime.security.KeystoreMac
import app.muse.runtime.security.RoomSecurityEventLogger
import app.muse.runtime.security.SecurityEventLogger
import app.muse.runtime.security.analysis.QuickJsAnalyzerSandbox
import app.muse.runtime.security.analysis.StaticAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * アプリ全体の合成根（設計書 §1.2 / §1.3）。
 *
 * ASSUMPTION: 生成はすべて遅延（by lazy）。プロセス起動直後（受信機のみ）でも
 *             触った部品だけが初期化される。
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    /** アプリケーションコンテキスト（サービス・受信機からの利用に限定）。 */
    val context: Context get() = appContext

    /** DB。 */
    val database: MuseDatabase by lazy { MuseDatabase.get(appContext) }

    // ---- セキュリティ ----

    val keystoreMac: KeystoreMac by lazy { AndroidKeystoreMac() }

    val securityEvents: SecurityEventLogger by lazy { RoomSecurityEventLogger(database.securityEventDao()) }

    /** 静的解析（INV-2: Tier 表は BridgeRegistry から注入する）。 */
    val staticAnalyzer: StaticAnalyzer by lazy {
        StaticAnalyzer(
            sandbox = QuickJsAnalyzerSandbox.fromAssets(appContext),
            tierOf = { apiId -> bridgeRegistry.tierOf(apiId) },
        )
    }

    /** 実行時の再解析ゲート（設計書 §4.5-6）。 */
    val analysisGate: StaticAnalysisGate by lazy {
        StaticAnalysisGate { snapshot ->
            val triggerTypes = database.triggerDao().listByRevision(snapshot.revisionId).map { it.type }
            val result = staticAnalyzer.analyze(snapshot.code, emptyList(), triggerTypes)
            when {
                !result.isAccepted -> result.rejectReason ?: "static analysis rejected"
                else -> null
            }
        }
    }

    val integrityVerifier: DefaultIntegrityVerifier by lazy {
        DefaultIntegrityVerifier(
            revisionDao = database.scriptRevisionDao(),
            entryDao = database.scriptEntryDao(),
            mac = keystoreMac,
            securityEvents = securityEvents,
            analysisGate = analysisGate,
        )
    }

    val approvalManager: DefaultApprovalManager by lazy {
        DefaultApprovalManager(
            database = database,
            analyzer = staticAnalyzer,
            mac = keystoreMac,
            securityEvents = securityEvents,
            appVersionCode = appVersionCode(),
        )
    }

    // ---- 通知・プラットフォーム ----

    val notifier: Notifier by lazy { Notifier(appContext) }

    val ttsEngine: AndroidTtsEngine by lazy { AndroidTtsEngine(appContext) }

    val httpTransport: OkHttpHttpTransport by lazy { OkHttpHttpTransport() }

    val packageDenylist: DefaultPackageDenylist by lazy {
        // denylist は「自アプリ + 主要な危険パッケージ」。ユーザー追加分は P7 の設定画面で
        // 永続化する（現状は未提供のため空集合）。
        DefaultPackageDenylist(selfPackage = appContext.packageName)
    }

    // ---- トリガー・バス ----

    val triggerRegistrar: TriggerRegistrar by lazy { DefaultTriggerRegistrar(database.triggerDao()) }

    val scriptRegistrar: ScriptRegistrar by lazy {
        DefaultScriptRegistrar(
            database = database,
            triggerRegistrar = triggerRegistrar,
            notifier = notifier,
        )
    }

    val exactAlarmScheduler: ExactAlarmScheduler by lazy {
        ExactAlarmScheduler(
            context = appContext,
            triggerDao = database.triggerDao(),
            // 「次の1件」方式の計算は TriggerRegistrar を単一情報源にする（設計書 §2.4）
            computeNextFireAt = { trigger, now, zone ->
                (triggerRegistrar as DefaultTriggerRegistrar).computeNextFireAt(trigger, now, zone)
            },
        )
    }

    // ---- ブリッジ（INV-2: 1 か所で合算）----

    val bridgeRegistry: DefaultBridgeRegistry by lazy {
        DefaultBridgeRegistry(descriptors = buildDescriptors())
    }

    /**
     * 設計書 §3 の全 API を 1 か所で組み立てる。
     *
     * ASSUMPTION: A11yApi は「サービスが接続されているか」を実行時に判定したいため、
     *             接続時のみ実体を返すブリッジを渡す（未接続なら isConnected()=false で
     *             各 API が E_UNAVAILABLE を返す）。
     */
    private fun buildDescriptors(): List<ApiDescriptor> = buildList {
        // Tier 0
        addAll(LogApi.descriptors(LogcatScriptLogSink()))
        addAll(KvApi.descriptors(database.scriptKvDao()))
        addAll(TimeApi.descriptors())
        addAll(DeviceApi.descriptors(appContext))
        add(NotifyApi.descriptor(notifier))
        add(EventApi.descriptor(BusScriptEventSink(eventBusForBridges())))
        add(AudioReadApi.descriptor(appContext))
        add(SleepApi.descriptor())
        // Tier 1
        addAll(AlarmApi.descriptors(appContext, RoomScriptAlarmStore(database.triggerDao())))
        addAll(AudioApi.descriptors(appContext))
        addAll(AppApi.descriptors(appContext, packageDenylist, notifier))
        add(TtsApi.descriptor(ttsEngine))
        add(ClipboardWriteApi.descriptor(appContext))
        // Tier 2
        addAll(A11yApi.descriptors(a11yBridge))
        addAll(HttpApi.descriptors(httpTransport, ContextNetworkAllowlistProvider))
        add(ClipboardReadApi.descriptor(appContext))
    }

    /**
     * a11y ブリッジ（設計書 §3.5）。
     *
     * ASSUMPTION: サービス未接続のときは「すべて安全側」のブリッジを渡す
     *             （isConnected=false、読取・操作は失敗）。A11yApi は各呼び出しで
     *             `requireConnected` を掛けるため、未接続時は E_UNAVAILABLE になる。
     */
    val a11yBridge: A11yBridge by lazy {
        A11yServiceBridge(
            serviceProvider = { MuseAccessibilityService.instance },
        )
    }

    // ---- 実行 ----

    val sandboxFactory: SandboxFactory by lazy {
        SandboxFactory(registry = bridgeRegistry, securityEvents = securityEvents)
    }

    val scriptRunner: ScriptRunner by lazy {
        ScriptRunner(
            revisionDao = database.scriptRevisionDao(),
            executionDao = database.executionLogDao(),
            bridgeCallDao = database.bridgeCallLogDao(),
            verifier = integrityVerifier,
            registry = bridgeRegistry,
            securityEvents = securityEvents,
            sandboxFactory = sandboxFactory,
        )
    }

    val executionScheduler: ExecutionScheduler by lazy {
        ExecutionScheduler(
            runner = scriptRunner,
            registry = bridgeRegistry,
            triggerDao = database.triggerDao(),
        )
    }

    // ---- バス（既定は遅延で 1 回だけ構築する循環参照の解消）----

    private var eventBusInstance: EventBus? = null

    /**
     * バスの構築（EventDispatcher は scheduler と triggerRegistrar に依存し、
     * scheduler は runner に依存する。橋（ScriptEventSink）からバスを引くため遅延化する）。
     */
    fun eventBus(): EventBus = eventBusInstance ?: synchronized(this) {
        eventBusInstance ?: createEventBus().also { eventBusInstance = it }
    }

    private fun createEventBus(): EventBus {
        val dispatcher = DefaultEventDispatcher(
            triggerDao = database.triggerDao(),
            scheduler = executionScheduler,
            triggerRegistrar = triggerRegistrar,
            repost = { event -> eventBus().post(event) },
        )
        return DefaultEventBus(
            findTriggers = { event -> dispatcher.findTriggers(event) },
            dispatch = { event, trigger -> dispatcher.dispatch(event, trigger) },
        )
    }

    /** ブリッジ注入時に呼ぶ（循環を避けるため [eventBus] を経由する）。 */
    private fun eventBusForBridges(): EventBus = eventBus()

    // ---- リポジトリ ----

    val scriptRepository: ScriptRepository by lazy {
        DefaultScriptRepository(
            database = database,
            approvalManager = approvalManager,
            // 承認直後にトリガーを登録し、次の 1 件をアラームへ載せる（設計書 §4.4-5）。
            // ASSUMPTION: ApprovalManager のトランザクション内からは呼ばず、承認成功後に呼ぶ。
            //             失敗しても承認自体は成立させる（trigger 登録は起動時の registerAllActive でも回復する）。
            hooks = ApprovalTriggerHooks(
                onApproved = { revisionId, now ->
                    triggerRegistrar.register(revisionId, now)
                    exactAlarmScheduler.scheduleNext(now)
                },
                onRevoked = { revisionId ->
                    triggerRegistrar.unregister(revisionId)
                    exactAlarmScheduler.scheduleNext()
                },
            ),
        )
    }

    val executionLogRepository: ExecutionLogRepository by lazy {
        DefaultExecutionLogRepository(database = database)
    }

    val kvRepository: DefaultKvRepository by lazy { DefaultKvRepository(database.scriptKvDao()) }

    // ---- 設定・同期 ----

    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create { appContext.preferencesDataStoreFile(DATASTORE_NAME) }
    }

    val syncSettings: SyncSettings by lazy { EncryptedSyncSettings(dataStore) }

    val syncStateStore: RoomSyncStateStore by lazy { RoomSyncStateStore(database.syncStateDao()) }

    val scriptSynchronizer: DefaultScriptSynchronizer by lazy {
        DefaultScriptSynchronizer(
            settings = syncSettings,
            client = OkHttpSheetApiClient(),
            verifier = HmacSyncSignatureVerifier { syncSettings.sharedSecret() },
            ingestor = DefaultScriptIngestor(
                store = RoomIngestStore(database),
                analyzer = staticAnalyzer,
                registry = bridgeRegistry,
                mac = keystoreMac,
                securityEvents = securityEvents,
                appVersionCode = appVersionCode(),
            ),
            stateStore = syncStateStore,
            securityEvents = securityEvents,
            onSyncDone = { count ->
                // 設計書 §2.4 の ON_SYNC_DONE（Ingest 件数を payload に載せる）
                eventBus().post(
                    app.muse.runtime.core.MuseEvent.now(
                        type = app.muse.runtime.core.MuseEvent.TYPE_ON_SYNC_DONE,
                        payload = mapOf("added" to count),
                    ),
                )
            },
        )
    }

    /** UI 用（ライフサイクルに紐付けないアプリ全体のスコープ）。 */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** versionCode（BuildConfig 禁止のため PackageManager から取る）。 */
    fun appVersionCode(): Int {
        val info = runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        }.getOrNull() ?: return 0
        @Suppress("DEPRECATION")
        return info.versionCode
    }

    private companion object {
        const val DATASTORE_NAME = "muse_sync_settings"
    }
}
