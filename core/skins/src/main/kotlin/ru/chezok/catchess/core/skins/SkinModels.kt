package ru.chezok.catchess.core.skins

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Canonical identifiers for the 12 chess pieces.
 */
enum class PieceCode(
    val chessComName: String,
    val lichessName: String,
    val isWhite: Boolean
) {
    WP("wp", "wP", true),
    WN("wn", "wN", true),
    WB("wb", "wB", true),
    WR("wr", "wR", true),
    WQ("wq", "wQ", true),
    WK("wk", "wK", true),
    BP("bp", "bP", false),
    BN("bn", "bN", false),
    BB("bb", "bB", false),
    BR("br", "bR", false),
    BQ("bq", "bQ", false),
    BK("bk", "bK", false);

    companion object {
        val ALL: List<PieceCode> = entries

        private val byChessCom: Map<String, PieceCode> = entries.associateBy { it.chessComName }
        private val byLichess: Map<String, PieceCode> = entries.associateBy { it.lichessName }
        private val byLower: Map<String, PieceCode> = entries.associateBy { it.chessComName.lowercase() }

        private val extendedAliases: Map<String, PieceCode> = mapOf(
            "whitepawn" to WP,
            "whiteknight" to WN,
            "whitebishop" to WB,
            "whiterook" to WR,
            "whitequeen" to WQ,
            "whiteking" to WK,
            "blackpawn" to BP,
            "blackknight" to BN,
            "blackbishop" to BB,
            "blackrook" to BR,
            "blackqueen" to BQ,
            "blackking" to BK,
            "wpawn" to WP,
            "wknight" to WN,
            "wbishop" to WB,
            "wrook" to WR,
            "wqueen" to WQ,
            "wking" to WK,
            "bpawn" to BP,
            "bknight" to BN,
            "bbishop" to BB,
            "brook" to BR,
            "bqueen" to BQ,
            "bking" to BK
        )

        fun fromExactChessCom(baseName: String): PieceCode? = byChessCom[baseName]

        fun fromExactLichess(baseName: String): PieceCode? = byLichess[baseName]

        fun fromCaseInsensitive(baseName: String): PieceCode? = byLower[baseName.lowercase()]

        fun fromExtendedAlias(baseName: String): PieceCode? {
            val normalized = baseName.lowercase()
                .replace("_", "")
                .replace("-", "")
                .replace(" ", "")
            return byLower[normalized] ?: extendedAliases[normalized]
        }

        /**
         * Case-aware piece resolution that avoids colliding Chess.com (`wp..bk`)
         * and Lichess (`wP..bK`) names.
         */
        fun fromNameCaseAware(
            baseName: String,
            preferredScheme: PieceNamingScheme? = null
        ): PieceCode? {
            return when (preferredScheme) {
                PieceNamingScheme.CHESS_COM -> fromExactChessCom(baseName)
                PieceNamingScheme.LICHESS -> fromExactLichess(baseName)
                PieceNamingScheme.CUSTOM -> fromExactChessCom(baseName)
                    ?: fromExactLichess(baseName)
                    ?: fromExtendedAlias(baseName)
                null -> fromExactChessCom(baseName)
                    ?: fromExactLichess(baseName)
                    ?: fromExtendedAlias(baseName)
            }
        }
    }
}

/**
 * Supported chess sound events with canonical file keys, arbitration priorities,
 * default volume multipliers, cooldown windows, and fallback chains.
 */
