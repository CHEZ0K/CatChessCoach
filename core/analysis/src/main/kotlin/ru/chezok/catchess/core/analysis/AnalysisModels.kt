package ru.chezok.catchess.core.analysis

import kotlinx.serialization.Serializable
import ru.chezok.catchess.core.analytics.GameAccuracySummary
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.TacticalMotif
import ru.chezok.catchess.core.analytics.WdlStats
import ru.chezok.catchess.core.chess.GamePhase

/**
 * Preset budgets for the two-pass Game Review pipeline.
 */
@Serializable
enum class AnalysisPreset {
    FAST,
    BALANCED,
    DEEP,
    CUSTOM
}

/**
 * High-level stage of the Game Review pipeline.
 */
@Serializable
enum class ReviewStage {
    PREPARING,
    PASS1_FAST_SCAN,
    PASS2_DEEP_CRITICAL,
    THREAT_SCAN,
    FINALIZING,
    COMPLETED,
    CANCELLED
}

/**
 * Configuration parameters controlling Pass 1, Pass 2, Threat Arrow, and caching behavior.
 */
@Serializable
data class AnalysisConfig(
    val preset: AnalysisPreset = AnalysisPreset.BALANCED,
    val pass1Depth: Int = 14,
    val pass1MoveTimeMs: Long = 180L,
    val pass2Depth: Int = 18,
    val pass2MoveTimeMs: Long = 600L,
    val pass1MultiPv: Int = 2,
    val pass2MultiPv: Int = 3,
    val threatDepth: Int = 10,
    val threatMoveTimeMs: Long = 80L,
    val maxCriticalPositions: Int = 24,
    val criticalDeltaThreshold: Double = 8.0,
    val onlyMoveGapThreshold: Double = 15.0,
    val exitBookSharpDeltaThreshold: Double = 4.0,
    val skipBookMoves: Boolean = true,
    val enableThreatArrow: Boolean = true,
    val engineVersion: String = "stockfish-17",
    val useMemoryCache: Boolean = true,
    val usePersistentCache: Boolean = true,
    val memoryCacheMaxEntries: Int = 2048
) {
    init {
        require(pass1Depth >= 1) { "pass1Depth must be >= 1" }
        require(pass2Depth >= 1) { "pass2Depth must be >= 1" }
        require(pass1MoveTimeMs >= 0L) { "pass1MoveTimeMs must be >= 0" }
        require(pass2MoveTimeMs >= 0L) { "pass2MoveTimeMs must be >= 0" }
        require(pass1MultiPv >= 1) { "pass1MultiPv must be >= 1" }
        require(pass2MultiPv >= 1) { "pass2MultiPv must be >= 1" }
        require(threatDepth >= 1) { "threatDepth must be >= 1" }
        require(threatMoveTimeMs >= 0L) { "threatMoveTimeMs must be >= 0" }
        require(maxCriticalPositions >= 0) { "maxCriticalPositions must be >= 0" }
        require(criticalDeltaThreshold >= 0.0) { "criticalDeltaThreshold must be >= 0.0" }
        require(memoryCacheMaxEntries >= 1) { "memoryCacheMaxEntries must be >= 1" }
    }

    companion object {
        fun forPreset(preset: AnalysisPreset): AnalysisConfig = when (preset) {
            AnalysisPreset.FAST -> AnalysisConfig(
                preset = AnalysisPreset.FAST,
                pass1Depth = 12,
                pass1MoveTimeMs = 120L,
                pass2Depth = 16,
                pass2MoveTimeMs = 400L,
                maxCriticalPositions = 16
            )
            AnalysisPreset.BALANCED -> AnalysisConfig(
                preset = AnalysisPreset.BALANCED
            )
            AnalysisPreset.DEEP -> AnalysisConfig(
                preset = AnalysisPreset.DEEP,
                pass1Depth = 16,
                pass1MoveTimeMs = 250L,
                pass2Depth = 20,
                pass2MoveTimeMs = 800L,
                maxCriticalPositions = 40
            )
            AnalysisPreset.CUSTOM -> AnalysisConfig(
                preset = AnalysisPreset.CUSTOM
            )
        }
    }
}

