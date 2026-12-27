package ru.chezok.catchess.core.ai

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.GeneralSecurityException
import java.util.concurrent.ConcurrentHashMap

/**
 * Multi-slot vault for provider API keys.
 * Raw keys are never logged, cached in Room, exported in JSON, or stored in plaintext.
 */
interface ApiKeyVault {
    suspend fun setKey(slotId: String, rawKey: String)
    suspend fun getKey(slotId: String): String?
    suspend fun removeKey(slotId: String)
    suspend fun listSlots(): List<String>
    suspend fun clearAll()
    suspend fun getMaskedPreview(slotId: String): String?
    suspend fun getStatus(slotId: String): KeySlotStatus
    suspend fun markStatus(slotId: String, status: KeySlotStatus, cooldownUntilMs: Long? = null)

    companion object {
        const val SLOT_GEMINI_KEY_1 = "gemini_key_1"
        const val SLOT_GEMINI_KEY_2 = "gemini_key_2"
        const val SLOT_CUSTOM_OPENAI = "custom_openai_key"

        fun maskKey(rawKey: String): String {
            val trimmed = rawKey.trim()
            if (trimmed.length <= 8) return "****"
            return "${trimmed.take(4)}...${trimmed.takeLast(4)}"
        }
    }
}

private val Context.apiKeyVaultDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "catchess_api_key_vault"
)

/**
 * Production Android implementation using Android Keystore + Tink AEAD + Preferences DataStore.
 * Does NOT use deprecated EncryptedSharedPreferences.
 *
 * Ciphertexts are encrypted with AES256_GCM and slotId as AEAD associated data so
 * encrypted blobs cannot be swapped across slots. Corrupted slots are cleaned gracefully.
 */
class KeystoreTinkApiKeyVault(
    private val context: Context,
    private val dataStore: DataStore<Preferences> = context.apiKeyVaultDataStore,
    private val clockMs: () -> Long = System::currentTimeMillis
) : ApiKeyVault {
    private val initMutex = Mutex()

    @Volatile
    private var cachedAead: Aead? = null

    private suspend fun getAead(): Aead? {
        cachedAead?.let { return it }
        return initMutex.withLock {
            cachedAead?.let { return@withLock it }
            try {
                AeadConfig.register()
                val keysetHandle = AndroidKeysetManager.Builder()
                    .withSharedPref(context.applicationContext, KEYSET_NAME, KEYSET_PREF_NAME)
                    .withKeyTemplate(KeyTemplates.get(AEAD_KEY_TEMPLATE))
                    .withMasterKeyUri(MASTER_KEY_URI)
                    .build()
                    .keysetHandle
                val aead = keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
                cachedAead = aead
                aead
            } catch (_: Exception) {
                null
            }
        }
    }

    override suspend fun setKey(slotId: String, rawKey: String) {
        val cleaned = rawKey.trim()
        require(slotId.isNotBlank()) { "slotId must not be blank" }
        if (cleaned.isEmpty()) {
            removeKey(slotId)
            return
        }
        val aead = getAead() ?: throw IllegalStateException("Keystore/Tink AEAD unavailable")
        val cipherBytes = aead.encrypt(
            cleaned.toByteArray(Charsets.UTF_8),
            slotId.toByteArray(Charsets.UTF_8)
        )
        val encoded = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)

        dataStore.edit { prefs ->
            prefs[valueKey(slotId)] = encoded
            prefs[statusKey(slotId)] = KeySlotStatus.CONFIGURED.name
            prefs.remove(cooldownKey(slotId))
        }
    }

    override suspend fun getKey(slotId: String): String? {
        val prefs = dataStore.data.first()
        val encoded = prefs[valueKey(slotId)] ?: return null
        val aead = getAead() ?: return null
        return try {
            val cipherBytes = Base64.decode(encoded, Base64.NO_WRAP)
            val plainBytes = aead.decrypt(cipherBytes, slotId.toByteArray(Charsets.UTF_8))
            String(plainBytes, Charsets.UTF_8)
        } catch (_: GeneralSecurityException) {
            // OEM keystore invalidation or corrupted ciphertext: drop only this slot without crashing.
            removeKey(slotId)
            null
        } catch (_: IllegalArgumentException) {
            removeKey(slotId)
            null
        }
    }

    override suspend fun removeKey(slotId: String) {
        dataStore.edit { prefs ->
            prefs.remove(valueKey(slotId))
            prefs.remove(statusKey(slotId))
            prefs.remove(cooldownKey(slotId))
        }
    }

    override suspend fun listSlots(): List<String> {
        val prefs = dataStore.data.first()
        return prefs.asMap().keys
            .map { it.name }
            .filter { it.startsWith(VALUE_PREFIX) }
            .map { it.removePrefix(VALUE_PREFIX) }
            .sorted()
    }

    override suspend fun clearAll() {
        dataStore.edit { prefs ->
            prefs.clear()
        }
    }

    override suspend fun getMaskedPreview(slotId: String): String? =
        getKey(slotId)?.let(ApiKeyVault::maskKey)

    override suspend fun getStatus(slotId: String): KeySlotStatus {
        val prefs = dataStore.data.first()
        if (prefs[valueKey(slotId)] == null) return KeySlotStatus.MISSING
        val rawStatus = prefs[statusKey(slotId)] ?: return KeySlotStatus.CONFIGURED
        val status = runCatching { KeySlotStatus.valueOf(rawStatus) }.getOrDefault(KeySlotStatus.CONFIGURED)
        if (status == KeySlotStatus.COOLDOWN) {
            val until = prefs[cooldownKey(slotId)] ?: 0L
            if (clockMs() >= until) {
                markStatus(slotId, KeySlotStatus.CONFIGURED, null)
                return KeySlotStatus.CONFIGURED
            }
        }
        return status
    }

    override suspend fun markStatus(slotId: String, status: KeySlotStatus, cooldownUntilMs: Long?) {
        dataStore.edit { prefs ->
            if (prefs[valueKey(slotId)] == null && status != KeySlotStatus.MISSING) return@edit
            prefs[statusKey(slotId)] = status.name
            if (cooldownUntilMs != null && status == KeySlotStatus.COOLDOWN) {
                prefs[cooldownKey(slotId)] = cooldownUntilMs
            } else {
                prefs.remove(cooldownKey(slotId))
            }
        }
    }

    private fun valueKey(slotId: String) = stringPreferencesKey("$VALUE_PREFIX$slotId")
    private fun statusKey(slotId: String) = stringPreferencesKey("$STATUS_PREFIX$slotId")
    private fun cooldownKey(slotId: String) = longPreferencesKey("$COOLDOWN_PREFIX$slotId")

    companion object {
        private const val MASTER_KEY_URI = "android-keystore://catchess_coach_api_key_master"
        private const val KEYSET_NAME = "catchess_api_key_aead_keyset"
        private const val KEYSET_PREF_NAME = "catchess_api_key_aead_keyset_prefs"
        private const val AEAD_KEY_TEMPLATE = "AES256_GCM"
        private const val VALUE_PREFIX = "enc_key_"
        private const val STATUS_PREFIX = "status_"
        private const val COOLDOWN_PREFIX = "cooldown_"
    }
}

