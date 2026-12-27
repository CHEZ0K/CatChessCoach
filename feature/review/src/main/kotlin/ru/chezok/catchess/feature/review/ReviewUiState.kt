package ru.chezok.catchess.feature.review

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import ru.chezok.catchess.core.analysis.ReviewStage
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.designsystem.board.BoardUiState
import ru.chezok.catchess.core.designsystem.components.CoachToneMood
import ru.chezok.catchess.core.designsystem.components.EvalGraphPoint

/**
 * Compact tab switch inside the fixed lower region on narrow 16:9 screens.
 */
enum class ReviewTab {
    MOVE,
    MULTI_PV,
    EVAL_GRAPH,
}

/**
 * Evaluation bar snapshot for [ReviewScreen].
 */
@Immutable
data class ReviewEvalUi(
    val winProbWhite: Float = 0.5f,
    val formattedScore: String = "0.00",
    val isMate: Boolean = false,
    val isWhiteAdvantage: Boolean = true,
)

/**
 * Compact opponent/player row state for [ReviewScreen].
 */
@Immutable
data class ReviewPlayerBarUi(
    val name: String,
    val ratingLabel: String,
    val isWhite: Boolean,
    val accuracyPercent: Float? = null,
    val materialAdvantage: Int = 0,
)

/**
 * Single verified SEE/tactical motif chip displayed inside MoveCard.
 */
@Immutable
data class SeeMotifChipUi(
    val id: String,
    val label: String,
    val isCritical: Boolean = false,
)

/**
 * Single MultiPV line displayed in the fixed 3-row area below MiniEvalGraph.
 */
@Immutable
data class ReviewMultiPvLineUi(
    val rank: Int,
    val scoreFormatted: String,
    val depth: Int,
    val preview: String,
    val firstMoveUci: String? = null,
    val cpDeltaFromBest: Int = 0,
)

/**
 * Coach explanation block displayed inside MoveCard (internal verticalScroll + fade edge).
 */
@Immutable
data class ReviewCoachUi(
    val mood: CoachToneMood = CoachToneMood.IDLE,
    val headline: String = "",
    val message: String = "",
    val isLoading: Boolean = false,
    val isFromCache: Boolean = false,
)

/**
 * Analysis progress banner data integrated directly into TopBar (zero height change).
 */
@Immutable
data class ReviewAnalysisProgressUi(
    val stage: ReviewStage = ReviewStage.PREPARING,
    val fraction: Float = 0f,
    val completedSteps: Int = 0,
    val totalSteps: Int = 0,
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val statusLabel: String = "",
)

/**
 * Summary statistics for one side inside the modal game report sheet.
 */
@Immutable
data class SideSummaryReportUi(
    val name: String,
    val accuracyPercent: Float? = null,
    val openingAccuracy: Float? = null,
    val middlegameAccuracy: Float? = null,
    val endgameAccuracy: Float? = null,
    val estimatedElo: Int? = null,
    val classCounts: ImmutableMap<MoveClassification, Int> = persistentMapOf(),
)

/**
 * Root `@Immutable` state for [ReviewScreen].
 */
@Immutable
data class ReviewUiState(
    val gameId: Long = 0L,
    val title: String = "Анализ партии",
    val resultPgn: String = "*",
    val board: BoardUiState = BoardUiState.empty(),
    val eval: ReviewEvalUi = ReviewEvalUi(),
    val opponent: ReviewPlayerBarUi = ReviewPlayerBarUi(
        name = "Чёрные",
        ratingLabel = "",
        isWhite = false,
    ),
    val player: ReviewPlayerBarUi = ReviewPlayerBarUi(
        name = "Белые",
        ratingLabel = "",
        isWhite = true,
    ),
    val openingText: String = "Начальная позиция",
    val currentPly: Int = 0,
    val totalPlies: Int = 0,
    val currentMoveLabel: String = "Начало",
    val currentMoveSan: String = "",
    val currentMoveClass: MoveClassification? = null,
    val winLossFormatted: String = "",
    val seeValueFormatted: String = "",
    val seeMotifs: ImmutableList<SeeMotifChipUi> = persistentListOf(),
    val coach: ReviewCoachUi = ReviewCoachUi(),
    val multiPvLines: ImmutableList<ReviewMultiPvLineUi> = persistentListOf(),
    val evalGraph: ImmutableList<EvalGraphPoint> = persistentListOf(),
    val showBestArrow: Boolean = true,
    val showThreatArrow: Boolean = true,
    val showMultiPvArrows: Boolean = true,
    val isSandboxBranch: Boolean = false,
    val sandboxMovesSan: ImmutableList<String> = persistentListOf(),
    val analysisProgress: ReviewAnalysisProgressUi = ReviewAnalysisProgressUi(),
    val whiteReport: SideSummaryReportUi = SideSummaryReportUi(name = "Белые"),
    val blackReport: SideSummaryReportUi = SideSummaryReportUi(name = "Чёрные"),
    val showReportSheet: Boolean = false,
    val compactReviewTab: ReviewTab = ReviewTab.MOVE,
)

/**
 * One-shot UI side effects emitted by [ReviewViewModel].
 */
sealed interface ReviewEffect {
    data class ShowMessage(val text: String) : ReviewEffect
    data object NavigateBack : ReviewEffect
}
