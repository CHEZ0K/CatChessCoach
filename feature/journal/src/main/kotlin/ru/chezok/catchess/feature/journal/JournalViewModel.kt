package ru.chezok.catchess.feature.journal

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.data.repository.DuplicatePolicy
import ru.chezok.catchess.core.data.repository.GameFilter
import ru.chezok.catchess.core.data.repository.GameJournalRepository
import ru.chezok.catchess.core.data.repository.GameResult
import ru.chezok.catchess.core.data.repository.GameSortOrder
import ru.chezok.catchess.core.data.repository.GameSource
import ru.chezok.catchess.core.data.repository.GameSummary
import ru.chezok.catchess.core.data.repository.JournalStatsAggregator
import ru.chezok.catchess.core.data.repository.PgnExportOptions
import ru.chezok.catchess.core.data.repository.PgnImportProgress
import ru.chezok.catchess.core.data.repository.PgnIoService
import ru.chezok.catchess.core.data.repository.PlayerColor
import ru.chezok.catchess.core.data.repository.PlayerOutcome
import ru.chezok.catchess.core.data.repository.PlayerProgressSummary
import ru.chezok.catchess.core.data.repository.ReviewFilter
import ru.chezok.catchess.core.data.repository.StatsBucketPeriod
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class JournalViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val journalRepository: GameJournalRepository,
    private val statsAggregator: JournalStatsAggregator,
    private val pgnIoService: PgnIoService,
) : ViewModel() {

    private val _uiState = MutableStateFlow(JournalUiState())
    val uiState: StateFlow<JournalUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<JournalEffect>(extraBufferCapacity = 4)
    val effects: SharedFlow<JournalEffect> = _effects.asSharedFlow()

    private var importJob: Job? = null

    val gamesPagingData: Flow<PagingData<GameSummary>> = _uiState
        .map { it.filter }
        .debounce { filter -> if (filter.searchQuery.isNotBlank()) 220L else 0L }
        .map { filter ->
            GameFilter(
                sources = filter.sources,
                playerColors = filter.colors,
                results = filter.results,
                outcomes = filter.outcomes,
                reviewFilter = filter.reviewFilter,
                favoritesOnly = filter.favoritesOnly,
                includeInterrupted = false,
                searchQuery = filter.searchQuery.trim().ifEmpty { null },
                sortOrder = filter.sortOrder,
            )
        }
        .distinctUntilChanged()
        .flatMapLatest { gameFilter ->
            journalRepository.observeGamesPaged(filter = gameFilter, pageSize = PAGE_SIZE)
        }
        .cachedIn(viewModelScope)

    init {
        observeProgress()
    }

    private fun observeProgress() {
        viewModelScope.launch {
            _uiState
                .map { state ->
                    ProgressQueryKey(
                        period = state.filter.period,
                        source = state.filter.sources.singleOrNull(),
                        playerColor = state.filter.colors.singleOrNull()?.takeIf {
                            it == PlayerColor.WHITE || it == PlayerColor.BLACK
                        },
                    )
                }
                .distinctUntilChanged()
                .flatMapLatest { key ->
                    val today = LocalDate.now()
                    val fromDate = today.minusMonths(PROGRESS_RANGE_MONTHS).toString()
                    val toDate = today.toString()
                    statsAggregator.observeProgressStats(
                        fromDate = fromDate,
                        toDate = toDate,
                        period = key.period,
                        source = key.source,
                        playerColor = key.playerColor,
                        minOpeningGames = MIN_OPENING_GAMES,
                    )
                }
                .catch {
                    _uiState.update { it.copy(isProgressLoading = false) }
                }
                .collect { summary ->
                    val mapped = summary.toUi(isExpanded = _uiState.value.progress.isExpanded)
                    _uiState.update {
                        it.copy(progress = mapped, isProgressLoading = false)
                    }
                }
        }
    }

    fun onSearchQueryChange(query: String) {
        _uiState.update { state ->
            state.copy(filter = state.filter.copy(searchQuery = query))
        }
    }

    fun onToggleOutcome(outcome: PlayerOutcome) {
        _uiState.update { state ->
            val updated = state.filter.outcomes.toMutableSet().apply {
                if (!add(outcome)) remove(outcome)
            }.toPersistentSet()
            state.copy(filter = state.filter.copy(outcomes = updated))
        }
    }

    fun onToggleResult(result: GameResult) {
        _uiState.update { state ->
            val updated = state.filter.results.toMutableSet().apply {
                if (!add(result)) remove(result)
            }.toPersistentSet()
            state.copy(filter = state.filter.copy(results = updated))
        }
    }

    fun onToggleColor(color: PlayerColor) {
        _uiState.update { state ->
            val updated = state.filter.colors.toMutableSet().apply {
                if (!add(color)) remove(color)
            }.toPersistentSet()
            state.copy(filter = state.filter.copy(colors = updated))
        }
    }

    fun onToggleSource(source: GameSource) {
        _uiState.update { state ->
            val updated = state.filter.sources.toMutableSet().apply {
                if (!add(source)) remove(source)
            }.toPersistentSet()
            state.copy(filter = state.filter.copy(sources = updated))
        }
    }

    fun onSelectReviewFilter(reviewFilter: ReviewFilter) {
        _uiState.update { state ->
            state.copy(filter = state.filter.copy(reviewFilter = reviewFilter))
        }
    }

    fun onToggleFavoritesOnly() {
        _uiState.update { state ->
            state.copy(filter = state.filter.copy(favoritesOnly = !state.filter.favoritesOnly))
        }
    }

    fun onSelectSortOrder(sortOrder: GameSortOrder) {
        _uiState.update { state ->
            state.copy(filter = state.filter.copy(sortOrder = sortOrder))
        }
    }

    fun onSelectPeriod(period: StatsBucketPeriod) {
        _uiState.update { state ->
            state.copy(filter = state.filter.copy(period = period))
        }
    }

    fun onResetFilters() {
        _uiState.update { state ->
            state.copy(
                filter = JournalFilterState(period = state.filter.period),
            )
        }
    }

    fun onToggleProgressExpanded() {
        _uiState.update { state ->
            state.copy(progress = state.progress.copy(isExpanded = !state.progress.isExpanded))
        }
    }

    fun onToggleFavorite(game: GameSummary) {
        viewModelScope.launch {
            runCatching {
                journalRepository.setFavorite(game.id, !game.isFavorite)
            }.onFailure {
                _uiState.update { it.copy(statusMessage = "Не удалось обновить избранное") }
            }
        }
    }

    fun onRequestDelete(game: GameSummary) {
        _uiState.update {
            it.copy(
                pendingDeleteGameId = game.id,
                pendingDeleteTitle = "${game.whiteName} — ${game.blackName}",
            )
        }
    }

    fun onDismissDelete() {
        _uiState.update { it.copy(pendingDeleteGameId = null, pendingDeleteTitle = null) }
    }

    fun onConfirmDelete() {
        val id = _uiState.value.pendingDeleteGameId ?: return
        _uiState.update { it.copy(pendingDeleteGameId = null, pendingDeleteTitle = null) }
        viewModelScope.launch {
            runCatching {
                journalRepository.deleteGames(setOf(id))
            }.onSuccess {
                _uiState.update { it.copy(statusMessage = "Партия удалена") }
            }.onFailure {
                _uiState.update { it.copy(statusMessage = "Ошибка удаления партии") }
            }
        }
    }

    fun onExportGame(game: GameSummary) {
        viewModelScope.launch {
            runCatching {
                pgnIoService.exportGameToPgn(
                    gameId = game.id,
                    options = PgnExportOptions(
                        includeAnalysisComments = true,
                        includeEvalTags = true,
                        includeClockTags = true,
                        includeNags = true,
                        includeVariations = true,
                        includeUserNotes = true,
                    ),
                )
            }.onSuccess { pgn ->
                if (pgn.isBlank()) {
                    _uiState.update { it.copy(statusMessage = "Не удалось сформировать PGN") }
                } else {
                    _effects.tryEmit(
                        JournalEffect.SharePgn(
                            pgnText = pgn,
                            title = "${game.whiteName} vs ${game.blackName}",
                        ),
                    )
                }
            }.onFailure {
                _uiState.update { it.copy(statusMessage = "Ошибка экспорта PGN") }
            }
        }
    }

    fun onOpenImportDialog(initialText: String = "") {
        _uiState.update {
            it.copy(
                importDialog = PgnImportDialogState(
                    isVisible = true,
                    pgnText = initialText,
                ),
            )
        }
    }

    fun onDismissImportDialog() {
        importJob?.cancel()
        importJob = null
        _uiState.update { it.copy(importDialog = PgnImportDialogState()) }
    }

    fun onImportTextChange(text: String) {
        _uiState.update { state ->
            state.copy(
                importDialog = state.importDialog.copy(
                    pgnText = text,
                    statusError = null,
                ),
            )
        }
    }

    fun onImportDuplicatePolicyChange(policy: DuplicatePolicy) {
        _uiState.update { state ->
            state.copy(importDialog = state.importDialog.copy(duplicatePolicy = policy))
        }
    }

    fun onImportColorChange(color: PlayerColor) {
        _uiState.update { state ->
            state.copy(importDialog = state.importDialog.copy(defaultPlayerColor = color))
        }
    }

    fun onStartTextImport() {
        val dialog = _uiState.value.importDialog
        if (dialog.pgnText.isBlank()) {
            _uiState.update {
                it.copy(importDialog = it.importDialog.copy(statusError = "Вставьте текст PGN или выберите файл"))
            }
            return
        }
        importJob?.cancel()
        _uiState.update {
            it.copy(
                importDialog = it.importDialog.copy(
                    isRunning = true,
                    isFinished = false,
                    progressFraction = null,
                    statusError = null,
                    gamesParsed = 0,
                    gamesImported = 0,
                    gamesSkippedDuplicate = 0,
                    gamesFailed = 0,
                    errors = emptyList<ru.chezok.catchess.core.data.repository.PgnImportError>().toImmutableList(),
                ),
            )
        }
        importJob = viewModelScope.launch {
            pgnIoService.importPgnText(
                pgnText = dialog.pgnText,
                duplicatePolicy = dialog.duplicatePolicy,
                defaultPlayerColor = dialog.defaultPlayerColor,
            ).catch { err ->
                _uiState.update {
                    it.copy(
                        importDialog = it.importDialog.copy(
                            isRunning = false,
                            isFinished = true,
                            statusError = err.message ?: "Ошибка разбора PGN",
                        ),
                    )
                }
            }.collect(::applyImportProgress)
        }
    }

    fun onImportFromSafUri(uri: Uri) {
        val dialog = _uiState.value.importDialog
        importJob?.cancel()
        _uiState.update {
            it.copy(
                importDialog = it.importDialog.copy(
                    isVisible = true,
                    isRunning = true,
                    isFinished = false,
                    progressFraction = 0f,
                    statusError = null,
                    gamesParsed = 0,
                    gamesImported = 0,
                    gamesSkippedDuplicate = 0,
                    gamesFailed = 0,
                    errors = emptyList<ru.chezok.catchess.core.data.repository.PgnImportError>().toImmutableList(),
                ),
            )
        }
        importJob = viewModelScope.launch {
            val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            if (stream == null) {
                _uiState.update {
                    it.copy(
                        importDialog = it.importDialog.copy(
                            isRunning = false,
                            isFinished = true,
                            statusError = "Не удалось открыть выбранный файл",
                        ),
                    )
                }
                return@launch
            }
            val totalBytes = queryFileSize(uri)
            pgnIoService.importPgnStream(
                inputStream = stream,
                totalBytes = totalBytes,
                duplicatePolicy = dialog.duplicatePolicy,
                defaultPlayerColor = dialog.defaultPlayerColor,
            ).catch { err ->
                _uiState.update {
                    it.copy(
                        importDialog = it.importDialog.copy(
                            isRunning = false,
                            isFinished = true,
                            statusError = err.message ?: "Ошибка импорта файла PGN",
                        ),
                    )
                }
            }.collect(::applyImportProgress)
        }
    }

    fun onCancelImport() {
        importJob?.cancel()
        importJob = null
        _uiState.update {
            it.copy(
                importDialog = it.importDialog.copy(
                    isRunning = false,
                    statusError = "Импорт отменён",
                ),
            )
        }
    }

    fun onDismissStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun applyImportProgress(progress: PgnImportProgress) {
        val fraction = progress.totalBytes?.takeIf { it > 0L }?.let { total ->
            (progress.bytesRead.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
        _uiState.update { state ->
            state.copy(
                importDialog = state.importDialog.copy(
                    isRunning = !progress.isFinished,
                    isFinished = progress.isFinished,
                    progressFraction = fraction,
                    gamesParsed = progress.gamesParsed,
                    gamesImported = progress.gamesImported,
                    gamesSkippedDuplicate = progress.gamesSkippedDuplicate,
                    gamesFailed = progress.gamesFailed,
                    currentTitle = progress.currentTitle,
                    errors = progress.errors.take(20).toImmutableList(),
                ),
            )
        }
    }

    private fun queryFileSize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()

    private fun PlayerProgressSummary.toUi(isExpanded: Boolean): ProgressSummaryUi =
        ProgressSummaryUi(
            totalGames = wdlOverall.total,
            wins = wdlOverall.wins,
            draws = wdlOverall.draws,
            losses = wdlOverall.losses,
            whiteWinRatePercent = (wdlAsWhite.winRate * 100.0).toFloat(),
            blackWinRatePercent = (wdlAsBlack.winRate * 100.0).toFloat(),
            accuracyTrend = accuracyTrend.mapNotNull { point ->
                val acc = point.avgAccuracy ?: return@mapNotNull null
                TrendPointUi(
                    periodKey = point.periodKey,
                    avgAccuracy = acc.toFloat(),
                    gamesReviewed = point.gamesReviewed,
                    gamesPlayed = point.gamesPlayed,
                )
            }.toImmutableList(),
            bestOpenings = topBestOpenings.map { op ->
                OpeningStatUi(
                    ecoCode = op.ecoCode,
                    openingName = op.openingName?.takeIf { it.isNotBlank() } ?: op.ecoCode,
                    gamesCount = op.gamesCount,
                    winRatePercent = (op.winRate * 100.0).toFloat(),
                    avgAccuracyPercent = op.avgAccuracy?.toFloat(),
                )
            }.toImmutableList(),
            worstOpenings = topWorstOpenings.map { op ->
                OpeningStatUi(
                    ecoCode = op.ecoCode,
                    openingName = op.openingName?.takeIf { it.isNotBlank() } ?: op.ecoCode,
                    gamesCount = op.gamesCount,
                    winRatePercent = (op.winRate * 100.0).toFloat(),
                    avgAccuracyPercent = op.avgAccuracy?.toFloat(),
                )
            }.toImmutableList(),
            rankedByWinRateFallback = rankedByWinRateFallback,
            frequentMotifs = frequentMotifs.take(6).map { motif ->
                MotifStatUi(
                    motifCode = motif.motifCode,
                    labelRu = formatMotifLabel(motif.motifCode),
                    count = motif.count,
                    sharePercent = (motif.shareOfErrors * 100.0).toFloat(),
                )
            }.toImmutableList(),
            isExpanded = isExpanded,
        )

    private fun formatMotifLabel(rawCode: String): String =
        when (rawCode.uppercase(Locale.ROOT)) {
            "FORK" -> "Вилка"
            "DOUBLE_ATTACK" -> "Двойной удар"
            "ABSOLUTE_PIN" -> "Абсолютная связка"
            "RELATIVE_PIN" -> "Относительная связка"
            "SKEWER" -> "Сквозной удар"
            "DISCOVERED_CHECK" -> "Вскрытый шах"
            "DISCOVERED_ATTACK" -> "Вскрытое нападение"
            "HANGING_PIECE" -> "Висячая фигура"
            "MATE_THREAT" -> "Угроза мата"
            "OVERLOADED_DEFENDER" -> "Перегрузка"
            "PASSED_PAWN" -> "Проходная пешка"
            "SACRIFICE" -> "Жертва"
            "CENTER_LOSS" -> "Потеря центра"
            "BACK_RANK_WEAKNESS" -> "Слабость 1-й горизонтали"
            else -> rawCode.lowercase(Locale.ROOT).replace('_', ' ')
        }

    private data class ProgressQueryKey(
        val period: StatsBucketPeriod,
        val source: GameSource?,
        val playerColor: PlayerColor?,
    )

    companion object {
        private const val PAGE_SIZE = 30
        private const val PROGRESS_RANGE_MONTHS = 12L
        private const val MIN_OPENING_GAMES = 2
    }
}
