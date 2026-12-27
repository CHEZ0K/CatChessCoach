package ru.chezok.catchess.feature.settings

import android.net.Uri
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.skins.ActiveSkin
import ru.chezok.catchess.core.skins.AudioEngineState
import ru.chezok.catchess.core.skins.BoardTheme
import ru.chezok.catchess.core.skins.BuiltInSkins
import ru.chezok.catchess.core.skins.ChessAudioEngine
import ru.chezok.catchess.core.skins.PieceRendererCache
import ru.chezok.catchess.core.skins.SkinImportError
import ru.chezok.catchess.core.skins.SkinImportOptions
import ru.chezok.catchess.core.skins.SkinImportPreview
import ru.chezok.catchess.core.skins.SkinImportResult
import ru.chezok.catchess.core.skins.SkinLoader
import ru.chezok.catchess.core.skins.SkinManager
import ru.chezok.catchess.core.skins.SkinPack
import ru.chezok.catchess.core.skins.SoundEvent
import javax.inject.Inject

@Immutable
data class SkinConsentDialogState(
    val uri: Uri,
    val preview: SkinImportPreview,
    val accepted: Boolean = false,
    val replaceExisting: Boolean = false,
)

@Immutable
data class SkinManagerUiState(
    val activeSkin: ActiveSkin = BuiltInSkins.defaultActiveSkin(),
    val builtInThemes: ImmutableList<BoardTheme> = BuiltInSkins.allThemes.toImmutableList(),
    val installedSkins: ImmutableList<SkinPack> = persistentListOf(BuiltInSkins.defaultPack),
    val audioState: AudioEngineState = AudioEngineState(),
    val isImporting: Boolean = false,
    val consentDialog: SkinConsentDialogState? = null,
    val importErrorText: String? = null,
    val statusMessage: String? = null,
)