enum class SoundEvent(
    val fileKey: String,
    val priority: Int,
    val defaultVolumeScale: Float,
    val cooldownMs: Long,
    val fallbackChain: List<String>
) {
    GAME_END("game-end", 100, 1.0f, 300L, emptyList()),
    GAME_START("game-start", 95, 0.9f, 300L, emptyList()),
    ILLEGAL("illegal", 90, 0.85f, 120L, emptyList()),
    MOVE_CHECK("move-check", 80, 1.0f, 55L, listOf("capture", "move-self")),
    PROMOTE("promote", 70, 1.0f, 55L, listOf("capture", "move-self")),
    CASTLE("castle", 60, 0.95f, 55L, listOf("move-self")),
    CAPTURE("capture", 50, 1.0f, 55L, listOf("move-self")),
    MOVE_OPPONENT("move-opponent", 40, 0.85f, 55L, listOf("move-self")),
    MOVE_SELF("move-self", 40, 0.9f, 55L, listOf("move-opponent")),
    PREMOVE("premove", 30, 0.65f, 60L, listOf("move-self")),
    TENSECONDS("tenseconds", 20, 0.9f, 900L, emptyList());

    /**
     * Primary fallback event if this sound file is absent from a pack.
     */
    val fallback: SoundEvent?
        get() = fallbackChain.firstOrNull()?.let { fromFileKey(it) }

    val fallbackEvents: List<SoundEvent>
        get() = fallbackChain.mapNotNull { fromFileKey(it) }

    companion object {
        private val byKey: Map<String, SoundEvent> = entries.associateBy { it.fileKey }

        private val aliases: Map<String, SoundEvent> = mapOf(
            "move" to MOVE_SELF,
            "moveself" to MOVE_SELF,
            "piecemove" to MOVE_SELF,
            "normal" to MOVE_SELF,
            "step" to MOVE_SELF,
            "moveopponent" to MOVE_OPPONENT,
            "opponentmove" to MOVE_OPPONENT,
            "oppmove" to MOVE_OPPONENT,
            "moveblack" to MOVE_OPPONENT,
            "take" to CAPTURE,
            "takes" to CAPTURE,
            "captures" to CAPTURE,
            "eat" to CAPTURE,
            "captured" to CAPTURE,
            "castling" to CASTLE,
            "castles" to CASTLE,
            "oo" to CASTLE,
            "check" to MOVE_CHECK,
            "movecheck" to MOVE_CHECK,
            "incheck" to MOVE_CHECK,
            "promotion" to PROMOTE,
            "promotes" to PROMOTE,
            "queuedpromote" to PROMOTE,
            "gamestart" to GAME_START,
            "start" to GAME_START,
            "newgame" to GAME_START,
            "gameend" to GAME_END,
            "gameover" to GAME_END,
            "end" to GAME_END,
            "checkmate" to GAME_END,
            "victory" to GAME_END,
            "draw" to GAME_END,
            "defeat" to GAME_END,
            "error" to ILLEGAL,
            "invalid" to ILLEGAL,
            "wrong" to ILLEGAL,
            "buzzer" to ILLEGAL,
            "fail" to ILLEGAL,
            "lowtime" to TENSECONDS,
            "timewarn" to TENSECONDS,
            "tensec" to TENSECONDS,
            "countdown" to TENSECONDS,
            "clockwarn" to TENSECONDS,
            "10s" to TENSECONDS,
            "pre" to PREMOVE,
            "queue" to PREMOVE,
            "click" to PREMOVE
        )

        fun fromFileKey(key: String): SoundEvent? = byKey[key]

        fun fromHeuristicName(baseName: String): SoundEvent? {
            val normalized = baseName.lowercase()
            byKey[normalized]?.let { return it }
            val stripped = normalized
                .replace("_", "")
                .replace("-", "")
                .replace(" ", "")
            byKey[stripped.lowercase()]?.let { return it }
            return aliases[stripped]
        }
    }
}

enum class SkinSource {
    BUILTIN,
    IMPORTED_MANIFEST,
    IMPORTED_HEURISTIC
}

enum class PieceFormat(val extension: String, val priority: Int) {
    SVG("svg", 3),
    WEBP("webp", 2),
    PNG("png", 1),
    MIXED("", 0);

    companion object {
        fun fromExtension(ext: String): PieceFormat? {
            return when (ext.lowercase().trimStart('.')) {
                "svg" -> SVG
                "webp" -> WEBP
                "png" -> PNG
                else -> null
            }
        }
    }
}

enum class PieceNamingScheme {
    CHESS_COM,
    LICHESS,
    CUSTOM
}

enum class BoardTextureMode {
    NONE,
    FULL_BOARD,
    TILE_PAIR
}

enum class AudioFormat(val extension: String, val priority: Int) {
    OGG("ogg", 4),
    WAV("wav", 3),
    WEBM("webm", 2),
    MP3("mp3", 1);

