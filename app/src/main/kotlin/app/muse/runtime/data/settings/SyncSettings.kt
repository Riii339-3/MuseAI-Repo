// ASSUMPTION: 設計書 §2.2 / §2.5 のとおり、GAS URL と共有シークレットは DB に置かず、
//             Keystore の AES-GCM 鍵で暗号化して DataStore に保存する。
// ASSUMPTION: 鍵は Android Keystore の AES-256-GCM（`muse_sync_settings_v1`）。
//             端末認証は要求しない（同期はバックグラウンドで走るため）。
// ASSUMPTION: DataStore には暗号文（base64）+ IV（base64）+ 鍵バージョンだけを置く。
//             平文はメモリ上でのみ扱い、ログ・例外に出さない（INV-8）。
// ASSUMPTION: GAS URL の検証は https と空でないホストのみ（形式の最終検証は SheetApiClient）。
// ASSUMPTION: 同期の有効/無効、同期間隔（分）も同じ DataStore に置く。間隔は 15 分以上・24 時間以下。
//             設計書 §1.5 の「同期間隔の入力」に対応する。
// ASSUMPTION: 秘密の読み出し（[sharedSecret]）は suspend。UI からは呼ばず、同期処理からのみ呼ぶ。
package app.muse.runtime.data.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 同期設定（設計書 §1.5 / §2.5）。
 */
data class SyncConfig(
    /** 同期の有効/無効。 */
    val enabled: Boolean,
    /** 同期間隔（分）。15..1440。 */
    val intervalMinutes: Int,
    /** GAS Web App の URL（未設定は null）。 */
    val gasUrl: String?,
    /** 共有シークレットが設定済みか（値そのものは返さない）。 */
    val hasSharedSecret: Boolean,
) {
    val isReady: Boolean get() = gasUrl != null
}

/**
 * 設定の永続化（暗号化）。
 */
interface SyncSettings {
    fun observe(): Flow<SyncConfig>

    suspend fun current(): SyncConfig

    /**
     * GAS URL を保存する。
     *
     * @throws IllegalArgumentException https 以外・不正な URL
     */
    suspend fun setGasUrl(url: String?)

    /**
     * 共有シークレットを保存する（null で削除）。
     *
     * @throws IllegalArgumentException 32 文字未満
     */
    suspend fun setSharedSecret(secret: String?)

    /** 共有シークレット（未設定は null）。同期処理からのみ呼ぶ。 */
    suspend fun sharedSecret(): String?

    suspend fun setEnabled(enabled: Boolean)

    /**
     * 同期間隔を保存する。
     *
     * @throws IllegalArgumentException 15..1440 の範囲外
     */
    suspend fun setIntervalMinutes(minutes: Int)

    companion object {
        const val MIN_INTERVAL_MINUTES = 15
        const val MAX_INTERVAL_MINUTES = 24 * 60
        const val DEFAULT_INTERVAL_MINUTES = 60

        /** 共有シークレットの最小長（保守値。GAS 側の実装に合わせて長めに取る）。 */
        const val MIN_SECRET_LENGTH = 32
    }
}

/**
 * DataStore + Keystore 実装。
 */
class EncryptedSyncSettings(
    private val dataStore: DataStore<Preferences>,
    private val cipher: SecretCipher = KeystoreSecretCipher(),
) : SyncSettings {

    override fun observe(): Flow<SyncConfig> = dataStore.data.map { prefs -> toConfig(prefs) }

    override suspend fun current(): SyncConfig = toConfig(dataStore.data.first())

    override suspend fun setGasUrl(url: String?) {
        val normalized = url?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized != null) {
            require(normalized.startsWith("https://")) { "GAS URL must be https" }
            val host = runCatching { java.net.URI(normalized).host }.getOrNull()
            require(!host.isNullOrEmpty()) { "GAS URL has no host" }
        }
        dataStore.edit { prefs ->
            if (normalized == null) {
                prefs.remove(KEY_GAS_URL)
            } else {
                // URL は秘密ではないが、設定全体を同じ保護方針で扱う（端末バックアップ等への露出を避ける）
                prefs[KEY_GAS_URL] = cipher.encrypt(normalized)
            }
        }
    }

    override suspend fun setSharedSecret(secret: String?) {
        if (secret == null) {
            dataStore.edit { prefs -> prefs.remove(KEY_SHARED_SECRET) }
            return
        }
        require(secret.length >= SyncSettings.MIN_SECRET_LENGTH) {
            "shared secret must be at least ${SyncSettings.MIN_SECRET_LENGTH} characters"
        }
        dataStore.edit { prefs -> prefs[KEY_SHARED_SECRET] = cipher.encrypt(secret) }
    }

    override suspend fun sharedSecret(): String? {
        val stored = dataStore.data.first()[KEY_SHARED_SECRET] ?: return null
        return runCatching { cipher.decrypt(stored) }.getOrNull()
    }

    override suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_ENABLED] = enabled }
    }

    override suspend fun setIntervalMinutes(minutes: Int) {
        require(minutes in SyncSettings.MIN_INTERVAL_MINUTES..SyncSettings.MAX_INTERVAL_MINUTES) {
            "interval must be ${SyncSettings.MIN_INTERVAL_MINUTES}..${SyncSettings.MAX_INTERVAL_MINUTES} minutes"
        }
        dataStore.edit { prefs -> prefs[KEY_INTERVAL_MINUTES] = minutes }
    }

    private fun toConfig(prefs: Preferences): SyncConfig {
        val gasUrl = prefs[KEY_GAS_URL]?.let { stored -> runCatching { cipher.decrypt(stored) }.getOrNull() }
        val hasSecret = prefs[KEY_SHARED_SECRET] != null
        return SyncConfig(
            enabled = prefs[KEY_ENABLED] ?: false,
            intervalMinutes = prefs[KEY_INTERVAL_MINUTES] ?: SyncSettings.DEFAULT_INTERVAL_MINUTES,
            gasUrl = gasUrl,
            hasSharedSecret = hasSecret,
        )
    }

    private companion object {
        val KEY_ENABLED = booleanPreferencesKey("sync_enabled")
        val KEY_INTERVAL_MINUTES = intPreferencesKey("sync_interval_minutes")
        val KEY_GAS_URL = stringPreferencesKey("gas_url_enc")
        val KEY_SHARED_SECRET = stringPreferencesKey("shared_secret_enc")
    }
}

/**
 * 文字列の暗号化・復号（テストでは差し替える）。
 */
interface SecretCipher {
    /** 平文を「iv:ciphertext」の base64 形式へ。 */
    fun encrypt(plain: String): String

    /** 「iv:ciphertext」を復号する。 */
    fun decrypt(stored: String): String
}

/**
 * Keystore の AES-256-GCM 実装。
 */
class KeystoreSecretCipher(
    private val keyAlias: String = KEY_ALIAS,
) : SecretCipher {

    private val lock = Any()

    @Volatile
    private var cachedKey: SecretKey? = null

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, requireKey())
        val cipherText = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipherText, Base64.NO_WRAP)
    }

    override fun decrypt(stored: String): String {
        val parts = stored.split(":")
        require(parts.size == 2) { "invalid cipher text" }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val cipherText = Base64.decode(parts[1], Base64.NO_WRAP)
        require(iv.size == GCM_IV_BYTES) { "invalid iv" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, requireKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(cipherText).toString(Charsets.UTF_8)
    }

    private fun requireKey(): SecretKey =
        cachedKey ?: synchronized(lock) {
            cachedKey ?: loadOrCreateKey().also { cachedKey = it }
        }

    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        const val KEY_ALIAS = "muse_sync_settings_v1"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
