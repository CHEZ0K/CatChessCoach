package ru.chezok.catchess.core.data.repository

import androidx.room.Embedded
import androidx.room.Relation
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.chess.GamePhase
import ru.chezok.catchess.core.data.db.GameMoveEntity
import ru.chezok.catchess.core.data.db.MoveAnalysisEntity

enum class GameSource { PLAYED, IMPORTED, PUZZLE }

enum class PlayerColor { WHITE, BLACK, BOTH }

enum class GameResult(val pgnToken: String) {
    WHITE_WIN("1-0"),
    BLACK_WIN("0-1"),
    DRAW("1/2-1/2"),
    ONGOING("*");

    companion object {
        fun fromPgn(token: String): GameResult =
            entries.firstOrNull { it.pgnToken == token.trim() } ?: ONGOING
    }
}

enum class PlayerOutcome { WIN, DRAW, LOSS, ONGOING }

enum class CoachTone { SUPPORTIVE, ANALYTICAL, STRICT, CONCISE, STORYTELLER }

enum class CoachVerbosity { SHORT, MEDIUM, DETAILED }

enum class CoachCacheSource { LLM, OFFLINE_TEMPLATE }

enum class SkinSource { BUILTIN, USER_IMPORT }

enum class ReviewFilter { ALL, REVIEWED, UNREVIEWED }

enum class GameSortOrder { DATE_DESC, DATE_ASC, ACCURACY_DESC, ACCURACY_ASC, OPPONENT_ELO_DESC }

enum class StatsBucketPeriod { WEEK, MONTH }

enum class DuplicatePolicy { SKIP, REPLACE_METADATA, IMPORT_AS_COPY }

/**
 * Narrow projection for journal list rows (excludes heavy pgnFull and notes columns).
 */
data class GameSummary(
    val id: Long,
    val gameUuid: String,
    val source: GameSource,
    val whiteName: String,
    val blackName: String,
    val whiteElo: Int?,
    val blackElo: Int?,
    val playerColor: PlayerColor,
    val result: GameResult,
    val timeControl: String?,
    val ecoCode: String?,
    val openingName: String?,
    val startedAt: Long,
    val plyCount: Int,
    val isReviewed: Boolean,
    val isInterrupted: Boolean,
    val whiteAccuracy: Double?,
    val blackAccuracy: Double?,
    val isFavorite: Boolean,
    val tagsJson: String
)

data class GameMoveWithAnalysis(
    @Embedded val move: GameMoveEntity,
    @Relation(parentColumn = "id", entityColumn = "moveId")
    val analysis: MoveAnalysisEntity?
)

/**
 * Narrow projection for building the interactive Eval Graph without deserializing PV JSON.
 */
data class EvalPointTuple(
    val moveId: Long,
    val ply: Int,
    val san: String,
    val phase: GamePhase,
    val scoreType: ScoreType?,
    val scoreValue: Int?,
    val wdlWin: Int?,
    val wdlDraw: Int?,
    val wdlLoss: Int?,
    val deltaWinPct: Double?,
    val classification: MoveClassification?
)

data class EvalGraphPoint(
    val ply: Int,
    val moveId: Long?,
    val san: String?,
    val phase: GamePhase,
    val normalizedY: Float,
    val label: String,
    val classification: MoveClassification?,
    val deltaWinPct: Double?,
    val showMarker: Boolean
)

data class GamePageCursor(
    val startedAt: Long,
    val id: Long
)

data class KeysetPage<T>(
    val items: List<T>,
    val nextCursor: GamePageCursor?,
    val hasMore: Boolean
)

data class GameFilter(
    val sources: Set<GameSource> = emptySet(),
    val playerColors: Set<PlayerColor> = emptySet(),
    val results: Set<GameResult> = emptySet(),
    val outcomes: Set<PlayerOutcome> = emptySet(),
    val ecoPrefix: String? = null,
    val dateFromMs: Long? = null,
    val dateToMs: Long? = null,
    val opponentEloMin: Int? = null,
    val opponentEloMax: Int? = null,
    val reviewFilter: ReviewFilter = ReviewFilter.ALL,
    val favoritesOnly: Boolean = false,
    val includeInterrupted: Boolean = false,
    val requiredTags: Set<String> = emptySet(),
    val searchQuery: String? = null,
    val sortOrder: GameSortOrder = GameSortOrder.DATE_DESC
)