/**
 * Thread-safe in-memory vault for deterministic unit tests and headless tooling.
 */
class InMemoryApiKeyVault(
    private val clockMs: () -> Long = System::currentTimeMillis
) : ApiKeyVault {
    private val keys = ConcurrentHashMap<String, String>()
    private val statuses = ConcurrentHashMap<String, KeySlotStatus>()
    private val cooldowns = ConcurrentHashMap<String, Long>()

    override suspend fun setKey(slotId: String, rawKey: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) {
            removeKey(slotId)
        } else {
            keys[slotId] = cleaned
            statuses[slotId] = KeySlotStatus.CONFIGURED
            cooldowns.remove(slotId)
        }
    }

    override suspend fun getKey(slotId: String): String? = keys[slotId]

    override suspend fun removeKey(slotId: String) {
        keys.remove(slotId)
        statuses.remove(slotId)
        cooldowns.remove(slotId)
    }

    override suspend fun listSlots(): List<String> = keys.keys.sorted()

    override suspend fun clearAll() {
        keys.clear()
        statuses.clear()
        cooldowns.clear()
    }

    override suspend fun getMaskedPreview(slotId: String): String? =
        keys[slotId]?.let(ApiKeyVault::maskKey)

    override suspend fun getStatus(slotId: String): KeySlotStatus {
        if (!keys.containsKey(slotId)) return KeySlotStatus.MISSING
        val status = statuses[slotId] ?: KeySlotStatus.CONFIGURED
        if (status == KeySlotStatus.COOLDOWN) {
            val until = cooldowns[slotId] ?: 0L
            if (clockMs() >= until) {
                statuses[slotId] = KeySlotStatus.CONFIGURED
                cooldowns.remove(slotId)
                return KeySlotStatus.CONFIGURED
            }
        }
        return status
    }

    override suspend fun markStatus(slotId: String, status: KeySlotStatus, cooldownUntilMs: Long?) {
        if (!keys.containsKey(slotId) && status != KeySlotStatus.MISSING) return
        statuses[slotId] = status
        if (cooldownUntilMs != null && status == KeySlotStatus.COOLDOWN) {
            cooldowns[slotId] = cooldownUntilMs
        } else {
            cooldowns.remove(slotId)
        }
    }
}