    companion object {
        fun fromExtension(ext: String): AudioFormat? {
            return when (ext.lowercase().trimStart('.')) {
                "ogg" -> OGG
                "wav" -> WAV
                "webm" -> WEBM
                "mp3" -> MP3
                else -> null
            }
        }
    }
}

@Immutable
@Serializable
sealed interface AssetRef {
    @Serializable
    @SerialName("asset")
    data class BundledAsset(val assetPath: String) : AssetRef

    @Serializable
    @SerialName("file")
    data class LocalFile(val absolutePath: String) : AssetRef
}

@Immutable
@Serializable
data class PieceAssetRef(
    val code: PieceCode,
    val format: PieceFormat,
    val ref: AssetRef
)

@Immutable
@Serializable
data class PieceSetSpec(
    val id: String,
    val format: PieceFormat,
    val naming: PieceNamingScheme,
    val safeMarginRatio: Float = 0.0f,
    val pieces: Map<PieceCode, PieceAssetRef>
) {
    val isComplete: Boolean get() = pieces.size == PieceCode.ALL.size
}

@Immutable
@Serializable
data class BoardTextureSpec(
    val mode: BoardTextureMode = BoardTextureMode.NONE,
    val fullBoard: AssetRef? = null,
    val lightTile: AssetRef? = null,
    val darkTile: AssetRef? = null
)

@Immutable
@Serializable
data class BoardTheme(
    val id: String,
    val name: String,
    val lightSquareArgb: Long,
    val darkSquareArgb: Long,
    val highlightLastMoveArgb: Long,
    val highlightLastMoveLightArgb: Long? = null,
    val highlightLastMoveDarkArgb: Long? = null,
    val highlightSelectedArgb: Long,
    val highlightCheckArgb: Long,
    val highlightPremoveArgb: Long,
    val coordinateLightArgb: Long,
    val coordinateDarkArgb: Long,
    val moveDotArgb: Long,
    val captureRingArgb: Long,
    val arrowBestArgb: Long,
    val arrowThreatArgb: Long,
    val arrowUserArgb: Long,
    val boardBorderArgb: Long,
    val textures: BoardTextureSpec = BoardTextureSpec(BoardTextureMode.NONE)
) {
    companion object {
        private val HEX_COLOR_REGEX = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

        fun parseHexColor(hex: String): Long? {
            val trimmed = hex.trim()
            if (!HEX_COLOR_REGEX.matches(trimmed)) return null
            val raw = trimmed.substring(1)
            val argb = if (raw.length == 6) "FF$raw" else raw
            return argb.toLong(16) and 0xFFFFFFFFL
        }

        fun toHexColor(argb: Long): String {
            return String.format("#%08X", argb and 0xFFFFFFFFL)
        }
    }
}

@Immutable
@Serializable
data class SoundAssetRef(
    val event: SoundEvent,
    val resolvedFrom: SoundEvent,
    val format: AudioFormat,
    val ref: AssetRef
)

@Immutable
@Serializable
data class SoundPack(
    val id: String,
    val volumeGain: Float = 1.0f,
    val sounds: Map<SoundEvent, SoundAssetRef>
)

@Serializable
data class SkinManifest(
    val schemaVersion: Int,
    val id: String,
    val name: String,
    val author: String,
    val description: String? = null,
    val version: String = "1.0.0",
    val pieceSet: PieceSetManifest? = null,
    val boardTheme: BoardThemeManifest? = null,
    val soundPack: SoundPackManifest? = null,
    val licenseNote: String
)

@Serializable
data class PieceSetManifest(
    val format: String,
    val naming: String = "chesscom",
    val directory: String = "pieces",
    val safeMarginRatio: Float = 0.0f,
    val files: Map<String, String>? = null
)

