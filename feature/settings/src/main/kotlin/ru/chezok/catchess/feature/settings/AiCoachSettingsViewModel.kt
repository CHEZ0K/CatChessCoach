package ru.chezok.catchess.feature.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.ai.ApiKeyVault
import ru.chezok.catchess.core.ai.BuiltInCoachProfiles
import ru.chezok.catchess.core.ai.KeySlotStatus
import ru.chezok.catchess.core.data.db.CoachCacheDao
import ru.chezok.catchess.core.data.db.CoachProfileDao
import ru.chezok.catchess.core.data.db.CoachProfileEntity
import ru.chezok.catchess.core.data.repository.CoachTone
import ru.chezok.catchess.core.data.repository.CoachVerbosity
import java.util.UUID
import javax.inject.Inject

@Immutable
data class CoachProfileItemUi(
    val id: String,
    val name: String,
    val systemPrompt: String,
    val tone: CoachTone,
    val verbosity: CoachVerbosity,
    val maxChars: Int,
    val isBuiltIn: Boolean,
    val promptRevision: Int,
)

@Immutable
data class ApiKeySlotUi(
    val slotId: String,
    val title: String,
    val subtitle: String,
    val maskedPreview: String?,
    val status: KeySlotStatus,
)

@Immutable
data class ProfileEditorState(
    val isVisible: Boolean = false,
    val editingId: String? = null,
    val name: String = "",
    val systemPrompt: String = "",
    val tone: CoachTone = CoachTone.SUPPORTIVE,
    val verbosity: CoachVerbosity = CoachVerbosity.SHORT,
    val maxChars: Int = 340,
    val validationError: String? = null,
)

@Immutable
data class AiCoachSettingsUiState(
    val profiles: ImmutableList<CoachProfileItemUi> = persistentListOf(),
    val activeProfileId: String = BuiltInCoachProfiles.DEFAULT_PROFILE_ID,
    val keySlots: ImmutableList<ApiKeySlotUi> = persistentListOf(),
    val openAi: CustomOpenAiSettings = CustomOpenAiSettings(),
    val cacheRowCount: Int = 0,
    val editor: ProfileEditorState = ProfileEditorState(),
    val editingKeySlot: ApiKeySlotUi? = null,
    val statusMessage: String? = null,
)

