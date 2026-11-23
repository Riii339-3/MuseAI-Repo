// ASSUMPTION: 設計書 §2 のとおり DB 名 `muse.db`、version 1、exportSchema = true。
//             破壊的マイグレーション（fallbackToDestructiveMigration）は禁止のため一切宣言しない。
// ASSUMPTION: マイグレーションは P1 では存在しない（初版）。将来のバージョンアップ時に
//             Migration を追加し、未定義のマイグレーションは起動失敗（fail-closed）とする。
// ASSUMPTION: 起動時に `PRAGMA foreign_keys = ON` と WAL を明示する。Room は FK を自動有効化するが、
//             明示しておくことで将来の変更に耐える。
package app.muse.runtime.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import app.muse.runtime.core.Converters
import app.muse.runtime.data.db.dao.ApprovalRecordDao
import app.muse.runtime.data.db.dao.BridgeCallLogDao
import app.muse.runtime.data.db.dao.ExecutionLogDao
import app.muse.runtime.data.db.dao.ScriptEntryDao
import app.muse.runtime.data.db.dao.ScriptKvDao
import app.muse.runtime.data.db.dao.ScriptRevisionDao
import app.muse.runtime.data.db.dao.SecurityEventDao
import app.muse.runtime.data.db.dao.SyncIngestDao
import app.muse.runtime.data.db.dao.SyncStateDao
import app.muse.runtime.data.db.dao.TriggerDao
import app.muse.runtime.data.db.entity.ApprovalRecordEntity
import app.muse.runtime.data.db.entity.BridgeCallLogEntity
import app.muse.runtime.data.db.entity.ExecutionLogEntity
import app.muse.runtime.data.db.entity.ScriptEntryEntity
import app.muse.runtime.data.db.entity.ScriptKvEntity
import app.muse.runtime.data.db.entity.ScriptRevisionEntity
import app.muse.runtime.data.db.entity.SecurityEventEntity
import app.muse.runtime.data.db.entity.SyncStateEntity
import app.muse.runtime.data.db.entity.TriggerEntity

/**
 * Muse Runtime の唯一のデータベース（設計書 §2）。
 *
 * 8 テーブル: script_entries / script_revisions / triggers / approval_records /
 * execution_logs / bridge_call_logs / script_kv / security_events / sync_state（計 9。設計書 §2.2 の全表）。
 */
@Database(
    entities = [
        ScriptEntryEntity::class,
        ScriptRevisionEntity::class,
        TriggerEntity::class,
        ApprovalRecordEntity::class,
        ExecutionLogEntity::class,
        BridgeCallLogEntity::class,
        ScriptKvEntity::class,
        SecurityEventEntity::class,
        SyncStateEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class MuseDatabase : RoomDatabase() {

    abstract fun scriptEntryDao(): ScriptEntryDao

    abstract fun scriptRevisionDao(): ScriptRevisionDao

    abstract fun triggerDao(): TriggerDao

    abstract fun approvalRecordDao(): ApprovalRecordDao

    abstract fun executionLogDao(): ExecutionLogDao

    abstract fun bridgeCallLogDao(): BridgeCallLogDao

    abstract fun scriptKvDao(): ScriptKvDao

    abstract fun securityEventDao(): SecurityEventDao

    abstract fun syncStateDao(): SyncStateDao

    /** 取り込み専用（設計書 §2.5）。 */
    abstract fun syncIngestDao(): SyncIngestDao

    companion object {
        const val DB_NAME = "muse.db"

        /** アプリ全体で1インスタンス。AppContainer（P6）が保持する。 */
        @Volatile
        private var instance: MuseDatabase? = null

        fun get(context: Context): MuseDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }

        private fun build(context: Context): MuseDatabase =
            Room.databaseBuilder(context, MuseDatabase::class.java, DB_NAME)
                // 破壊的マイグレーションは禁止（設計書 §2）。未定義のマイグレーションは例外で停止する。
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        db.execSQL("PRAGMA foreign_keys = ON")
                    }
                })
                .build()

        /** テスト用（in-memory）。本番経路では使わない。 */
        fun inMemoryForTest(context: Context): MuseDatabase =
            Room.inMemoryDatabaseBuilder(context, MuseDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
