package ru.chezok.catchess.feature.journal

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import kotlinx.collections.immutable.ImmutableList
import ru.chezok.catchess.core.data.repository.DuplicatePolicy
import ru.chezok.catchess.core.data.repository.GameResult
import ru.chezok.catchess.core.data.repository.GameSource
import ru.chezok.catchess.core.data.repository.GameSummary
import ru.chezok.catchess.core.data.repository.PlayerColor
import ru.chezok.catchess.core.data.repository.PlayerOutcome
import ru.chezok.catchess.core.data.repository.ReviewFilter
import ru.chezok.catchess.core.data.repository.StatsBucketPeriod
import ru.chezok.catchess.core.designsystem.components.AccuracyBadge
import ru.chezok.catchess.core.designsystem.components.CatCard
import ru.chezok.catchess.core.designsystem.icons.CatChessIcons
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun JournalRoute(
    onOpenReview: (gameId: Long) -> Unit,
    modifier: Modifier = Modifier,
    onNavigateBack: (() -> Unit)? = null,
    viewModel: JournalViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val games = viewModel.gamesPagingData.collectAsLazyPagingItems()
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    val pgnFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.onImportFromSafUri(uri)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is JournalEffect.SharePgn -> {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/x-chess-pgn"
                        putExtra(Intent.EXTRA_SUBJECT, effect.title)
                        putExtra(Intent.EXTRA_TEXT, effect.pgnText)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Экспорт PGN"))
                }
            }
        }
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.onDismissStatusMessage()
    }

    JournalScreen(
        state = state,
        games = games,
        snackbarHostState = snackbarHostState,
        onNavigateBack = onNavigateBack,
        onSearchQueryChange = viewModel::onSearchQueryChange,
        onToggleOutcome = viewModel::onToggleOutcome,
        onToggleColor = viewModel::onToggleColor,
        onToggleSource = viewModel::onToggleSource,
        onSelectReviewFilter = viewModel::onSelectReviewFilter,
        onToggleFavoritesOnly = viewModel::onToggleFavoritesOnly,
        onSelectPeriod = viewModel::onSelectPeriod,
        onResetFilters = viewModel::onResetFilters,
        onToggleProgressExpanded = viewModel::onToggleProgressExpanded,
        onOpenReview = onOpenReview,
        onToggleFavorite = viewModel::onToggleFavorite,
        onRequestDelete = viewModel::onRequestDelete,
        onConfirmDelete = viewModel::onConfirmDelete,
        onDismissDelete = viewModel::onDismissDelete,
        onExportGame = viewModel::onExportGame,
        onOpenImportDialog = {
            val clipText = clipboardManager.getText()?.text.orEmpty()
            val prefill = if (clipText.contains("[") || clipText.contains("1.")) clipText else ""
            viewModel.onOpenImportDialog(prefill)
        },
        onDismissImportDialog = viewModel::onDismissImportDialog,
        onImportTextChange = viewModel::onImportTextChange,
        onImportDuplicatePolicyChange = viewModel::onImportDuplicatePolicyChange,
        onImportColorChange = viewModel::onImportColorChange,
        onPasteClipboardToImport = {
            val text = clipboardManager.getText()?.text.orEmpty()
            if (text.isNotBlank()) {
                viewModel.onImportTextChange(text)
            }
        },
        onPickPgnFile = {
            pgnFilePicker.launch(arrayOf("application/x-chess-pgn", "text/plain", "*/*"))
        },
        onStartTextImport = viewModel::onStartTextImport,
        onCancelImport = viewModel::onCancelImport,
        modifier = modifier,
    )
}

