package ru.chezok.catchess.core.analytics

import kotlinx.serialization.Serializable
import ru.chezok.catchess.core.chess.Color

/**
 * Re-exports the canonical [ru.chezok.catchess.core.chess.GamePhase] so all modules share one enum.
 */
typealias GamePhase = ru.chezok.catchess.core.chess.GamePhase

/**
 * Type of engine evaluation score. Prevents mixing centipawns, forced mates, and Syzygy TB outcomes.
 */
@Serializable
enum class ScoreType {
    CP,
    MATE,
    TABLEBASE
}

/**
 * Syzygy Tablebase theoretical outcome relative to the score perspective.
 */
@Serializable
enum class TablebaseOutcome {
    TB_WIN,
    CURSED_WIN,
    DRAW,
    BLESSED_LOSS,
    TB_LOSS;

    fun negate(): TablebaseOutcome = when (this) {
        TB_WIN -> TB_LOSS
        CURSED_WIN -> BLESSED_LOSS
        DRAW -> DRAW
        BLESSED_LOSS -> CURSED_WIN
        TB_LOSS -> TB_WIN
    }
}

/**
 * Source used to convert engine evaluations into Win% consistently across an entire game.
 */
@Serializable
enum class WinRateSource {
    STOCKFISH_WDL,
    LICHESS_CP
}

/**
 * Strictly typed evaluation value.
 *
 * Perspective convention:
 * - Stored as WHITE_POV for Eval Bar, Eval Graph, and persisted game evaluations.
 * - Converted to MOVER_POV via [forSide] / [negate] before computing deltaWinPct and classifications.
 */
@Serializable
data class ScoreValue(
    val type: ScoreType,
    val cp: Int? = null,
    val mate: Int? = null,
    val tbOutcome: TablebaseOutcome? = null,
    val dtz: Int? = null
) {
    init {
        when (type) {
            ScoreType.CP -> requireNotNull(cp) { "ScoreType.CP requires non-null cp" }
            ScoreType.MATE -> requireNotNull(mate) { "ScoreType.MATE requires non-null mate" }
            ScoreType.TABLEBASE -> requireNotNull(tbOutcome) { "ScoreType.TABLEBASE requires non-null tbOutcome" }
        }
    }

    /**
     * Inverts the perspective of this score (WHITE_POV <-> BLACK_POV or SIDE_TO_MOVE <-> opponent).
     */
    fun negate(): ScoreValue = when (type) {
        ScoreType.CP -> copy(cp = -(cp ?: 0))
        ScoreType.MATE -> copy(mate = -(mate ?: 0))
        ScoreType.TABLEBASE -> copy(
            tbOutcome = (tbOutcome ?: TablebaseOutcome.DRAW).negate(),
            dtz = dtz?.let { -it }
        )
    }

    /**
     * Converts a WHITE_POV score into the perspective of [side].
     */
    fun forSide(side: Color): ScoreValue = if (side == Color.WHITE) this else negate()

    fun isWinningMate(): Boolean = type == ScoreType.MATE && (mate ?: 0) > 0

    fun isLosingMate(): Boolean = type == ScoreType.MATE && (mate ?: 0) < 0

    fun isMate(): Boolean = type == ScoreType.MATE

    fun isTablebaseWin(): Boolean = type == ScoreType.TABLEBASE && tbOutcome == TablebaseOutcome.TB_WIN

    fun isTablebaseLoss(): Boolean = type == ScoreType.TABLEBASE && tbOutcome == TablebaseOutcome.TB_LOSS

    /**
     * Formats this score for compact UI display (e.g. "+1.35", "M+3", "-M2", "TBW").
     */
    fun formatCompact(): String = when (type) {
        ScoreType.CP -> {
            val value = (cp ?: 0) / 100.0
            if (value > 0) String.format(java.util.Locale.US, "+%.2f", value)
            else String.format(java.util.Locale.US, "%.2f", value)
        }
        ScoreType.MATE -> {
            val m = mate ?: 0
            when {
                m > 0 -> "M+$m"
                m < 0 -> "-M${-m}"
                else -> "M0"
            }
        }
        ScoreType.TABLEBASE -> when (tbOutcome) {
            TablebaseOutcome.TB_WIN -> "TBW"
            TablebaseOutcome.CURSED_WIN -> "CW"
            TablebaseOutcome.DRAW -> "TBD"
            TablebaseOutcome.BLESSED_LOSS -> "BL"
            TablebaseOutcome.TB_LOSS -> "TBL"
            null -> "TBD"
        }
    }

    companion object {
        const val TB_CP_THRESHOLD = 19_000

        fun fromCp(cp: Int): ScoreValue = ScoreValue(type = ScoreType.CP, cp = cp)

        fun fromMate(mate: Int): ScoreValue = ScoreValue(type = ScoreType.MATE, mate = mate)

        fun fromTablebase(outcome: TablebaseOutcome, dtz: Int? = null): ScoreValue =
            ScoreValue(type = ScoreType.TABLEBASE, tbOutcome = outcome, dtz = dtz)

        /**
         * Parses a raw centipawn value that may encode a Syzygy tablebase score when pieceCount <= maxSyzygyPieces.
         */
        fun fromCpOrTablebase(
            cp: Int,
            pieceCount: Int,
            maxSyzygyPieces: Int = 7
        ): ScoreValue {
            if (pieceCount <= maxSyzygyPieces && kotlin.math.abs(cp) >= TB_CP_THRESHOLD) {
                return if (cp > 0) {
                    fromTablebase(TablebaseOutcome.TB_WIN, dtz = (20_000 - cp).coerceAtLeast(0))
                } else {
                    fromTablebase(TablebaseOutcome.TB_LOSS, dtz = (20_000 + cp).coerceAtLeast(0))
                }
            }
            return fromCp(cp)
        }
    }
}

