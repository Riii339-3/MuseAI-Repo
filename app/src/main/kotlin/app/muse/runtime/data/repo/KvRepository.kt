// ASSUMPTION: 設計書 §2.2 の script_kv 制限（key 128 文字 `[A-Za-z0-9_.:-]`、value 1 キー 64KB、
//             entry 合計 1MB）をこの層で強制する。KV は非信頼データであり、コードとして解釈しない。
// ASSUMPTION: 上限判定は UTF-8 バイト数（文字数ではない）。更新時は既存値を差し引いて判定する。
// ASSUMPTION: `get` は存在しなければ null（未設定と空文字を区別する。空文字は有効な値）。
// ASSUMPTION: 上限超過は [KvQuotaException]（ブリッジ側で E_QUOTA に変換する）。
package app.muse.runtime.data.repo

import app.muse.runtime.data.db.dao.ScriptKvDao
import app.muse.runtime.data.db.entity.ScriptKvEntity

/**
 * KV の上限超過（設計書 §3.1 の `E_QUOTA`）。
 */
class KvQuotaException(
    override val message: String,
) : Exception(message)

/**
 * スクリプト KV（設計書 §2.2）。
 */
interface KvRepository {
    suspend fun get(entryId: String, key: String): String?

    suspend fun put(entryId: String, key: String, value: String, now: Long = System.currentTimeMillis())

    suspend fun delete(entryId: String, key: String): Boolean

    suspend fun keysWithPrefix(entryId: String, prefix: String, limit: Int = MAX_KEYS_PER_CALL): List<String>

    suspend fun totalBytes(entryId: String): Long

    companion object {
        const val MAX_KEY_CHARS = ScriptKvEntity.MAX_KEY_LEN
        const val MAX_VALUE_BYTES = ScriptKvEntity.MAX_VALUE_BYTES

        /** 設計書 §2.2 の entry 合計 1MB。Int 定数のため Long に持ち上げる。 */
        val MAX_TOTAL_BYTES: Long = ScriptKvEntity.MAX_ENTRY_BYTES.toLong()
        const val MAX_KEYS_PER_CALL = 100

        /** key の許可文字（設計書 §2.2）。長さは呼び出し側で検証する。 */
        val KEY_PATTERN = ScriptKvEntity.KEY_PATTERN
    }
}

/**
 * Room 実装。
 */
class DefaultKvRepository(
    private val dao: ScriptKvDao,
) : KvRepository {

    override suspend fun get(entryId: String, key: String): String? {
        require(isValidKey(key)) { "invalid key" }
        return dao.get(entryId, key)?.value
    }

    override suspend fun put(entryId: String, key: String, value: String, now: Long) {
        require(isValidKey(key)) { "invalid key" }
        val valueBytes = value.toByteArray(Charsets.UTF_8).size
        if (valueBytes > KvRepository.MAX_VALUE_BYTES) {
            throw KvQuotaException("value exceeds ${KvRepository.MAX_VALUE_BYTES} bytes")
        }
        val existing = dao.get(entryId, key)?.sizeBytes?.toLong() ?: 0L
        val total = dao.totalBytes(entryId) - existing + valueBytes.toLong()
        if (total > KvRepository.MAX_TOTAL_BYTES) {
            throw KvQuotaException("entry kv exceeds ${KvRepository.MAX_TOTAL_BYTES} bytes")
        }
        dao.put(
            ScriptKvEntity(
                entryId = entryId,
                key = key,
                value = value,
                sizeBytes = valueBytes,
                updatedAt = now,
            ),
        )
    }

    override suspend fun delete(entryId: String, key: String): Boolean {
        require(isValidKey(key)) { "invalid key" }
        return dao.delete(entryId, key) > 0
    }

    override suspend fun keysWithPrefix(entryId: String, prefix: String, limit: Int): List<String> {
        require(prefix.length <= KvRepository.MAX_KEY_CHARS) { "prefix too long" }
        val effective = limit.coerceIn(1, KvRepository.MAX_KEYS_PER_CALL)
        return dao.keysWithPrefix(entryId, prefix, effective)
    }

    override suspend fun totalBytes(entryId: String): Long = dao.totalBytes(entryId)

    private fun isValidKey(key: String): Boolean =
        key.length in 1..KvRepository.MAX_KEY_CHARS && KvRepository.KEY_PATTERN.matches(key)
}