@Composable
fun JournalScreen(
    state: JournalUiState,
    games: LazyPagingItems<GameSummary>,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: (() -> Unit)?,
    onSearchQueryChange: (String) -> Unit,
    onToggleOutcome: (PlayerOutcome) -> Unit,
    onToggleColor: (PlayerColor) -> Unit,
    onToggleSource: (GameSource) -> Unit,
    onSelectReviewFilter: (ReviewFilter) -> Unit,
    onToggleFavoritesOnly: () -> Unit,
    onSelectPeriod: (StatsBucketPeriod) -> Unit,
    onResetFilters: () -> Unit,
    onToggleProgressExpanded: () -> Unit,
    onOpenReview: (Long) -> Unit,
    onToggleFavorite: (GameSummary) -> Unit,
    onRequestDelete: (GameSummary) -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onExportGame: (GameSummary) -> Unit,
    onOpenImportDialog: () -> Unit,
    onDismissImportDialog: () -> Unit,
    onImportTextChange: (String) -> Unit,
    onImportDuplicatePolicyChange: (DuplicatePolicy) -> Unit,
    onImportColorChange: (PlayerColor) -> Unit,
    onPasteClipboardToImport: () -> Unit,
    onPickPgnFile: () -> Unit,
    onStartTextImport: () -> Unit,
    onCancelImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CatChessPalette.BgApp,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            JournalTopBar(
                onNavigateBack = onNavigateBack,
                onOpenImportDialog = onOpenImportDialog,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                horizontal = CatChessSpacing.Space4,
                vertical = CatChessSpacing.Space3,
            ),
            verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space3),
        ) {
            item(key = "search_bar") {
                JournalSearchField(
                    query = state.filter.searchQuery,
                    onQueryChange = onSearchQueryChange,
                )
            }

            item(key = "filter_chips") {
                JournalFilterBar(
                    filter = state.filter,
                    onToggleOutcome = onToggleOutcome,
                    onToggleColor = onToggleColor,
                    onToggleSource = onToggleSource,
                    onSelectReviewFilter = onSelectReviewFilter,
                    onToggleFavoritesOnly = onToggleFavoritesOnly,
                    onResetFilters = onResetFilters,
                )
            }

            item(key = "progress_summary") {
                ProgressSummaryCard(
                    progress = state.progress,
                    selectedPeriod = state.filter.period,
                    isLoading = state.isProgressLoading,
                    onSelectPeriod = onSelectPeriod,
                    onToggleExpanded = onToggleProgressExpanded,
                )
            }

            item(key = "games_section_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Архив партий",
                        style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                    )
                    Text(
                        text = "${games.itemCount}",
                        style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextMuted),
                    )
                }
            }

            val refreshState = games.loadState.refresh
            if (refreshState is LoadState.Loading && games.itemCount == 0) {
                item(key = "loading_initial") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = CatChessSpacing.Space6),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = CatChessPalette.AccentPrimary)
                    }
                }
            } else if (refreshState is LoadState.Error && games.itemCount == 0) {
                item(key = "error_initial") {
                    CatCard(
                        borderColor = CatChessPalette.StatusDanger.copy(alpha = 0.5f),
                        containerColor = CatChessPalette.StatusDangerContainer,
                    ) {
                        Text(
                            text = "Не удалось загрузить партии",
                            style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                        )
                        Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                        Text(
                            text = refreshState.error.message ?: "Неизвестная ошибка базы данных",
                            style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.StatusDangerContent),
                        )
                        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                        OutlinedButton(onClick = { games.retry() }) {
                            Text("Повторить")
                        }
                    }
                }
            } else if (games.itemCount == 0) {
                item(key = "empty_state") {
                    EmptyJournalCard(
                        hasActiveFilters = state.filter.activeFilterCount > 0 || state.filter.searchQuery.isNotBlank(),
                        onResetFilters = onResetFilters,
                        onOpenImportDialog = onOpenImportDialog,
                    )
                }
            } else {
                items(
                    count = games.itemCount,
                    key = games.itemKey { it.id },
                ) { index ->
                    val game = games[index]
                    if (game != null) {
                        GameHistoryCard(
                            game = game,
                            onOpenReview = { onOpenReview(game.id) },
                            onToggleFavorite = { onToggleFavorite(game) },
                            onExport = { onExportGame(game) },
                            onDelete = { onRequestDelete(game) },
                        )
                    }
                }
            }

            if (games.loadState.append is LoadState.Loading) {
                item(key = "loading_append") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = CatChessSpacing.Space3),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = CatChessPalette.AccentPrimary,
                        )
                    }
                }
            }
        }
    }

    if (state.importDialog.isVisible) {
        PgnImportDialog(
            state = state.importDialog,
            onDismiss = onDismissImportDialog,
            onTextChange = onImportTextChange,
            onDuplicatePolicyChange = onImportDuplicatePolicyChange,
            onColorChange = onImportColorChange,
            onPasteClipboard = onPasteClipboardToImport,
            onPickFile = onPickPgnFile,
            onStartImport = onStartTextImport,
            onCancelImport = onCancelImport,
        )
    }

    if (state.pendingDeleteGameId != null) {
        AlertDialog(
            onDismissRequest = onDismissDelete,
            containerColor = CatChessPalette.BgElevated,
            title = {
                Text(
                    text = "Удалить партию?",
                    color = CatChessPalette.TextPrimary,
                )
            },
            text = {
                Text(
                    text = "Партия \"${state.pendingDeleteTitle.orEmpty()}\" и связанный разбор будут удалены без возможности восстановления.",
                    color = CatChessPalette.TextSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmDelete,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CatChessPalette.StatusDanger,
                        contentColor = CatChessPalette.OnAccent,
                    ),
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDelete) {
                    Text("Отмена", color = CatChessPalette.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun JournalTopBar(
    onNavigateBack: (() -> Unit)?,
    onOpenImportDialog: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(CatChessPalette.BgCanvas)
            .padding(horizontal = CatChessSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onNavigateBack != null) {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    imageVector = CatChessIcons.Back,
                    contentDescription = "Назад",
                    tint = CatChessPalette.TextPrimary,
                )
            }
        } else {
            Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
        }
        Icon(
            imageVector = CatChessIcons.Journal,
            contentDescription = null,
            tint = CatChessPalette.AccentPrimary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
        Text(
            text = "Журнал партий",
            style = MaterialTheme.typography.titleLarge.copy(color = CatChessPalette.TextPrimary),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Button(
            onClick = onOpenImportDialog,
            colors = ButtonDefaults.buttonColors(
                containerColor = CatChessPalette.AccentPrimary,
                contentColor = CatChessPalette.OnAccent,
            ),
            contentPadding = PaddingValues(horizontal = CatChessSpacing.Space3, vertical = 6.dp),
            shape = RoundedCornerShape(8.dp),
        ) {
            Icon(
                imageVector = CatChessIcons.Import,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(CatChessSpacing.Space1))
            Text(
                text = "PGN",
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun JournalSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        placeholder = {
            Text(
                text = "Поиск по сопернику, ECO, дебюту, заметкам",
                color = CatChessPalette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            Icon(
                imageVector = CatChessIcons.Search,
                contentDescription = null,
                tint = CatChessPalette.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = CatChessIcons.Close,
                        contentDescription = "Очистить поиск",
                        tint = CatChessPalette.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = CatChessPalette.BgRecessed,
            unfocusedContainerColor = CatChessPalette.BgRecessed,
            focusedBorderColor = CatChessPalette.AccentPrimary,
            unfocusedBorderColor = CatChessPalette.BorderDefault,
            focusedTextColor = CatChessPalette.TextPrimary,
            unfocusedTextColor = CatChessPalette.TextPrimary,
            cursorColor = CatChessPalette.AccentPrimary,
        ),
    )
}

@Composable
private fun JournalFilterBar(
    filter: JournalFilterState,
    onToggleOutcome: (PlayerOutcome) -> Unit,
    onToggleColor: (PlayerColor) -> Unit,
    onToggleSource: (GameSource) -> Unit,
    onSelectReviewFilter: (ReviewFilter) -> Unit,
    onToggleFavoritesOnly: () -> Unit,
    onResetFilters: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        JournalFilterChip(
            label = "Победа",
            selected = PlayerOutcome.WIN in filter.outcomes,
            onClick = { onToggleOutcome(PlayerOutcome.WIN) },
        )
        JournalFilterChip(
            label = "Ничья",
            selected = PlayerOutcome.DRAW in filter.outcomes,
            onClick = { onToggleOutcome(PlayerOutcome.DRAW) },
        )
        JournalFilterChip(
            label = "Поражение",
            selected = PlayerOutcome.LOSS in filter.outcomes,
            onClick = { onToggleOutcome(PlayerOutcome.LOSS) },
        )
        JournalFilterChip(
            label = "Белые",
            selected = PlayerColor.WHITE in filter.colors,
            onClick = { onToggleColor(PlayerColor.WHITE) },
        )
        JournalFilterChip(
            label = "Чёрные",
            selected = PlayerColor.BLACK in filter.colors,
            onClick = { onToggleColor(PlayerColor.BLACK) },
        )
        JournalFilterChip(
            label = "Свои",
            selected = GameSource.PLAYED in filter.sources,
            onClick = { onToggleSource(GameSource.PLAYED) },
        )
        JournalFilterChip(
            label = "Импорт",
            selected = GameSource.IMPORTED in filter.sources,
            onClick = { onToggleSource(GameSource.IMPORTED) },
        )
        JournalFilterChip(
            label = "Разобрано",
            selected = filter.reviewFilter == ReviewFilter.REVIEWED,
            onClick = {
                onSelectReviewFilter(
                    if (filter.reviewFilter == ReviewFilter.REVIEWED) ReviewFilter.ALL else ReviewFilter.REVIEWED,
                )
            },
        )
        JournalFilterChip(
            label = "Без разбора",
            selected = filter.reviewFilter == ReviewFilter.UNREVIEWED,
            onClick = {
                onSelectReviewFilter(
                    if (filter.reviewFilter == ReviewFilter.UNREVIEWED) ReviewFilter.ALL else ReviewFilter.UNREVIEWED,
                )
            },
        )
        JournalFilterChip(
            label = "Избранное",
            selected = filter.favoritesOnly,
            onClick = onToggleFavoritesOnly,
        )
        if (filter.activeFilterCount > 0) {
            JournalFilterChip(
                label = "Сброс (${filter.activeFilterCount})",
                selected = false,
                onClick = onResetFilters,
                accentColor = CatChessPalette.StatusWarning,
            )
        }
    }
}

@Composable
private fun JournalFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    accentColor: Color = CatChessPalette.AccentPrimary,
) {
    val bg = if (selected) CatChessPalette.AccentMuted else CatChessPalette.BgSurface
    val border = if (selected) accentColor else CatChessPalette.BorderDefault
    val textColor = if (selected) CatChessPalette.AccentHover else CatChessPalette.TextSecondary
    val shape = RoundedCornerShape(8.dp)

    Box(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = CatChessSpacing.Space3, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                color = textColor,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun ProgressSummaryCard(
    progress: ProgressSummaryUi,
    selectedPeriod: StatsBucketPeriod,
    isLoading: Boolean,
    onSelectPeriod: (StatsBucketPeriod) -> Unit,
    onToggleExpanded: () -> Unit,
) {
    CatCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Сводка прогресса",
                    style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                )
                Text(
                    text = "Партий: ${progress.totalGames}  |  +${progress.wins}  =${progress.draws}  -${progress.losses}",
                    style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextSecondary),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PeriodToggleChip(
                    label = "Нед.",
                    selected = selectedPeriod == StatsBucketPeriod.WEEK,
                    onClick = { onSelectPeriod(StatsBucketPeriod.WEEK) },
                )
                PeriodToggleChip(
                    label = "Мес.",
                    selected = selectedPeriod == StatsBucketPeriod.MONTH,
                    onClick = { onSelectPeriod(StatsBucketPeriod.MONTH) },
                )
            }
        }

        if (progress.isExpanded) {
            Spacer(modifier = Modifier.height(CatChessSpacing.Space3))

            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = CatChessPalette.AccentPrimary,
                    trackColor = CatChessPalette.BgOverlay,
                )
            } else if (progress.accuracyTrend.isEmpty() && progress.totalGames == 0) {
                Text(
                    text = "Сыграйте или импортируйте партии и запустите разбор, чтобы увидеть динамику точности.",
                    style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                )
            } else {
                // WDL compact bar
                WdlBarRow(
                    wins = progress.wins,
                    draws = progress.draws,
                    losses = progress.losses,
                    whiteWinRate = progress.whiteWinRatePercent,
                    blackWinRate = progress.blackWinRatePercent,
                )

                Spacer(modifier = Modifier.height(CatChessSpacing.Space3))

                // Vector accuracy chart
                Text(
                    text = "Динамика точности (%)",
                    style = MaterialTheme.typography.labelMedium.copy(color = CatChessPalette.TextSecondary),
                )
                Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                AccuracyTrendChart(
                    points = progress.accuracyTrend,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp),
                )

                if (progress.bestOpenings.isNotEmpty() || progress.worstOpenings.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space3),
                    ) {
                        OpeningMiniColumn(
                            title = "Лучшие дебюты",
                            items = progress.bestOpenings.take(3).toImmutableListCompat(),
                            accent = CatChessPalette.ClassBest,
                            byWinRate = progress.rankedByWinRateFallback,
                            modifier = Modifier.weight(1f),
                        )
                        OpeningMiniColumn(
                            title = "Слабые дебюты",
                            items = progress.worstOpenings.take(3).toImmutableListCompat(),
                            accent = CatChessPalette.ClassBlunder,
                            byWinRate = progress.rankedByWinRateFallback,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (progress.frequentMotifs.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Text(
                        text = "Частые причины ошибок",
                        style = MaterialTheme.typography.labelMedium.copy(color = CatChessPalette.TextSecondary),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
                    ) {
                        for (motif in progress.frequentMotifs) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(CatChessPalette.BgRecessed)
                                    .border(1.dp, CatChessPalette.BorderSubtle, RoundedCornerShape(6.dp))
                                    .padding(horizontal = CatChessSpacing.Space2, vertical = 4.dp),
                            ) {
                                Text(
                                    text = "${motif.labelRu}: ${motif.count} (${String.format(Locale.US, "%.0f%%", motif.sharePercent)})",
                                    style = CatChessTheme.monoStyles.metric.copy(
                                        color = CatChessPalette.ClassMistake,
                                        fontSize = 11.sp,
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun <T> List<T>.toImmutableListCompat(): ImmutableList<T> =
    kotlinx.collections.immutable.persistentListOf<T>().builder().apply { addAll(this@toImmutableListCompat) }.build()

@Composable
private fun PeriodToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) CatChessPalette.AccentMuted else CatChessPalette.BgRecessed
    val text = if (selected) CatChessPalette.AccentHover else CatChessPalette.TextMuted
    val border = if (selected) CatChessPalette.AccentPrimary else CatChessPalette.BorderSubtle
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = CatChessSpacing.Space2, vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(color = text),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun WdlBarRow(
    wins: Int,
    draws: Int,
    losses: Int,
    whiteWinRate: Float,
    blackWinRate: Float,
) {
    val total = (wins + draws + losses).coerceAtLeast(1).toFloat()
    val wFrac = wins / total
    val dFrac = draws / total
    val lFrac = losses / total

    Column(verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space1)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(CatChessPalette.BgRecessed),
        ) {
            if (wFrac > 0f) {
                Box(
                    modifier = Modifier
                        .weight(wFrac)
                        .fillMaxSize()
                        .background(CatChessPalette.AccentPrimary),
                )
            }
            if (dFrac > 0f) {
                Box(
                    modifier = Modifier
                        .weight(dFrac)
                        .fillMaxSize()
                        .background(CatChessPalette.TextMuted),
                )
            }
            if (lFrac > 0f) {
                Box(
                    modifier = Modifier
                        .weight(lFrac)
                        .fillMaxSize()
                        .background(CatChessPalette.ClassBlunder),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Белые: ${String.format(Locale.US, "%.0f%%", whiteWinRate)}",
                style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextSecondary),
            )
            Text(
                text = "Чёрные: ${String.format(Locale.US, "%.0f%%", blackWinRate)}",
                style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextSecondary),
            )
        }
    }
}

@Composable
private fun AccuracyTrendChart(
    points: ImmutableList<TrendPointUi>,
    modifier: Modifier = Modifier,
) {
    val lastValue = points.lastOrNull()?.avgAccuracy
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(CatChessPalette.BgRecessed)
            .border(1.dp, CatChessPalette.BorderSubtle, RoundedCornerShape(8.dp)),
    ) {
        if (points.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Нет разобранных партий за период",
                    style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                )
            }
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 12.dp),
            ) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                // Reference gridlines at 50%, 75%, 100%
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                for (ref in listOf(0.0f, 0.5f, 1.0f)) {
                    val y = h * (1f - ref)
                    drawLine(
                        color = CatChessPalette.BorderSubtle,
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dash,
                    )
                }

                val minY = 30f
                val maxY = 100f
                val coords = points.mapIndexed { idx, pt ->
                    val x = if (points.size > 1) w * idx / (points.size - 1).toFloat() else w / 2f
                    val norm = ((pt.avgAccuracy - minY) / (maxY - minY)).coerceIn(0f, 1f)
                    val y = h * (1f - norm)
                    Offset(x, y)
                }

                val linePath = Path().apply {
                    moveTo(coords[0].x, coords[0].y)
                    for (i in 1 until coords.size) {
                        val prev = coords[i - 1]
                        val curr = coords[i]
                        val cx = (prev.x + curr.x) * 0.5f
                        cubicTo(cx, prev.y, cx, curr.y, curr.x, curr.y)
                    }
                }

                if (coords.size > 1) {
                    val fillPath = Path().apply {
                        addPath(linePath)
                        lineTo(coords.last().x, h)
                        lineTo(coords.first().x, h)
                        close()
                    }
                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                CatChessPalette.AccentPrimary.copy(alpha = 0.28f),
                                Color.Transparent,
                            ),
                        ),
                    )
                    drawPath(
                        path = linePath,
                        color = CatChessPalette.AccentPrimary,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                for (pt in coords) {
                    drawCircle(color = CatChessPalette.BgCanvas, radius = 4.dp.toPx(), center = pt)
                    drawCircle(color = CatChessPalette.AccentHover, radius = 2.6.dp.toPx(), center = pt)
                }
            }

            if (lastValue != null) {
                Text(
                    text = String.format(Locale.US, "%.1f%%", lastValue),
                    style = CatChessTheme.monoStyles.accuracy.copy(
                        color = CatChessPalette.AccentHover,
                        fontSize = 11.sp,
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Text(
                text = points.first().periodKey,
                style = CatChessTheme.monoStyles.metric.copy(
                    color = CatChessPalette.TextMuted,
                    fontSize = 10.sp,
                ),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
            if (points.size > 1) {
                Text(
                    text = points.last().periodKey,
                    style = CatChessTheme.monoStyles.metric.copy(
                        color = CatChessPalette.TextMuted,
                        fontSize = 10.sp,
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun OpeningMiniColumn(
    title: String,
    items: ImmutableList<OpeningStatUi>,
    accent: Color,
    byWinRate: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium.copy(color = accent),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        for (item in items) {
            val metricText = if (!byWinRate && item.avgAccuracyPercent != null) {
                String.format(Locale.US, "%.0f%%", item.avgAccuracyPercent)
            } else {
                String.format(Locale.US, "%.0f%%", item.winRatePercent)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${item.ecoCode} (${item.gamesCount})",
                    style = CatChessTheme.monoStyles.notation.copy(
                        color = CatChessPalette.TextPrimary,
                        fontSize = 12.sp,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = metricText,
                    style = CatChessTheme.monoStyles.metric.copy(color = accent),
                )
            }
        }
    }
}

@Composable
private fun GameHistoryCard(
    game: GameSummary,
    onOpenReview: () -> Unit,
    onToggleFavorite: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val resultBadgeColor = when {
        game.result == GameResult.DRAW -> CatChessPalette.TextMuted
        (game.playerColor == PlayerColor.WHITE && game.result == GameResult.WHITE_WIN) ||
            (game.playerColor == PlayerColor.BLACK && game.result == GameResult.BLACK_WIN) ->
            CatChessPalette.AccentPrimary
        game.playerColor == PlayerColor.BOTH -> CatChessPalette.StatusInfo
        game.result == GameResult.ONGOING -> CatChessPalette.StatusWarning
        else -> CatChessPalette.ClassBlunder
    }

    val playerAccuracy = when (game.playerColor) {
        PlayerColor.WHITE -> game.whiteAccuracy
        PlayerColor.BLACK -> game.blackAccuracy
        PlayerColor.BOTH -> game.whiteAccuracy ?: game.blackAccuracy
    }

    val dateFormatted = remember(game.startedAt) {
        Instant.ofEpochMilli(game.startedAt)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(DATE_FORMATTER)
    }

    CatCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpenReview,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
        ) {
            // Color-coded result pill
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(resultBadgeColor.copy(alpha = 0.16f))
                    .border(1.dp, resultBadgeColor.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = game.result.pgnToken,
                    style = CatChessTheme.monoStyles.metric.copy(
                        color = resultBadgeColor,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(CatChessPalette.EvalWhite),
                    )
                    Text(
                        text = buildPlayerLabel(game.whiteName, game.whiteElo),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            color = CatChessPalette.TextPrimary,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(CatChessPalette.EvalBlack)
                            .border(1.dp, CatChessPalette.BorderStrong, CircleShape),
                    )
                    Text(
                        text = buildPlayerLabel(game.blackName, game.blackElo),
                        style = MaterialTheme.typography.bodyLarge.copy(
                            color = CatChessPalette.TextSecondary,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (game.isReviewed && playerAccuracy != null) {
                AccuracyBadge(accuracyPercent = playerAccuracy.toFloat())
            } else {
                Text(
                    text = "${(game.plyCount + 1) / 2} х.",
                    style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextMuted),
                )
            }
        }

        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = listOfNotNull(
                    game.ecoCode?.takeIf { it.isNotBlank() },
                    game.openingName?.takeIf { it.isNotBlank() },
                ).joinToString(" ").ifBlank { "Без ECO" },
                style = MaterialTheme.typography.labelSmall.copy(
                    color = CatChessPalette.ClassBook,
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
            Text(
                text = listOfNotNull(
                    game.timeControl?.takeIf { it.isNotBlank() && it != "-" },
                    dateFormatted,
                ).joinToString("  |  "),
                style = CatChessTheme.monoStyles.metric.copy(
                    color = CatChessPalette.TextMuted,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
                softWrap = false,
            )
        }

        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
        HorizontalDivider(color = CatChessPalette.BorderSubtle)
        Spacer(modifier = Modifier.height(CatChessSpacing.Space1))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            OutlinedButton(
                onClick = onOpenReview,
                contentPadding = PaddingValues(horizontal = CatChessSpacing.Space3, vertical = 4.dp),
                shape = RoundedCornerShape(8.dp),
            ) {
                Icon(
                    imageVector = CatChessIcons.Review,
                    contentDescription = null,
                    tint = CatChessPalette.AccentPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(CatChessSpacing.Space1))
                Text(
                    text = if (game.isReviewed) "Разбор" else "Анализ",
                    style = MaterialTheme.typography.labelMedium.copy(color = CatChessPalette.TextPrimary),
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (game.isFavorite) CatChessIcons.StarFilled else CatChessIcons.Star,
                        contentDescription = if (game.isFavorite) "Убрать из избранного" else "В избранное",
                        tint = if (game.isFavorite) CatChessPalette.StatusWarning else CatChessPalette.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onExport, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = CatChessIcons.Export,
                        contentDescription = "Экспорт PGN",
                        tint = CatChessPalette.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = CatChessIcons.Trash,
                        contentDescription = "Удалить партию",
                        tint = CatChessPalette.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyJournalCard(
    hasActiveFilters: Boolean,
    onResetFilters: () -> Unit,
    onOpenImportDialog: () -> Unit,
) {
    CatCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = CatChessSpacing.Space4),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
        ) {
            Icon(
                imageVector = CatChessIcons.Journal,
                contentDescription = null,
                tint = CatChessPalette.TextMuted,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = if (hasActiveFilters) "По фильтрам ничего не найдено" else "Журнал пока пуст",
                style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
            )
            Text(
                text = if (hasActiveFilters) {
                    "Измените поисковый запрос или сбросьте активные фильтры."
                } else {
                    "Сыграйте партию или импортируйте PGN из файла или буфера обмена."
                },
                style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                if (hasActiveFilters) {
                    OutlinedButton(onClick = onResetFilters) {
                        Text("Сбросить фильтры")
                    }
                }
                Button(
                    onClick = onOpenImportDialog,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CatChessPalette.AccentPrimary,
                        contentColor = CatChessPalette.OnAccent,
                    ),
                ) {
                    Text("Импорт PGN")
                }
            }
        }
    }
}

@Composable
private fun PgnImportDialog(
    state: PgnImportDialogState,
    onDismiss: () -> Unit,
    onTextChange: (String) -> Unit,
    onDuplicatePolicyChange: (DuplicatePolicy) -> Unit,
    onColorChange: (PlayerColor) -> Unit,
    onPasteClipboard: () -> Unit,
    onPickFile: () -> Unit,
    onStartImport: () -> Unit,
    onCancelImport: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!state.isRunning) onDismiss() },
        containerColor = CatChessPalette.BgElevated,
        title = {
            Text(
                text = "Импорт PGN",
                style = MaterialTheme.typography.titleLarge.copy(color = CatChessPalette.TextPrimary),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
                ) {
                    OutlinedButton(
                        onClick = onPasteClipboard,
                        enabled = !state.isRunning,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Icon(CatChessIcons.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Буфер", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onPickFile,
                        enabled = !state.isRunning,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Icon(CatChessIcons.Import, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Файл", maxLines = 1)
                    }
                }

                OutlinedTextField(
                    value = state.pgnText,
                    onValueChange = onTextChange,
                    enabled = !state.isRunning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(120.dp),
                    placeholder = {
                        Text(
                            text = "[Event \"...\"]\n1. e4 e5 2. Nf3 Nc6 ...",
                            style = CatChessTheme.monoStyles.notation.copy(color = CatChessPalette.TextMuted),
                        )
                    },
                    textStyle = CatChessTheme.monoStyles.notation.copy(color = CatChessPalette.TextPrimary),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = CatChessPalette.BgRecessed,
                        unfocusedContainerColor = CatChessPalette.BgRecessed,
                        focusedBorderColor = CatChessPalette.AccentPrimary,
                        unfocusedBorderColor = CatChessPalette.BorderDefault,
                    ),
                )

                Text(
                    text = "Дубликаты (SHA-256)",
                    style = MaterialTheme.typography.labelMedium.copy(color = CatChessPalette.TextSecondary),
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    JournalFilterChip(
                        label = "Пропускать",
                        selected = state.duplicatePolicy == DuplicatePolicy.SKIP,
                        onClick = { if (!state.isRunning) onDuplicatePolicyChange(DuplicatePolicy.SKIP) },
                    )
                    JournalFilterChip(
                        label = "Обновить метки",
                        selected = state.duplicatePolicy == DuplicatePolicy.REPLACE_METADATA,
                        onClick = { if (!state.isRunning) onDuplicatePolicyChange(DuplicatePolicy.REPLACE_METADATA) },
                    )
                    JournalFilterChip(
                        label = "Копия",
                        selected = state.duplicatePolicy == DuplicatePolicy.IMPORT_AS_COPY,
                        onClick = { if (!state.isRunning) onDuplicatePolicyChange(DuplicatePolicy.IMPORT_AS_COPY) },
                    )
                }

                Text(
                    text = "Цвет игрока по умолчанию",
                    style = MaterialTheme.typography.labelMedium.copy(color = CatChessPalette.TextSecondary),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    JournalFilterChip(
                        label = "Оба",
                        selected = state.defaultPlayerColor == PlayerColor.BOTH,
                        onClick = { if (!state.isRunning) onColorChange(PlayerColor.BOTH) },
                    )
                    JournalFilterChip(
                        label = "Белые",
                        selected = state.defaultPlayerColor == PlayerColor.WHITE,
                        onClick = { if (!state.isRunning) onColorChange(PlayerColor.WHITE) },
                    )
                    JournalFilterChip(
                        label = "Чёрные",
                        selected = state.defaultPlayerColor == PlayerColor.BLACK,
                        onClick = { if (!state.isRunning) onColorChange(PlayerColor.BLACK) },
                    )
                }

                if (state.isRunning || state.isFinished || state.gamesParsed > 0) {
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    if (state.isRunning) {
                        if (state.progressFraction != null) {
                            LinearProgressIndicator(
                                progress = { state.progressFraction },
                                modifier = Modifier.fillMaxWidth(),
                                color = CatChessPalette.AccentPrimary,
                                trackColor = CatChessPalette.BgOverlay,
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = CatChessPalette.AccentPrimary,
                                trackColor = CatChessPalette.BgOverlay,
                            )
                        }
                    }
                    state.currentTitle?.let { title ->
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = "Разобрано: ${state.gamesParsed}  |  Импорт: ${state.gamesImported}  |  Дубликаты: ${state.gamesSkippedDuplicate}  |  Ошибки: ${state.gamesFailed}",
                        style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextPrimary),
                    )
                }

                state.statusError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.StatusDanger),
                    )
                }
            }
        },
        confirmButton = {
            if (state.isRunning) {
                OutlinedButton(onClick = onCancelImport) {
                    Text("Остановить")
                }
            } else if (state.isFinished && state.gamesParsed > 0 && state.statusError == null) {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CatChessPalette.AccentPrimary,
                        contentColor = CatChessPalette.OnAccent,
                    ),
                ) {
                    Text("Готово")
                }
            } else {
                Button(
                    onClick = onStartImport,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CatChessPalette.AccentPrimary,
                        contentColor = CatChessPalette.OnAccent,
                    ),
                ) {
                    Text("Импортировать")
                }
            }
        },
        dismissButton = {
            if (!state.isRunning) {
                TextButton(onClick = onDismiss) {
                    Text("Закрыть", color = CatChessPalette.TextSecondary)
                }
            }
        },
    )
}

private fun buildPlayerLabel(name: String, elo: Int?): String =
    if (elo != null && elo > 0) "$name ($elo)" else name

private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.US)
