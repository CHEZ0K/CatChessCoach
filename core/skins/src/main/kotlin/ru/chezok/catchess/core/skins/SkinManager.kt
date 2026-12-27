package ru.chezok.catchess.core.skins

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Coordinates the active skin composition (`pieceSet`, `boardTheme`, `soundPack`)
 * with hot-swap updates via [activeSkin] so theme/skin changes never restart a game.
 */
class SkinManager(
    context: Context,
    private val skinLoader: SkinLoader,
    private val rendererCache: PieceRendererCache? = null,
    private val audioEngine: ChessAudioEngine? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val skinsRootDir: File = File(context.filesDir, "skins")
) {
    private val stateMutex = Mutex()
    private val selectionFile = File(skinsRootDir, SELECTION_FILE_NAME)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val builtinBoardThemes: List<BoardTheme> = BuiltInSkins.allThemes

    private val _availableSkins = MutableStateFlow<List<SkinPack>>(listOf(BuiltInSkins.defaultPack))
    val availableSkins: StateFlow<List<SkinPack>> = _availableSkins.asStateFlow()

    private val _activeSkin = MutableStateFlow(BuiltInSkins.defaultActiveSkin())
    val activeSkin: StateFlow<ActiveSkin> = _activeSkin.asStateFlow()

    suspend fun initialize(preloadSquarePx: Int = 256) {
        skinLoader.cleanupOrphanStaging()
        refreshInstalledSkins()
        val persisted = readSelection()
        val resolved = resolveActiveSkin(persisted, _availableSkins.value)
        applyActiveSkinInternal(resolved, preloadSquarePx)
    }

    suspend fun refreshInstalledSkins() {
        val installed = skinLoader.listInstalledSkins()
        val all = buildList {
            add(BuiltInSkins.defaultPack)
            addAll(installed)
        }
        _availableSkins.value = all
    }

    suspend fun switchFullSkin(skinId: String, preloadSquarePx: Int = 256): Result<Unit> = stateMutex.withLock {
        val target = _availableSkins.value.firstOrNull { it.id == skinId }
            ?: skinLoader.loadSkin(skinId)
            ?: return@withLock Result.failure(NoSuchElementException("Skin not found: $skinId"))

        val current = _activeSkin.value
        val next = ActiveSkin(
            pieceSetOwnerId = if (target.pieceSet != null) target.id else current.pieceSetOwnerId,
            boardThemeOwnerId = if (target.boardTheme != null) target.id else current.boardThemeOwnerId,
            soundPackOwnerId = if (target.soundPack != null) target.id else current.soundPackOwnerId,
            pieceSet = target.pieceSet ?: current.pieceSet,
            pieceSetRevision = if (target.pieceSet != null) target.revision else current.pieceSetRevision,
            boardTheme = target.boardTheme ?: current.boardTheme,
            soundPack = target.soundPack ?: current.soundPack,
            soundPackRevision = if (target.soundPack != null) target.revision else current.soundPackRevision
        )

        persistSelection(
            ActiveSkinSelection(
                pieceSetOwnerId = next.pieceSetOwnerId,
                boardThemeId = next.boardThemeOwnerId,
                soundPackOwnerId = next.soundPackOwnerId
            )
        )
        applyActiveSkinInternal(next, preloadSquarePx)
        Result.success(Unit)
    }

    suspend fun applyTheme(themeId: String): Result<Unit> {
        return applyParts(boardThemeId = themeId)
    }

    suspend fun applyParts(
        pieceSetSkinId: String? = null,
        boardThemeId: String? = null,
        soundPackSkinId: String? = null,
        preloadSquarePx: Int = 256
    ): Result<Unit> = stateMutex.withLock {
        val skins = _availableSkins.value
        val current = _activeSkin.value

        val pieceOwner = if (pieceSetSkinId != null) {
            skins.firstOrNull { it.id == pieceSetSkinId && it.pieceSet != null }
                ?: return@withLock Result.failure(NoSuchElementException("Piece set not found: $pieceSetSkinId"))
        } else {
            null
        }

        val resolvedBoard: Pair<String, BoardTheme>? = if (boardThemeId != null) {
            BuiltInSkins.themeById(boardThemeId)?.let { it.id to it }
                ?: skins.firstOrNull { it.id == boardThemeId && it.boardTheme != null }?.let {
                    it.id to it.boardTheme!!
                }
                ?: return@withLock Result.failure(NoSuchElementException("Board theme not found: $boardThemeId"))
        } else {
            null
        }

        val soundOwner = if (soundPackSkinId != null) {
            skins.firstOrNull { it.id == soundPackSkinId && it.soundPack != null }
                ?: return@withLock Result.failure(NoSuchElementException("Sound pack not found: $soundPackSkinId"))
        } else {
            null
        }

        val next = ActiveSkin(
            pieceSetOwnerId = pieceOwner?.id ?: current.pieceSetOwnerId,
            boardThemeOwnerId = resolvedBoard?.first ?: current.boardThemeOwnerId,
            soundPackOwnerId = soundOwner?.id ?: current.soundPackOwnerId,
            pieceSet = pieceOwner?.pieceSet ?: current.pieceSet,
            pieceSetRevision = pieceOwner?.revision ?: current.pieceSetRevision,
            boardTheme = resolvedBoard?.second ?: current.boardTheme,
            soundPack = soundOwner?.soundPack ?: current.soundPack,
            soundPackRevision = soundOwner?.revision ?: current.soundPackRevision
        )

        persistSelection(
            ActiveSkinSelection(
                pieceSetOwnerId = next.pieceSetOwnerId,
                boardThemeId = next.boardThemeOwnerId,
                soundPackOwnerId = next.soundPackOwnerId
            )
        )
        applyActiveSkinInternal(next, preloadSquarePx)
        Result.success(Unit)
    }

    private suspend fun applyActiveSkinInternal(next: ActiveSkin, preloadSquarePx: Int) {
        val prev = _activeSkin.value
        val piecesChanged = prev.pieceSetOwnerId != next.pieceSetOwnerId ||
            prev.pieceSetRevision != next.pieceSetRevision
        val soundsChanged = prev.soundPackOwnerId != next.soundPackOwnerId ||
            prev.soundPackRevision != next.soundPackRevision

        val needsPreload = rendererCache != null && (
            piecesChanged || !rendererCache.isSkinPreloaded(next.pieceSet, next.pieceSetRevision, preloadSquarePx)
        )
        if (needsPreload) {
            try {
                rendererCache!!.bindActiveSkin(next.pieceSet, next.pieceSetRevision)
                rendererCache.preloadSkin(next.pieceSet, next.pieceSetRevision, preloadSquarePx)
            } catch (e: Exception) {
                android.util.Log.e("SkinManager", "Failed to preload skin '${next.pieceSet.id}'", e)
            }
        } else {
            rendererCache?.bindActiveSkin(next.pieceSet, next.pieceSetRevision)
        }

        _activeSkin.value = next

        if (audioEngine != null && (soundsChanged || audioEngine.state.value.loadedCount == 0)) {
            audioEngine.preload(next.soundPack, next.soundPackRevision)
        }
    }

    private fun resolveActiveSkin(selection: ActiveSkinSelection, skins: List<SkinPack>): ActiveSkin {
        val defaultPack = BuiltInSkins.defaultPack
        val pieceOwner = skins.firstOrNull { it.id == selection.pieceSetOwnerId && it.pieceSet != null }
            ?: defaultPack
        val boardTheme = BuiltInSkins.themeById(selection.boardThemeId)
            ?: skins.firstOrNull { it.id == selection.boardThemeId && it.boardTheme != null }?.boardTheme
            ?: BuiltInSkins.walnutDark
        val boardOwnerId = BuiltInSkins.themeById(selection.boardThemeId)?.id
            ?: skins.firstOrNull { it.id == selection.boardThemeId && it.boardTheme != null }?.id
            ?: BuiltInSkins.WALNUT_DARK_ID
        val soundOwner = skins.firstOrNull { it.id == selection.soundPackOwnerId && it.soundPack != null }
            ?: defaultPack

        return ActiveSkin(
            pieceSetOwnerId = pieceOwner.id,
            boardThemeOwnerId = boardOwnerId,
            soundPackOwnerId = soundOwner.id,
            pieceSet = pieceOwner.pieceSet ?: BuiltInSkins.defaultPieceSet,
            pieceSetRevision = pieceOwner.revision,
            boardTheme = boardTheme,
            soundPack = soundOwner.soundPack ?: BuiltInSkins.defaultSoundPack,
            soundPackRevision = soundOwner.revision
        )
    }

    private suspend fun readSelection(): ActiveSkinSelection = withContext(ioDispatcher) {
        if (!selectionFile.exists() || !selectionFile.isFile) {
            return@withContext ActiveSkinSelection()
        }
        try {
            json.decodeFromString(ActiveSkinSelection.serializer(), selectionFile.readText())
        } catch (_: Exception) {
            ActiveSkinSelection()
        }
    }

    private suspend fun persistSelection(selection: ActiveSkinSelection) = withContext(ioDispatcher) {
        try {
            skinsRootDir.mkdirs()
            val tmp = File(skinsRootDir, ".selection-${UUID.randomUUID()}.tmp")
            tmp.writeText(json.encodeToString(ActiveSkinSelection.serializer(), selection))
            if (!tmp.renameTo(selectionFile)) {
                tmp.copyTo(selectionFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Non-fatal: active selection remains in memory for this session.
        }
    }

    companion object {
        private const val SELECTION_FILE_NAME = "active_skin.json"
    }
}