/**
 * Native Stockfish UCI_ShowWDL triple in per-mille units (win + draw + loss == 1000).
 */
@Serializable
data class WdlStats(
    val win: Int,
    val draw: Int,
    val loss: Int
) {
    init {
        val sum = win + draw + loss
        require(win >= 0 && draw >= 0 && loss >= 0 && sum in 999..1001) {
            "Invalid WDL triple: ($win, $draw, $loss)"
        }
    }

    fun normalized(): WdlStats {
        val diff = 1000 - (win + draw + loss)
        return if (diff == 0) this else copy(draw = (draw + diff).coerceIn(0, 1000))
    }

    fun negate(): WdlStats = WdlStats(win = loss, draw = draw, loss = win)

    fun forSide(side: Color): WdlStats = if (side == Color.WHITE) this else negate()

    /** Expected points in [0.0, 1.0]. */
    fun expectedPoints(): Double = (win + 0.5 * draw) / 1000.0

    /** Win percentage (including half of draw) in [0.0, 100.0]. */
    fun winPct(): Double = expectedPoints() * 100.0
}

/**
 * Canonical 10-category move classification with WCAG 2.1 AA palette (doc 10 / Agent 6 SSoT).
 * Only U+2605 (BLACK STAR) and U+00D7 (MULTIPLICATION SIGN) are used as non-ASCII badge glyphs.
 */
@Serializable
enum class MoveClassification(
    val symbol: String,
    val labelRu: String,
    val badgeHex: String,
    val glyphHex: String,
    val nag: String?,
    val sortOrder: Int
) {
    BOOK(
        symbol = "BK",
        labelRu = "Книжный ход",
        badgeHex = "#D5A47D",
        glyphHex = "#121210",
        nag = null,
        sortOrder = 0
    ),
    BRILLIANT(
        symbol = "!!",
        labelRu = "Блестящий ход",
        badgeHex = "#26C2A3",
        glyphHex = "#121210",
        nag = "$3",
        sortOrder = 1
    ),
    GREAT(
        symbol = "!",
        labelRu = "Единственный ход",
        badgeHex = "#74A9D8",
        glyphHex = "#121210",
        nag = "$1",
        sortOrder = 2
    ),
    BEST(
        symbol = "★",
        labelRu = "Лучший ход",
        badgeHex = "#81B64C",
        glyphHex = "#121210",
        nag = null,
        sortOrder = 3
    ),
    EXCELLENT(
        symbol = "EX",
        labelRu = "Отличный ход",
        badgeHex = "#9BC25B",
        glyphHex = "#121210",
        nag = null,
        sortOrder = 4
    ),
    GOOD(
        symbol = "GD",
        labelRu = "Хороший ход",
        badgeHex = "#8DA870",
        glyphHex = "#121210",
        nag = null,
        sortOrder = 5
    ),
    MISS(
        symbol = "×",
        labelRu = "Упущенный шанс",
        badgeHex = "#FF8066",
        glyphHex = "#121210",
        nag = null,
        sortOrder = 6
    ),
    INACCURACY(
        symbol = "?!",
        labelRu = "Неточность",
        badgeHex = "#F7C631",
        glyphHex = "#121210",
        nag = "$6",
        sortOrder = 7
    ),
    MISTAKE(
        symbol = "?",
        labelRu = "Ошибка",
        badgeHex = "#FFA459",
        glyphHex = "#121210",
        nag = "$2",
        sortOrder = 8
    ),
    BLUNDER(
        symbol = "??",
        labelRu = "Зевок",
        badgeHex = "#FF6E5E",
        glyphHex = "#121210",
        nag = "$4",
        sortOrder = 9
    );

    val badgeColorArgb: Long
        get() = 0xFF000000L or badgeHex.removePrefix("#").toLong(16)

    val glyphColorArgb: Long
        get() = 0xFF000000L or glyphHex.removePrefix("#").toLong(16)
}