@Serializable
data class BoardThemeManifest(
    val name: String? = null,
    val lightSquare: String,
    val darkSquare: String,
    val highlightLastMove: String,
    val highlightLastMoveLight: String? = null,
    val highlightLastMoveDark: String? = null,
    val highlightSelected: String,
    val highlightCheck: String,
    val highlightPremove: String,
    val coordinateLight: String,
    val coordinateDark: String,
    val moveDot: String? = null,
    val captureRing: String? = null,
    val arrowBest: String? = null,
    val arrowThreat: String? = null,
    val arrowUser: String? = null,
    val boardBorder: String? = null,
    val textures: BoardTexturesManifest? = null
)

@Serializable
data class BoardTexturesManifest(
    val mode: String = "none",
    val board: String? = null,
    val light: String? = null,
    val dark: String? = null
)

@Serializable
data class SoundPackManifest(
    val directory: String = "sounds",
    val volumeGain: Float = 1.0f,
    val files: Map<String, String>? = null
)

enum class SkinValidationWarning {
    MIXED_PIECE_FORMATS,
    INCOMPLETE_PIECE_SET,
    INCOMPLETE_BOARD_TEXTURE,
    MISSING_OPTIONAL_SOUNDS,
    FALLBACK_SOUND_APPLIED,
    AUDIO_MAY_TRUNCATE,
    MISSING_LICENSE_NOTE,
    AUTO_DERIVED_BOARD_COLORS
}

@Immutable
@Serializable
data class SkinValidationReport(
    val warnings: List<SkinValidationWarning> = emptyList(),
    val hadManifest: Boolean
)

@Immutable
@Serializable
data class SkinPack(
    val id: String,
    val schemaVersion: Int,
    val name: String,
    val author: String,
    val version: String,
    val description: String = "",
    val licenseNote: String,
    val source: SkinSource,
    val revision: Long,
    val pieceSet: PieceSetSpec? = null,
    val boardTheme: BoardTheme? = null,
    val soundPack: SoundPack? = null,
    val report: SkinValidationReport
)

@Immutable
data class ActiveSkin(
    val pieceSetOwnerId: String,
    val boardThemeOwnerId: String,
    val soundPackOwnerId: String,
    val pieceSet: PieceSetSpec,
    val pieceSetRevision: Long,
    val boardTheme: BoardTheme,
    val soundPack: SoundPack,
    val soundPackRevision: Long
)

data class SkinImportOptions(
    val replaceExisting: Boolean = false,
    val preferredId: String? = null,
    val copyrightConsentConfirmed: Boolean = false
)

data class SkinImportPreview(
    val detectedName: String,
    val author: String?,
    val licenseNote: String?,
    val hasManifest: Boolean,
    val hasPieces: Boolean,
    val hasBoardTheme: Boolean,
    val hasSounds: Boolean,
    val warnings: List<SkinValidationWarning>
)

sealed interface SkinImportError {
    data class ZipSlipDetected(val entryName: String) : SkinImportError
    data class ZipBombDetected(val reason: String) : SkinImportError
    data class InvalidManifest(val details: String) : SkinImportError
    data class UnsafeSvg(val fileName: String, val reason: String) : SkinImportError
    data class InvalidImage(val fileName: String, val reason: String) : SkinImportError
    data class InvalidAudio(val fileName: String, val reason: String) : SkinImportError
    data class CaseCollision(val details: String) : SkinImportError
    data class IncompleteAssetSet(val details: String) : SkinImportError
    data class SkinIdConflict(val skinId: String) : SkinImportError
    data class ReservedSkinId(val skinId: String) : SkinImportError
    data class IoFailure(val message: String, val cause: Throwable? = null) : SkinImportError
    data object Cancelled : SkinImportError
}

sealed interface SkinImportResult {
    data class Success(
        val skin: SkinPack,
        val warnings: List<SkinValidationWarning>
    ) : SkinImportResult

    data class CopyrightConsentRequired(
        val preview: SkinImportPreview
    ) : SkinImportResult

    data class Failure(
        val error: SkinImportError
    ) : SkinImportResult
}

@Serializable
data class ActiveSkinSelection(
    val pieceSetOwnerId: String = BuiltInSkins.DEFAULT_SKIN_ID,
    val boardThemeId: String = BuiltInSkins.WALNUT_DARK_ID,
    val soundPackOwnerId: String = BuiltInSkins.DEFAULT_SKIN_ID
)
