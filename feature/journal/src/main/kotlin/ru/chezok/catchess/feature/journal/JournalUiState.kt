package ru.chezok.catchess.feature.journal

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import ru.chezok.catchess.core.data.repository.DuplicatePolicy
import ru.chezok.catchess.core.data.repository.GameResult
import ru.chezok.catchess.core.data.repository.GameSortOrder
import ru.chezok.catchess.core.data.repository.GameSource
import ru.chezok.catchess.core.data.repository.PgnImportError
import ru.chezok.catchess.core.data.repository.PlayerColor
import ru.chezok.catchess.core.data.repository.PlayerOutcome
import ru.chezok.catchess.core.data.repository.ReviewFilter
import ru.chezok.catchess.core.data.repository.StatsBucketPeriod

@Immutable
data class TrendPointUi(
    val periodKey: String,
    val avgAccuracy: Float,
    val gamesReviewed: Int,
    val gamesPlayed: Int,
)

@Immutable
data class OpeningStatUi(
    val ecoCode: String,
    val openingName: String,
    val gamesCount: Int,
    val winRatePercent: Float,
    val avgAccuracyPercent: Float?,
)

@Immutable
data class MotifStatUi(
    val motifCode: String,
    val labelRu: String,
    val count: Int,
    val sharePercent: Float,
)

@Immutable
data class ProgressSummaryUi(
    val totalGames: Int = 0,
    val wins: Int = 0,
    val draws: Int = 0,
    val losses: Int = 0,
    val whiteWinRatePercent: Float = 0f,
    val blackWinRatePercent: Float = 0f,
    val accuracyTrend: ImmutableList<TrendPointUi> = persistentListOf(),
    val bestOpenings: ImmutableList<OpeningStatUi> = persistentListOf(),
    val worstOpenings: ImmutableList<OpeningStatUi> = persistentListOf(),
    val rankedByWinRateFallback: Boolean = false,
    val frequentMotifs: ImmutableList<MotifStatUi> = persistentListOf(),
    val isExpanded: Boolean = true,
)

@Immutable
data class JournalFilterState(
    val searchQuery: String = "",
    val outcomes: ImmutableSet<PlayerOutcome> = persistentSetOf(),
    val results: ImmutableSet<GameResult> = persistentSetOf(),
    val colors: ImmutableSet<PlayerColor> = persistentSetOf(),
    val sources: ImmutableSet<GameSource> = persistentSetOf(),
    val reviewFilter: ReviewFilter = ReviewFilter.ALL,
    val favoritesOnly: Boolean = false,
    val sortOrder: GameSortOrder = GameSortOrder.DATE_DESC,
    val period: StatsBucketPeriod = StatsBucketPeriod.WEEK,
) {
    val activeFilterCount: Int
        get() = outcomes.size +
            results.size +
            colors.size +
            sources.size +
            (if (reviewFilter != ReviewFilter.ALL) 1 else 0) +
            (if (favoritesOnly) 1 else 0)
}

@Immutable
data class PgnImportDialogState(
    val isVisible: Boolean = false,
    val pgnText: String = "",
    val duplicatePolicy: DuplicatePolicy = DuplicatePolicy.SKIP,
    val defaultPlayerColor: PlayerColor = PlayerColor.BOTH,
    val isRunning: Boolean = false,
    val isFinished: Boolean = false,
    val progressFraction: Float? = null,
    val gamesParsed: Int = 0,
    val gamesImported: Int = 0,
    val gamesSkippedDuplicate: Int = 0,
    val gamesFailed: Int = 0,
    val currentTitle: String? = null,
    val errors: ImmutableList<PgnImportError> = persistentListOf(),
    val statusError: String? = null,
)

@Immutable
data class JournalUiState(
    val filter: JournalFilterState = JournalFilterState(),
    val progress: ProgressSummaryUi = ProgressSummaryUi(),
    val isProgressLoading: Boolean = true,
    val importDialog: PgnImportDialogState = PgnImportDialogState(),
    val pendingDeleteGameId: Long? = null,
    val pendingDeleteTitle: String? = null,
    val statusMessage: String? = null,
)

@Immutable
sealed interface JournalEffect {
    data class SharePgn(val pgnText: String, val title: String) : JournalEffect
}
