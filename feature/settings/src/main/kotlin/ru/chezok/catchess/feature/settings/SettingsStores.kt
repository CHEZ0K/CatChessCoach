package ru.chezok.catchess.feature.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ru.chezok.catchess.core.ai.BuiltInCoachProfiles
import ru.chezok.catchess.core.engine.StockfishProConfig
import javax.inject.Inject
import javax.inject.Singleton

private val Context.catChessSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "catchess_feature_settings",
)

@Serializable
data class CustomOpenAiSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "http://127.0.0.1:11434/v1",
    val model: String = "llama3.1",
    val requiresApiKey: Boolean = false,
    val supportsJsonSchema: Boolean = true,
)

@Serializable
data class AiCoachPreferences(
    val activeProfileId: String = BuiltInCoachProfiles.DEFAULT_PROFILE_ID,
    val openAi: CustomOpenAiSettings = CustomOpenAiSettings(),
    val primaryModel: String = "gemini-2.5-flash",
    val fallbackModel: String = "gemini-2.5-flash-lite",
)

/**
 * Local DataStore-backed persistence for Stockfish Pro engine tuning and AI coach preferences.
 * API keys are NEVER stored here — they live strictly inside KeystoreTinkApiKeyVault.
 */
@Singleton
class SettingsPreferencesStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val stockfishConfig: Flow<StockfishProConfig> = context.catChessSettingsDataStore.data.map { prefs ->
        val raw = prefs[KEY_STOCKFISH_CONFIG]
        if (raw.isNullOrBlank()) {
            StockfishProConfig()
        } else {
            runCatching { json.decodeFromString(StockfishProConfig.serializer(), raw) }
                .getOrDefault(StockfishProConfig())
        }
    }

    val aiPreferences: Flow<AiCoachPreferences> = context.catChessSettingsDataStore.data.map { prefs ->
        val raw = prefs[KEY_AI_PREFERENCES]
        if (raw.isNullOrBlank()) {
            AiCoachPreferences()
        } else {
            runCatching { json.decodeFromString(AiCoachPreferences.serializer(), raw) }
                .getOrDefault(AiCoachPreferences())
        }
    }

    val openingBookEnabled: Flow<Boolean> = context.catChessSettingsDataStore.data.map { prefs ->
        prefs[KEY_OPENING_BOOK_ENABLED] ?: true
    }

    suspend fun saveStockfishConfig(config: StockfishProConfig) {
        val encoded = json.encodeToString(StockfishProConfig.serializer(), config)
        context.catChessSettingsDataStore.edit { prefs ->
            prefs[KEY_STOCKFISH_CONFIG] = encoded
        }
    }

    suspend fun saveAiPreferences(preferences: AiCoachPreferences) {
        val encoded = json.encodeToString(AiCoachPreferences.serializer(), preferences)
        context.catChessSettingsDataStore.edit { prefs ->
            prefs[KEY_AI_PREFERENCES] = encoded
        }
    }

    suspend fun setOpeningBookEnabled(enabled: Boolean) {
        context.catChessSettingsDataStore.edit { prefs ->
            prefs[KEY_OPENING_BOOK_ENABLED] = enabled
        }
    }

    companion object {
        private val KEY_STOCKFISH_CONFIG = stringPreferencesKey("stockfish_pro_config_json")
        private val KEY_AI_PREFERENCES = stringPreferencesKey("ai_coach_preferences_json")
        private val KEY_OPENING_BOOK_ENABLED = booleanPreferencesKey("opening_book_enabled")
    }
}
