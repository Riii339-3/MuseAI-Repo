// ASSUMPTION: 設計書 §3.3 の kv.* を実装する。script_kv テーブル（entry 単位・リビジョンをまたいで保持）。
// ASSUMPTION: クォータ（設計書 §2.2）: key は 128 文字 `[A-Za-z0-9_.:-]`、値は 1 キー 64KB、
//             entry 合計 1MB。超過は E_QUOTA。
// ASSUMPTION: kv.keys は最大 500 件（§3.3）。prefix は key の妥当な接頭辞のみ許可する。
// ASSUMPTION: 値はコードとして解釈しない非信頼データ（eval 禁止と対）。
package app.muse.runtime.bridge.tier0

import app.muse.runtime.bridge.ApiDescriptor
import app.muse.runtime.bridge.ArgSchema
import app.muse.runtime.bridge.ArgSpec
import app.muse.runtime.bridge.ArgType
import app.muse.runtime.bridge.JsArgs
import app.muse.runtime.bridge.MuseError
import app.muse.runtime.core.Tier
import app.muse.runtime.data.db.dao.ScriptKvDao
import app.muse.runtime.data.db.entity.ScriptKvEntity

/**
 * kv.get / set / delete / keys（設計書 §3.3）。
 */
object KvApi {

    private const val MAX_KEY_LIST = 500

    fun descriptors(dao: ScriptKvDao, clock: () -> Long = System::currentTimeMillis): List<ApiDescriptor> = listOf(
        ApiDescriptor(
            apiId = "kv.get",
            tier = Tier.SAFE,
            isAsync = true,
            argSchema = ArgSchema(listOf(ArgSpec("key", ArgType.STRING, maxChars = ScriptKvEntity.MAX_KEY_LEN))),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { ctx, args ->
                val key = requireKey(args)
                dao.get(ctx.entryId, key)?.value
            },
        ),
        ApiDescriptor(
            apiId = "kv.set",
            tier = Tier.SAFE,
            isAsync = true,
            argSchema = ArgSchema(
                listOf(
                    ArgSpec("key", ArgType.STRING, maxChars = ScriptKvEntity.MAX_KEY_LEN),
                    ArgSpec("value", ArgType.STRING),
                ),
            ),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { ctx, args ->
                val reader = JsArgs.Reader(args)
                val key = requireKey(args, 0)
                val value = reader.string(1, "value") ?: ""
                val sizeBytes = value.toByteArray(Charsets.UTF_8).size
                if (sizeBytes > ScriptKvEntity.MAX_VALUE_BYTES) {
                    throw MuseError.quota("value exceeds ${ScriptKvEntity.MAX_VALUE_BYTES} bytes")
                }
                val existing = dao.get(ctx.entryId, key)
                val total = dao.totalBytes(ctx.entryId) - (existing?.sizeBytes ?: 0) + sizeBytes
                if (total > ScriptKvEntity.MAX_ENTRY_BYTES) {
                    throw MuseError.quota("entry kv quota exceeded")
                }
                dao.put(
                    ScriptKvEntity(
                        entryId = ctx.entryId,
                        key = key,
                        value = value,
                        sizeBytes = sizeBytes,
                        updatedAt = clock(),
                    ),
                )
                null
            },
        ),
        ApiDescriptor(
            apiId = "kv.delete",
            tier = Tier.SAFE,
            isAsync = true,
            argSchema = ArgSchema(listOf(ArgSpec("key", ArgType.STRING, maxChars = ScriptKvEntity.MAX_KEY_LEN))),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { ctx, args ->
                val key = requireKey(args)
                dao.delete(ctx.entryId, key) > 0
            },
        ),
        ApiDescriptor(
            apiId = "kv.keys",
            tier = Tier.SAFE,
            isAsync = true,
            argSchema = ArgSchema(listOf(ArgSpec("prefix", ArgType.STRING, required = false, maxChars = ScriptKvEntity.MAX_KEY_LEN))),
            rateLimit = null,
            androidPermissions = emptySet(),
            handler = { ctx, args ->
                val prefix = JsArgs.Reader(args).string(0, "prefix", required = false)
                if (prefix == null || prefix.isEmpty()) {
                    dao.keys(ctx.entryId, MAX_KEY_LIST)
                } else {
                    if (!ScriptKvEntity.KEY_PATTERN.matches(prefix + "x")) {
                        throw MuseError.invalidArg("invalid prefix")
                    }
                    dao.keysWithPrefix(ctx.entryId, prefix, MAX_KEY_LIST)
                }
            },
        ),
    )

    private fun requireKey(args: List<Any?>, index: Int = 0): String {
        val key = JsArgs.Reader(args).string(index, "key", maxChars = ScriptKvEntity.MAX_KEY_LEN) ?: ""
        if (key.isEmpty() || !ScriptKvEntity.KEY_PATTERN.matches(key)) {
            throw MuseError.invalidArg("invalid key")
        }
        return key
    }
}