@HiltViewModel
class AiCoachSettingsViewModel @Inject constructor(
    private val preferencesStore: SettingsPreferencesStore,
    private val apiKeyVault: ApiKeyVault,
    private val coachProfileDao: CoachProfileDao,
    private val coachCacheDao: CoachCacheDao,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiCoachSettingsUiState())
    val uiState: StateFlow<AiCoachSettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val prefs = preferencesStore.aiPreferences.first()
            _uiState.update {
                it.copy(
                    activeProfileId = prefs.activeProfileId,
                    openAi = prefs.openAi,
                )
            }
            refreshKeySlots()
            refreshCacheStats()
        }

        viewModelScope.launch {
            coachProfileDao.observeAll().collect { customEntities ->
                val builtIn = BuiltInCoachProfiles.ALL.map { profile ->
                    CoachProfileItemUi(
                        id = profile.id,
                        name = profile.name,
                        systemPrompt = profile.systemPrompt,
                        tone = mapAiToneToData(profile.tone),
                        verbosity = mapAiVerbosityToData(profile.verbosity),
                        maxChars = profile.lengthLimits.maxExplanationChars,
                        isBuiltIn = true,
                        promptRevision = profile.promptVersion,
                    )
                }
                val custom = customEntities
                    .filterNot { entity -> entity.isBuiltIn || builtIn.any { it.id == entity.id } }
                    .map { entity ->
                        CoachProfileItemUi(
                            id = entity.id,
                            name = entity.name,
                            systemPrompt = entity.systemPrompt,
                            tone = entity.tone,
                            verbosity = entity.verbosity,
                            maxChars = entity.maxChars,
                            isBuiltIn = false,
                            promptRevision = entity.promptRevision,
                        )
                    }
                _uiState.update { it.copy(profiles = (builtIn + custom).toImmutableList()) }
            }
        }
    }

    fun selectActiveProfile(profileId: String) {
        viewModelScope.launch {
            val current = preferencesStore.aiPreferences.first()
            preferencesStore.saveAiPreferences(current.copy(activeProfileId = profileId))
            _uiState.update {
                it.copy(
                    activeProfileId = profileId,
                    statusMessage = "Активный профиль тренера изменён",
                )
            }
        }
    }

    fun openCreateProfile() {
        _uiState.update {
            it.copy(
                editor = ProfileEditorState(
                    isVisible = true,
                    editingId = null,
                    name = "",
                    systemPrompt = "Объясняй позицию коротко и по существу без эмодзи.",
                    tone = CoachTone.ANALYTICAL,
                    verbosity = CoachVerbosity.SHORT,
                    maxChars = 320,
                ),
            )
        }
    }

    fun openEditProfile(profile: CoachProfileItemUi) {
        if (profile.isBuiltIn) return
        _uiState.update {
            it.copy(
                editor = ProfileEditorState(
                    isVisible = true,
                    editingId = profile.id,
                    name = profile.name,
                    systemPrompt = profile.systemPrompt,
                    tone = profile.tone,
                    verbosity = profile.verbosity,
                    maxChars = profile.maxChars,
                ),
            )
        }
    }

    fun dismissProfileEditor() {
        _uiState.update { it.copy(editor = ProfileEditorState()) }
    }

    fun onEditorNameChange(name: String) {
        _uiState.update { it.copy(editor = it.editor.copy(name = name, validationError = null)) }
    }

    fun onEditorPromptChange(prompt: String) {
        _uiState.update { it.copy(editor = it.editor.copy(systemPrompt = prompt, validationError = null)) }
    }

    fun onEditorToneChange(tone: CoachTone) {
        _uiState.update { it.copy(editor = it.editor.copy(tone = tone)) }
    }

    fun onEditorVerbosityChange(verbosity: CoachVerbosity) {
        _uiState.update { it.copy(editor = it.editor.copy(verbosity = verbosity)) }
    }

    fun onEditorMaxCharsChange(maxChars: Int) {
        _uiState.update { it.copy(editor = it.editor.copy(maxChars = maxChars.coerceIn(120, 480))) }
    }

    fun saveProfile() {
        val editor = _uiState.value.editor
        val cleanName = editor.name.trim()
        val cleanPrompt = editor.systemPrompt.trim()
        if (cleanName.isBlank()) {
            _uiState.update {
                it.copy(editor = it.editor.copy(validationError = "Укажите имя профиля"))
            }
            return
        }
        if (cleanPrompt.length < 10) {
            _uiState.update {
                it.copy(editor = it.editor.copy(validationError = "Системный промпт должен быть не короче 10 символов"))
            }
            return
        }
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val id = editor.editingId ?: "custom_${UUID.randomUUID().toString().take(8)}"
            val existing = coachProfileDao.getById(id)
            val entity = CoachProfileEntity(
                id = id,
                name = cleanName,
                isBuiltIn = false,
                avatarKey = "cat_default",
                avatarUri = null,
                systemPrompt = cleanPrompt,
                tone = editor.tone,
                verbosity = editor.verbosity,
                maxChars = editor.maxChars.coerceIn(120, 480),
                promptRevision = (existing?.promptRevision ?: 0) + 1,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
            coachProfileDao.upsert(entity)
            _uiState.update {
                it.copy(
                    editor = ProfileEditorState(),
                    statusMessage = "Профиль \"$cleanName\" сохранён",
                )
            }
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            val deleted = coachProfileDao.deleteCustom(profileId)
            if (deleted > 0) {
                if (_uiState.value.activeProfileId == profileId) {
                    selectActiveProfile(BuiltInCoachProfiles.DEFAULT_PROFILE_ID)
                }
                refreshCacheStats()
                _uiState.update { it.copy(statusMessage = "Пользовательский профиль удалён") }
            }
        }
    }

    fun openKeyEditor(slot: ApiKeySlotUi) {
        _uiState.update { it.copy(editingKeySlot = slot) }
    }

    fun dismissKeyEditor() {
        _uiState.update { it.copy(editingKeySlot = null) }
    }

    /**
     * Stores API key strictly via Android Keystore + Tink AEAD [ApiKeyVault].
     * Zero logging, zero persistence in DataStore or Room.
     */
    fun saveApiKey(slotId: String, rawKey: String) {
        _uiState.update { it.copy(editingKeySlot = null) }
        viewModelScope.launch {
            runCatching {
                apiKeyVault.setKey(slotId, rawKey)
            }.onSuccess {
                refreshKeySlots()
                _uiState.update { it.copy(statusMessage = "Ключ сохранён в защищённом хранилище") }
            }.onFailure {
                _uiState.update { it.copy(statusMessage = "Не удалось сохранить ключ в Keystore/Tink") }
            }
        }
    }

    fun clearApiKey(slotId: String) {
        viewModelScope.launch {
            apiKeyVault.removeKey(slotId)
            refreshKeySlots()
            _uiState.update { it.copy(statusMessage = "Ключ удалён из хранилища") }
        }
    }

    fun clearAllApiKeys() {
        viewModelScope.launch {
            apiKeyVault.clearAll()
            refreshKeySlots()
            _uiState.update { it.copy(statusMessage = "Все API-ключи очищены") }
        }
    }

    fun updateOpenAiSettings(settings: CustomOpenAiSettings) {
        _uiState.update { it.copy(openAi = settings) }
        viewModelScope.launch {
            val current = preferencesStore.aiPreferences.first()
            preferencesStore.saveAiPreferences(current.copy(openAi = settings))
        }
    }

    fun refreshCacheStats() {
        viewModelScope.launch {
            val count = runCatching { coachCacheDao.countAll() }.getOrDefault(0)
            _uiState.update { it.copy(cacheRowCount = count) }
        }
    }

    fun clearCoachCache() {
        viewModelScope.launch {
            runCatching { coachCacheDao.clearAll() }
            refreshCacheStats()
            _uiState.update { it.copy(statusMessage = "Кэш объяснений ИИ-тренера очищен") }
        }
    }

    fun dismissStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private suspend fun refreshKeySlots() {
        val specs = listOf(
            Triple(ApiKeyVault.SLOT_GEMINI_KEY_1, "Gemini Key 1 (основной)", "gemini-2.5-flash / flash-lite"),
            Triple(ApiKeyVault.SLOT_GEMINI_KEY_2, "Gemini Key 2 (резервный)", "автофолбэк при 429 / квоте"),
            Triple(ApiKeyVault.SLOT_CUSTOM_OPENAI, "OpenAI-compatible Key", "Bearer token для своего endpoint"),
        )
        val slots = specs.map { (slotId, title, subtitle) ->
            ApiKeySlotUi(
                slotId = slotId,
                title = title,
                subtitle = subtitle,
                maskedPreview = runCatching { apiKeyVault.getMaskedPreview(slotId) }.getOrNull(),
                status = runCatching { apiKeyVault.getStatus(slotId) }.getOrDefault(KeySlotStatus.MISSING),
            )
        }.toImmutableList()
        _uiState.update { it.copy(keySlots = slots) }
    }

    private fun mapAiToneToData(tone: ru.chezok.catchess.core.ai.CoachTone): CoachTone = when (tone) {
        ru.chezok.catchess.core.ai.CoachTone.WARM -> CoachTone.SUPPORTIVE
        ru.chezok.catchess.core.ai.CoachTone.BALANCED -> CoachTone.ANALYTICAL
        ru.chezok.catchess.core.ai.CoachTone.STRICT -> CoachTone.STRICT
        ru.chezok.catchess.core.ai.CoachTone.WITTY -> CoachTone.CONCISE
    }

    private fun mapAiVerbosityToData(verbosity: ru.chezok.catchess.core.ai.CoachVerbosity): CoachVerbosity = when (verbosity) {
        ru.chezok.catchess.core.ai.CoachVerbosity.CONCISE -> CoachVerbosity.SHORT
        ru.chezok.catchess.core.ai.CoachVerbosity.STANDARD -> CoachVerbosity.MEDIUM
        ru.chezok.catchess.core.ai.CoachVerbosity.DEEP -> CoachVerbosity.DETAILED
    }
}