@HiltViewModel
class SkinManagerViewModel @Inject constructor(
    private val skinManager: SkinManager,
    private val skinLoader: SkinLoader,
    val pieceRendererCache: PieceRendererCache,
    private val audioEngine: ChessAudioEngine,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SkinManagerUiState())
    val uiState: StateFlow<SkinManagerUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            skinManager.activeSkin.collect { active ->
                _uiState.update { it.copy(activeSkin = active) }
            }
        }
        viewModelScope.launch {
            skinManager.availableSkins.collect { list ->
                _uiState.update { it.copy(installedSkins = list.toImmutableList()) }
            }
        }
        viewModelScope.launch {
            audioEngine.state.collect { audio ->
                _uiState.update { it.copy(audioState = audio) }
            }
        }
        viewModelScope.launch {
            skinManager.refreshInstalledSkins()
        }
    }

    fun selectTheme(themeId: String) {
        viewModelScope.launch {
            skinManager.applyTheme(themeId)
                .onSuccess {
                    _uiState.update { it.copy(statusMessage = "Тема доски обновлена без перезапуска партии") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = err.message ?: "Ошибка применения темы") }
                }
        }
    }

    fun selectFullSkin(skinId: String) {
        viewModelScope.launch {
            skinManager.switchFullSkin(skinId)
                .onSuccess {
                    _uiState.update { it.copy(statusMessage = "Скин активирован") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = err.message ?: "Ошибка активации скина") }
                }
        }
    }

    fun deleteSkin(skinId: String) {
        viewModelScope.launch {
            skinLoader.deleteSkin(skinId)
                .onSuccess {
                    skinManager.refreshInstalledSkins()
                    val active = skinManager.activeSkin.value
                    if (active.pieceSetOwnerId == skinId || active.boardThemeOwnerId == skinId || active.soundPackOwnerId == skinId) {
                        skinManager.switchFullSkin(BuiltInSkins.DEFAULT_SKIN_ID)
                    }
                    _uiState.update { it.copy(statusMessage = "Скин удалён") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(statusMessage = err.message ?: "Не удалось удалить скин") }
                }
        }
    }

    fun onZipSelected(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, importErrorText = null) }
            when (val result = skinLoader.importZip(uri, SkinImportOptions(copyrightConsentConfirmed = false))) {
                is SkinImportResult.CopyrightConsentRequired -> {
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            consentDialog = SkinConsentDialogState(
                                uri = uri,
                                preview = result.preview,
                            ),
                        )
                    }
                }
                is SkinImportResult.Success -> {
                    skinManager.refreshInstalledSkins()
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            statusMessage = "Импортирован скин: ${result.skin.name}",
                        )
                    }
                }
                is SkinImportResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            importErrorText = formatSkinImportError(result.error),
                        )
                    }
                }
            }
        }
    }

    fun onToggleConsentAccepted(accepted: Boolean) {
        _uiState.update { state ->
            state.copy(consentDialog = state.consentDialog?.copy(accepted = accepted))
        }
    }

    fun onToggleReplaceExisting(replace: Boolean) {
        _uiState.update { state ->
            state.copy(consentDialog = state.consentDialog?.copy(replaceExisting = replace))
        }
    }

    fun onDismissConsentDialog() {
        _uiState.update { it.copy(consentDialog = null) }
    }

    fun onConfirmConsentImport() {
        val dialog = _uiState.value.consentDialog ?: return
        if (!dialog.accepted) return
        _uiState.update { it.copy(consentDialog = null, isImporting = true, importErrorText = null) }
        viewModelScope.launch {
            val result = skinLoader.importZip(
                sourceUri = dialog.uri,
                options = SkinImportOptions(
                    replaceExisting = dialog.replaceExisting,
                    copyrightConsentConfirmed = true,
                ),
            )
            when (result) {
                is SkinImportResult.Success -> {
                    skinManager.refreshInstalledSkins()
                    skinManager.switchFullSkin(result.skin.id)
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            statusMessage = "Установлен и активирован: ${result.skin.name}",
                        )
                    }
                }
                is SkinImportResult.CopyrightConsentRequired -> {
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            consentDialog = SkinConsentDialogState(dialog.uri, result.preview),
                        )
                    }
                }
                is SkinImportResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            importErrorText = formatSkinImportError(result.error),
                        )
                    }
                }
            }
        }
    }

    fun playTestSound(event: SoundEvent) {
        audioEngine.playEvent(event)
    }

    fun setVolume(volume: Float) {
        audioEngine.setVolume(volume)
    }

    fun setMuted(muted: Boolean) {
        audioEngine.setMuted(muted)
    }

    fun setHapticsEnabled(enabled: Boolean) {
        audioEngine.setHapticsEnabled(enabled)
    }

    fun setRespectSilentMode(respect: Boolean) {
        audioEngine.setRespectSilentMode(respect)
    }

    fun dismissImportError() {
        _uiState.update { it.copy(importErrorText = null) }
    }

    fun dismissStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    companion object {
        fun formatSkinImportError(error: SkinImportError): String = when (error) {
            is SkinImportError.ZipSlipDetected ->
                "Отклонено (безопасность): обнаружен выход за пределы каталога (Zip Slip) в \"${error.entryName}\"."
            is SkinImportError.ZipBombDetected ->
                "Отклонено (безопасность): подозрительно большой архив (Zip Bomb). ${error.reason}"
            is SkinImportError.InvalidManifest ->
                "Некорректный манифест catchess-skin.json: ${error.details}"
            is SkinImportError.UnsafeSvg ->
                "Небезопасный SVG \"${error.fileName}\": ${error.reason}"
            is SkinImportError.InvalidImage ->
                "Повреждённое изображение \"${error.fileName}\": ${error.reason}"
            is SkinImportError.InvalidAudio ->
                "Некорректный аудиофайл \"${error.fileName}\": ${error.reason}"
            is SkinImportError.CaseCollision ->
                "Конфликт регистра имён файлов в архиве: ${error.details}"
            is SkinImportError.IncompleteAssetSet ->
                "Неполный набор ресурсов: ${error.details}"
            is SkinImportError.SkinIdConflict ->
                "Скин с идентификатором \"${error.skinId}\" уже установлен. Включите замену существующего."
            is SkinImportError.ReservedSkinId ->
                "Идентификатор \"${error.skinId}\" зарезервирован для встроенного скина."
            is SkinImportError.IoFailure ->
                "Ошибка чтения или записи архива: ${error.message}"
            SkinImportError.Cancelled ->
                "Импорт отменён пользователем."
        }
    }
}