/**
 * Single principal variation line returned by the engine.
 * [scoreWhite] is normalized to White's point of view.
 * [wdlMover] is from the side-to-move perspective when provided by UCI_ShowWDL.
 */
data class PvLine(
    val rank: Int,
    val scoreWhite: ScoreValue,
    val wdlMover: WdlStats?,
    val movesUci: List<String>,
    val depth: Int,
    val nodes: Long,
    val tbHits: Long
) {
    val bestMoveUci: String? get() = movesUci.firstOrNull()
}

/**
 * Immutable snapshot of an engine evaluation for a single position.
 */
data class EngineEvaluationSnapshot(
    val normalizedFenKey: String,
    val depth: Int,
    val multiPv: Int,
    val lines: List<PvLine>,
    val tbHits: Long,
    val nodes: Long
) {
    val bestLine: PvLine? get() = lines.minByOrNull { it.rank }
    val bestMoveUci: String? get() = bestLine?.bestMoveUci
}

/**
 * Opponent threat arrow information for a position.
 * When [isCheckOnBoard] is true, the threat is built directly from active checkers without null-move.
 */
@Serializable
data class ThreatInfo(
    val fromSquare: String,
    val toSquare: String,
    val uci: String,
    val san: String,
    val threatLineUci: List<String>,
    val isCheckOnBoard: Boolean
)

/**
 * Composite cache key preventing collisions across engine versions, search parameters,
 * and 50-move rule boundary proximity.
 */
@Serializable
data class AnalysisCacheKey(
    val normalizedFenKey: String,
    val fiftyMoveBucket: Byte,
    val engineVersion: String,
    val depth: Int,
    val multiPv: Int
) {
    fun toStorageKey(): String =
        "$normalizedFenKey|b$fiftyMoveBucket|$engineVersion|d$depth|p$multiPv"
}

/**
 * Opening book / ECO database match metadata.
 */
@Serializable
data class OpeningMatch(
    val ecoCode: String,
    val name: String,
    val variation: String? = null,
    val matchedPly: Int,
    val isExactPosition: Boolean = true
)

/**
 * Complete evaluation of a single half-move (ply) in the game review.
 */
data class MoveEvaluation(
    val ply: Int,
    val uci: String,
    val san: String,
    val fenBefore: String,
    val fenAfter: String,
    val phase: GamePhase,
    val scoreBeforeWhite: ScoreValue,
    val scoreAfterWhite: ScoreValue,
    val moverWinPctBefore: Double,
    val moverWinPctAfter: Double,
    val deltaWinPct: Double,
    val moveAccuracy: Double,
    val classification: MoveClassification,
    val isForced: Boolean,
    val bestMoveUci: String?,
    val bestMoveSan: String?,
    val pvLines: List<PvLine>,
    val threat: ThreatInfo?,
    val seeValue: Int,
    val isSacrifice: Boolean,
    val motifs: List<TacticalMotif>,
    val depth: Int,
    val nodes: Long,
    val wasDeepened: Boolean
)

/**
 * Aggregated result of a completed Game Review.
 */
data class ReviewResult(
    val evaluations: List<MoveEvaluation>,
    val whiteSummary: GameAccuracySummary,
    val blackSummary: GameAccuracySummary,
    val elapsedMs: Long,
    val cacheHits: Int,
    val deepenedCount: Int
)

/**
 * Progress snapshot emitted by the analysis pipeline.
 */
@Serializable
data class AnalysisProgress(
    val phase: ReviewStage,
    val completedSteps: Int,
    val totalSteps: Int,
    val currentPly: Int?,
    val etaMs: Long?,
    val isPaused: Boolean,
    val fraction: Float
) {
    companion object {
        val Idle = AnalysisProgress(
            phase = ReviewStage.PREPARING,
            completedSteps = 0,
            totalSteps = 0,
            currentPly = null,
            etaMs = null,
            isPaused = false,
            fraction = 0f
        )
    }
}