/**
 * 14 deterministic tactical/positional motifs emitted as verified facts for AI coach context.
 */
@Serializable
enum class TacticalMotif {
    FORK,
    DOUBLE_ATTACK,
    ABSOLUTE_PIN,
    RELATIVE_PIN,
    SKEWER,
    DISCOVERED_CHECK,
    DISCOVERED_ATTACK,
    HANGING_PIECE,
    MATE_THREAT,
    OVERLOADED_DEFENDER,
    PASSED_PAWN,
    SACRIFICE,
    CENTER_LOSS,
    BACK_RANK_WEAKNESS
}

/**
 * Machine-verified motif occurrence with exact involved squares and metadata.
 */
@Serializable
data class DetectedMotif(
    val motif: TacticalMotif,
    val attackerSquare: Int? = null,
    val targetSquares: List<Int> = emptyList(),
    val involvedSquares: List<Int> = emptyList(),
    val valueCp: Int = 0,
    val isSound: Boolean? = null,
    val isRoyalFork: Boolean = false,
    val mateIn: Int? = null,
    val threatMoveUci: String? = null,
    val createdByMove: Boolean = false,
    val isProtected: Boolean = false
)

/**
 * Input contract for classifying a single half-move.
 * All scores and WDL triples are strictly in WHITE_POV; [MoveClassifier] converts them to MOVER_POV.
 */
@Serializable
data class ClassificationInput(
    val plyIndex: Int,
    val fullMoveNumber: Int = (plyIndex / 2) + 1,
    val mover: Color,
    val moveUci: String,
    val pv1Uci: String? = null,
    val evalBeforeWhite: ScoreValue,
    val wdlBeforeWhite: WdlStats? = null,
    val evalPv2White: ScoreValue? = null,
    val wdlPv2White: WdlStats? = null,
    val evalAfterWhite: ScoreValue,
    val wdlAfterWhite: WdlStats? = null,
    val multiPvCount: Int = 1,
    val legalMoveCount: Int = 20,
    val isInBook: Boolean = false,
    val isCapture: Boolean = false,
    val seeMoveCp: Int = 0,
    val seeQuietExposedCp: Int = 0,
    val oppPrevClassification: MoveClassification? = null,
    val oppPrevDeltaWinPct: Double = 0.0,
    val phase: GamePhase = GamePhase.MIDDLEGAME,
    val winRateSource: WinRateSource = WinRateSource.LICHESS_CP,
    val materialAfterMove: Int = 58
)

/**
 * Result of classifying a single half-move.
 */
@Serializable
data class ClassificationResult(
    val plyIndex: Int,
    val mover: Color,
    val phase: GamePhase,
    val winPctBefore: Double,
    val winPctPv2: Double?,
    val winPctAfter: Double,
    val deltaWinPct: Double,
    val moveAccuracy: Double,
    val evalBarAfterWhite: Float,
    val seeMoveCp: Int,
    val classification: MoveClassification,
    val isForced: Boolean,
    val isTrivialPosition: Boolean,
    val motifs: List<DetectedMotif> = emptyList()
)

/**
 * Per-ply data point used by [AccuracyEngine] to aggregate side and phase accuracy.
 */
@Serializable
data class MoveAccuracyPoint(
    val plyIndex: Int,
    val mover: Color,
    val phase: GamePhase,
    val winPctBefore: Double,
    val winPctAfter: Double,
    val winPctAfterWhite: Double,
    val deltaWinPct: Double = kotlin.math.max(0.0, winPctBefore - winPctAfter),
    val moveAccuracy: Double = AccuracyEngine.moveAccuracy(winPctBefore, winPctAfter),
    val classification: MoveClassification,
    val isForced: Boolean = false,
    val isTrivialPosition: Boolean = false
)

/**
 * Accuracy breakdown for a single game phase.
 */
@Serializable
data class PhaseAccuracy(
    val phase: GamePhase,
    val moveCount: Int,
    val accuracy: Double?
)

/**
 * Aggregated accuracy and classification summary for one side (or a supplied list of moves).
 */
@Serializable
data class GameAccuracySummary(
    val overallAccuracy: Double?,
    val volatilityWeightedMean: Double?,
    val harmonicMean: Double?,
    val estimatedGameElo: Int?,
    val countedMoves: Int,
    val avgDeltaWinPct: Double?,
    val maxBestMoveStreak: Int,
    val byPhase: Map<GamePhase, PhaseAccuracy>,
    val classificationCounts: Map<MoveClassification, Int>
)
