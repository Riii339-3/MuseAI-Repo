// ASSUMPTION: 設計書 §1.3 のコア型は列挙・値クラス中心のため、Room の型変換は
//             enum <-> TEXT、EntryId <-> TEXT、Boolean <-> INTEGER(0/1) のみ。
// ASSUMPTION: 未知の文字列を読んだ場合は fail-closed（例外）とし、既定値へ丸めない（INV-5）。
package app.muse.runtime.core

import androidx.room.TypeConverter

/**
 * Room の型変換（設計書 §1.3 の `data/db/Converters.kt`）。
 *
 * JSON 列（manifest_json 等）は正規化済み文字列をそのまま保持するため変換しない。
 */
class Converters {

    @TypeConverter
    fun tierToLevel(tier: Tier): Int = tier.level

    @TypeConverter
    fun levelToTier(level: Int): Tier = Tier.fromLevel(level)

    @TypeConverter
    fun statusToName(status: ScriptStatus): String = status.name

    @TypeConverter
    fun nameToStatus(name: String): ScriptStatus = ScriptStatus.fromDb(name)

    @TypeConverter
    fun entryIdToString(entryId: EntryId): String = entryId.value

    /** DB に保存済みの値は取り込み時に検証済みのため、形式検証は行わずに復元する。 */
    @TypeConverter
    fun stringToEntryId(raw: String): EntryId = EntryId(raw)
}
