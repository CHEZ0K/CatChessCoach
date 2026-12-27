package ru.chezok.catchess.core.skins

/**
 * Built-in CatChessCoach dark/classic board themes, vector piece set, and sound pack descriptors.
 * All piece SVGs are bundled in `assets/skins/default/pieces/`.
 */
object BuiltInSkins {
    const val DEFAULT_SKIN_ID: String = "default"
    const val DEFAULT_SKIN_NAME: String = "CatChess Dark Default"
    const val DEFAULT_PIECE_SET_NAME: String = "CatChess Neo Vector"
    const val DEFAULT_AUTHOR: String = "CatChessCoach"
    const val DEFAULT_VERSION: String = "1.0.0"
    const val DEFAULT_REVISION: Long = 1L
    const val DEFAULT_LICENSE_NOTE: String = "Original built-in CatChessCoach assets."

    const val WALNUT_DARK_ID: String = "walnut-dark"
    const val CHESS_SLATE_ID: String = "chess-slate"
    const val FOREST_CLASSIC_ID: String = "forest-classic"
    const val MIDNIGHT_STEEL_ID: String = "midnight-steel"
    const val OBSIDIAN_GRAPHITE_ID: String = "obsidian-graphite"

    const val DEFAULT_MOVE_DOT_ARGB: Long = 0x4D0E1115L
    const val DEFAULT_CAPTURE_RING_ARGB: Long = 0x4D0E1115L
    const val DEFAULT_ARROW_BEST_ARGB: Long = 0xCC6FA85BL
    const val DEFAULT_ARROW_THREAT_ARGB: Long = 0xCCD9534FL
    const val DEFAULT_ARROW_USER_ARGB: Long = 0xCCE0A83BL

    val walnutDark: BoardTheme = BoardTheme(
        id = WALNUT_DARK_ID,
        name = "Walnut Dark",
        lightSquareArgb = 0xFFC8B39AL,
        darkSquareArgb = 0xFF6E5442L,
        highlightLastMoveArgb = 0x7A9E7D38L,
        highlightSelectedArgb = 0x80D9A441L,
        highlightCheckArgb = 0xCCE04B4BL,
        highlightPremoveArgb = 0x804B83C3L,
        coordinateLightArgb = 0xFF6E5442L,
        coordinateDarkArgb = 0xFFC8B39AL,
        moveDotArgb = DEFAULT_MOVE_DOT_ARGB,
        captureRingArgb = DEFAULT_CAPTURE_RING_ARGB,
        arrowBestArgb = DEFAULT_ARROW_BEST_ARGB,
        arrowThreatArgb = DEFAULT_ARROW_THREAT_ARGB,
        arrowUserArgb = DEFAULT_ARROW_USER_ARGB,
        boardBorderArgb = 0xFF3A2C22L
    )

    val chessSlate: BoardTheme = BoardTheme(
        id = CHESS_SLATE_ID,
        name = "Chess Slate",
        lightSquareArgb = 0xFFB8C0CCL,
        darkSquareArgb = 0xFF4E5A6BL,
        highlightLastMoveArgb = 0x7A7DA6C8L,
        highlightSelectedArgb = 0x804E9A8EL,
        highlightCheckArgb = 0xCCE25050L,
        highlightPremoveArgb = 0x80A66CC9L,
        coordinateLightArgb = 0xFF4E5A6BL,
        coordinateDarkArgb = 0xFFB8C0CCL,
        moveDotArgb = DEFAULT_MOVE_DOT_ARGB,
        captureRingArgb = DEFAULT_CAPTURE_RING_ARGB,
        arrowBestArgb = DEFAULT_ARROW_BEST_ARGB,
        arrowThreatArgb = DEFAULT_ARROW_THREAT_ARGB,
        arrowUserArgb = DEFAULT_ARROW_USER_ARGB,
        boardBorderArgb = 0xFF262D38L
    )

    val forestClassic: BoardTheme = BoardTheme(
        id = FOREST_CLASSIC_ID,
        name = "Forest Classic",
        lightSquareArgb = 0xFFD8D6C3L,
        darkSquareArgb = 0xFF5F7A52L,
        highlightLastMoveArgb = 0x80C7B94BL,
        highlightSelectedArgb = 0x80E0A838L,
        highlightCheckArgb = 0xCCE04B4BL,
        highlightPremoveArgb = 0x804E7CC4L,
        coordinateLightArgb = 0xFF5F7A52L,
        coordinateDarkArgb = 0xFFD8D6C3L,
        moveDotArgb = DEFAULT_MOVE_DOT_ARGB,
        captureRingArgb = DEFAULT_CAPTURE_RING_ARGB,
        arrowBestArgb = DEFAULT_ARROW_BEST_ARGB,
        arrowThreatArgb = DEFAULT_ARROW_THREAT_ARGB,
        arrowUserArgb = DEFAULT_ARROW_USER_ARGB,
        boardBorderArgb = 0xFF2D3A27L
    )