data class ReviewSummaryFields(
    val whiteAccuracy: Double?,
    val blackAccuracy: Double?,
    val whiteOpeningAcc: Double?,
    val whiteMiddlegameAcc: Double?,
    val whiteEndgameAcc: Double?,
    val blackOpeningAcc: Double?,
    val blackMiddlegameAcc: Double?,
    val blackEndgameAcc: Double?,
    val whiteEstElo: Int?,
    val blackEstElo: Int?
)

data class SideReviewStats(
    val accuracy: Double?,
    val openingAccuracy: Double?,
    val middlegameAccuracy: Double?,
    val endgameAccuracy: Double?,
    val estElo: Int?,
    val avgDeltaWinPct: Double?,
    val maxBestStreak: Int,
    val countsByClassification: Map<MoveClassification, Int>,
    val biggestBlunderPly: Int?
)

data class GameSummaryReport(
    val gameId: Long,
    val white: SideReviewStats,
    val black: SideReviewStats,
    val turningPointPlies: List<Int>,
    val evalGraph: List<EvalGraphPoint>
)

data class OpeningStat(
    val ecoCode: String,
    val openingName: String?,
    val gamesCount: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int,
    val avgAccuracy: Double?,
    val reviewedCount: Int
) {
    val winRate: Double
        get() = if (gamesCount <= 0) 0.0 else (wins + 0.5 * draws) / gamesCount.toDouble()
}

data class AccuracyTrendPoint(
    val periodKey: String,
    val gamesPlayed: Int,
    val gamesReviewed: Int,
    val avgAccuracy: Double?,
    val avgOpeningAcc: Double?,
    val avgMiddlegameAcc: Double?,
    val avgEndgameAcc: Double?,
    val avgEstElo: Int?
)

data class WinDrawLossSummary(
    val total: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int
) {
    val winRate: Double get() = if (total <= 0) 0.0 else wins.toDouble() / total
    val drawRate: Double get() = if (total <= 0) 0.0 else draws.toDouble() / total
    val lossRate: Double get() = if (total <= 0) 0.0 else losses.toDouble() / total
}

data class MotifFrequency(
    val motifCode: String,
    val count: Int,
    val shareOfErrors: Double,
    val sampleGameId: Long? = null,
    val samplePly: Int? = null
)

data class PlayerProgressSummary(
    val accuracyTrend: List<AccuracyTrendPoint>,
    val wdlOverall: WinDrawLossSummary,
    val wdlAsWhite: WinDrawLossSummary,
    val wdlAsBlack: WinDrawLossSummary,
    val topBestOpenings: List<OpeningStat>,
    val topWorstOpenings: List<OpeningStat>,
    val rankedByWinRateFallback: Boolean,
    val frequentMotifs: List<MotifFrequency>,
    val unknownOpeningGamesCount: Int
)

data class BucketKey(
    val statDate: String,
    val source: GameSource,
    val playerColor: PlayerColor
)

data class GameBucketRefTuple(
    val id: Long,
    val startedAt: Long,
    val source: GameSource,
    val playerColor: PlayerColor
)

data class MoveDiagnosticTuple(
    val gameId: Long,
    val ply: Int,
    val initialFen: String,
    val playerColor: PlayerColor,
    val classification: MoveClassification,
    val motifsJson: String
)

data class StorageDiagnostics(
    val dbSizeBytes: Long,
    val walSizeBytes: Long,
    val gamesCount: Int,
    val movesCount: Int,
    val moveAnalysesCount: Int,
    val evalCacheCount: Int,
    val coachCacheCount: Int
)

data class PgnExportOptions(
    val includeAnalysisComments: Boolean = true,
    val includeEvalTags: Boolean = true,
    val includeClockTags: Boolean = true,
    val includeEmtTags: Boolean = false,
    val includeNags: Boolean = true,
    val includeVariations: Boolean = true,
    val includeBestLinePv: Boolean = false,
    val includeUserNotes: Boolean = true,
    val includePrivateMetadata: Boolean = false,
    val lineWrapColumn: Int = 80
)

data class PgnImportError(
    val gameIndex: Int,
    val lineNumber: Int,
    val reasonCode: String,
    val message: String,
    val titlePreview: String
)

data class PgnImportProgress(
    val bytesRead: Long,
    val totalBytes: Long?,
    val gamesParsed: Int,
    val gamesImported: Int,
    val gamesSkippedDuplicate: Int,
    val gamesFailed: Int,
    val currentTitle: String?,
    val isFinished: Boolean,
    val errors: List<PgnImportError> = emptyList()
)

sealed interface FenImportResult {
    data class Valid(val normalizedFen: String, val sideToMove: PlayerColor) : FenImportResult
    data class Invalid(val reason: String) : FenImportResult
}