    val midnightSteel: BoardTheme = BoardTheme(
        id = MIDNIGHT_STEEL_ID,
        name = "Midnight Steel",
        lightSquareArgb = 0xFF8F9BABL,
        darkSquareArgb = 0xFF313A47L,
        highlightLastMoveArgb = 0x805482B3L,
        highlightSelectedArgb = 0x80C89B3CL,
        highlightCheckArgb = 0xCCE54D4DL,
        highlightPremoveArgb = 0x809E62BAL,
        coordinateLightArgb = 0xFF313A47L,
        coordinateDarkArgb = 0xFF8F9BABL,
        moveDotArgb = DEFAULT_MOVE_DOT_ARGB,
        captureRingArgb = DEFAULT_CAPTURE_RING_ARGB,
        arrowBestArgb = DEFAULT_ARROW_BEST_ARGB,
        arrowThreatArgb = DEFAULT_ARROW_THREAT_ARGB,
        arrowUserArgb = DEFAULT_ARROW_USER_ARGB,
        boardBorderArgb = 0xFF171C24L
    )

    val obsidianGraphite: BoardTheme = BoardTheme(
        id = OBSIDIAN_GRAPHITE_ID,
        name = "Obsidian Graphite",
        lightSquareArgb = 0xFF7D828AL,
        darkSquareArgb = 0xFF2E3238L,
        highlightLastMoveArgb = 0x805A8A78L,
        highlightSelectedArgb = 0x80B58E44L,
        highlightCheckArgb = 0xCCD94A4AL,
        highlightPremoveArgb = 0x805E78B8L,
        coordinateLightArgb = 0xFF2E3238L,
        coordinateDarkArgb = 0xFF7D828AL,
        moveDotArgb = DEFAULT_MOVE_DOT_ARGB,
        captureRingArgb = DEFAULT_CAPTURE_RING_ARGB,
        arrowBestArgb = DEFAULT_ARROW_BEST_ARGB,
        arrowThreatArgb = DEFAULT_ARROW_THREAT_ARGB,
        arrowUserArgb = DEFAULT_ARROW_USER_ARGB,
        boardBorderArgb = 0xFF141619L
    )

    val allThemes: List<BoardTheme> = listOf(
        walnutDark,
        chessSlate,
        forestClassic,
        midnightSteel,
        obsidianGraphite
    )

    private val themesById: Map<String, BoardTheme> = allThemes.associateBy { it.id }

    fun themeById(id: String): BoardTheme? = themesById[id]

    val defaultPieceSet: PieceSetSpec by lazy {
        PieceSetSpec(
            id = DEFAULT_SKIN_ID,
            format = PieceFormat.SVG,
            naming = PieceNamingScheme.CHESS_COM,
            safeMarginRatio = 0.0f,
            pieces = PieceCode.ALL.associateWith { code ->
                PieceAssetRef(
                    code = code,
                    format = PieceFormat.SVG,
                    ref = AssetRef.BundledAsset("skins/default/pieces/${code.chessComName}.svg")
                )
            }
        )
    }

    val defaultSoundPack: SoundPack by lazy {
        SoundPack(
            id = DEFAULT_SKIN_ID,
            volumeGain = 1.0f,
            sounds = SoundEvent.entries.associateWith { event ->
                SoundAssetRef(
                    event = event,
                    resolvedFrom = event,
                    format = AudioFormat.WAV,
                    ref = AssetRef.BundledAsset("skins/default/sounds/${event.fileKey}.wav")
                )
            }
        )
    }

    val defaultPack: SkinPack by lazy {
        SkinPack(
            id = DEFAULT_SKIN_ID,
            schemaVersion = 1,
            name = DEFAULT_SKIN_NAME,
            author = DEFAULT_AUTHOR,
            version = DEFAULT_VERSION,
            description = DEFAULT_PIECE_SET_NAME,
            licenseNote = DEFAULT_LICENSE_NOTE,
            source = SkinSource.BUILTIN,
            revision = DEFAULT_REVISION,
            pieceSet = defaultPieceSet,
            boardTheme = walnutDark,
            soundPack = defaultSoundPack,
            report = SkinValidationReport(
                warnings = emptyList(),
                hadManifest = true
            )
        )
    }

    fun defaultActiveSkin(): ActiveSkin = ActiveSkin(
        pieceSetOwnerId = DEFAULT_SKIN_ID,
        boardThemeOwnerId = WALNUT_DARK_ID,
        soundPackOwnerId = DEFAULT_SKIN_ID,
        pieceSet = defaultPieceSet,
        pieceSetRevision = DEFAULT_REVISION,
        boardTheme = walnutDark,
        soundPack = defaultSoundPack,
        soundPackRevision = DEFAULT_REVISION
    )
}
