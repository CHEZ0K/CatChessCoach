package ru.chezok.catchess.feature.review

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.collections.immutable.ImmutableList
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.designsystem.board.ChessBoardCanvas
import ru.chezok.catchess.core.designsystem.board.EvalBar
import ru.chezok.catchess.core.designsystem.board.EvalBarOrientation
import ru.chezok.catchess.core.designsystem.components.AccuracyBadge
import ru.chezok.catchess.core.designsystem.components.EvalGraphCanvas
import ru.chezok.catchess.core.designsystem.icons.CatChessIcons
import ru.chezok.catchess.core.designsystem.icons.ClassificationBadge
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme
import ru.chezok.catchess.core.designsystem.theme.ClassificationColors
import ru.chezok.catchess.core.skins.BoardTheme
import ru.chezok.catchess.core.skins.BuiltInSkins
import ru.chezok.catchess.core.skins.PieceRendererCache
import java.util.Locale

/**
 * Stateful Hilt-wired entry point for `:feature:review`.
 * Navigation hosts in `:app` mount this composable directly.
 */
@Composable
fun ReviewRoute(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    pieceRendererCache: PieceRendererCache? = null,
    boardTheme: BoardTheme = BuiltInSkins.forestClassic,
    viewModel: ReviewViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ReviewEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.text)
                ReviewEffect.NavigateBack -> onNavigateBack()
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CatChessPalette.BgApp,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        ReviewScreen(
            state = state,
            pieceRendererCache = pieceRendererCache,
            boardTheme = boardTheme,
            onNavigateBack = viewModel::onNavigateBack,
            onTogglePauseResume = viewModel::onTogglePauseResume,
            onCancelAnalysis = viewModel::onCancelAnalysis,
            onOpenReportSheet = viewModel::onOpenReportSheet,
            onDismissReportSheet = viewModel::onDismissReportSheet,
            onFirstPly = viewModel::onFirstPly,
            onPrevPly = viewModel::onPrevPly,
            onNextPly = viewModel::onNextPly,
            onLastPly = viewModel::onLastPly,
            onSelectPly = viewModel::onSelectPly,
            onFlipBoard = viewModel::onFlipBoard,
            onToggleBestArrow = viewModel::onToggleBestArrow,
            onToggleThreatArrow = viewModel::onToggleThreatArrow,
            onToggleMultiPvArrows = viewModel::onToggleMultiPvArrows,
            onToggleSandbox = viewModel::onToggleSandbox,
            onSquareTap = viewModel::onSquareTap,
            onMoveAttempt = viewModel::onMoveAttempt,
            onSelectPromotion = viewModel::onSelectPromotion,
            onCancelPromotion = viewModel::onCancelPromotion,
            onClickMultiPvLine = viewModel::onClickMultiPvLine,
            onRequestCoachExplanation = viewModel::onRequestCoachExplanation,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        )
    }
}

/**
 * Stateless Game Review screen enforcing the Zero-Jump Board invariant (0f px shift)
 * through [ZeroJumpReviewLayout].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(
    state: ReviewUiState,
    pieceRendererCache: PieceRendererCache?,
    modifier: Modifier = Modifier,
    boardTheme: BoardTheme = BuiltInSkins.forestClassic,
    isLandscapeOverride: Boolean? = null,
    onNavigateBack: () -> Unit = {},
    onTogglePauseResume: () -> Unit = {},
    onCancelAnalysis: () -> Unit = {},
    onOpenReportSheet: () -> Unit = {},
    onDismissReportSheet: () -> Unit = {},
    onFirstPly: () -> Unit = {},
    onPrevPly: () -> Unit = {},
    onNextPly: () -> Unit = {},
    onLastPly: () -> Unit = {},
    onSelectPly: (Int) -> Unit = {},
    onFlipBoard: () -> Unit = {},
    onToggleBestArrow: () -> Unit = {},
    onToggleThreatArrow: () -> Unit = {},
    onToggleMultiPvArrows: () -> Unit = {},
    onToggleSandbox: () -> Unit = {},
    onSquareTap: (Int) -> Unit = {},
    onMoveAttempt: (Int, Int) -> Unit = { _, _ -> },
    onSelectPromotion: (PieceType) -> Unit = {},
    onCancelPromotion: () -> Unit = {},
    onClickMultiPvLine: (ReviewMultiPvLineUi) -> Unit = {},
    onRequestCoachExplanation: () -> Unit = {},
) {
    val configuration = LocalConfiguration.current
    val isLandscape = isLandscapeOverride
        ?: (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
            configuration.screenWidthDp >= 600)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgApp),
    ) {
        ZeroJumpReviewLayout(
            isLandscape = isLandscape,
            showVerticalEvalBar = true,
            modifier = Modifier.fillMaxSize(),
        ) {
            ReviewTopBarSlot(
                progress = state.analysisProgress,
                whiteAccuracy = state.whiteReport.accuracyPercent,
                blackAccuracy = state.blackReport.accuracyPercent,
                onNavigateBack = onNavigateBack,
                onTogglePauseResume = onTogglePauseResume,
                onCancelAnalysis = onCancelAnalysis,
                onOpenReportSheet = onOpenReportSheet,
                modifier = Modifier
                    .layoutId(ReviewSlot.TopBar)
                    .testTag(ReviewTestTags.TopBarSlot),
            )

            ReviewOpeningLineSlot(
                openingText = state.openingText,
                isSandboxBranch = state.isSandboxBranch,
                showThreatArrow = state.showThreatArrow,
                onToggleThreatArrow = onToggleThreatArrow,
                onToggleSandbox = onToggleSandbox,
                modifier = Modifier
                    .layoutId(ReviewSlot.OpeningLine)
                    .testTag(ReviewTestTags.OpeningLineSlot),
            )

            ReviewPlayerBarSlot(
                player = state.opponent,
                modifier = Modifier
                    .layoutId(ReviewSlot.OpponentBar)
                    .testTag(ReviewTestTags.OpponentBarSlot),
            )

            EvalBar(
                winProbWhite = state.eval.winProbWhite,
                formattedScore = state.eval.formattedScore,
                isWhiteAdvantage = state.eval.isWhiteAdvantage,
                orientation = EvalBarOrientation.VERTICAL,
                isFlipped = state.board.isFlipped,
                modifier = Modifier
                    .layoutId(ReviewSlot.EvalBar)
                    .testTag(ReviewTestTags.EvalBarSlot),
            )

            Box(
                modifier = Modifier
                    .layoutId(ReviewSlot.Board)
                    .testTag(ReviewTestTags.BoardSlot),
            ) {
                ChessBoardCanvas(
                    state = state.board,
                    pieceRendererCache = pieceRendererCache,
                    boardTheme = boardTheme,
                    onSquareTap = onSquareTap,
                    onMoveAttempt = onMoveAttempt,
                    onSelectPromotion = onSelectPromotion,
                    onCancelPromotion = onCancelPromotion,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            ReviewPlayerBarSlot(
                player = state.player,
                modifier = Modifier
                    .layoutId(ReviewSlot.PlayerBar)
                    .testTag(ReviewTestTags.PlayerBarSlot),
            )

            ReviewMoveCardSlot(
                moveLabel = state.currentMoveLabel,
                classification = state.currentMoveClass,
                winLossFormatted = state.winLossFormatted,
                seeValueFormatted = state.seeValueFormatted,
                seeMotifs = state.seeMotifs,
                coach = state.coach,
                showBestArrow = state.showBestArrow,
                showMultiPvArrows = state.showMultiPvArrows,
                onToggleBestArrow = onToggleBestArrow,
                onToggleMultiPvArrows = onToggleMultiPvArrows,
                onRequestCoach = onRequestCoachExplanation,
                modifier = Modifier
                    .layoutId(ReviewSlot.MoveCard)
                    .testTag(ReviewTestTags.MoveCardSlot),
            )

            Box(
                modifier = Modifier
                    .layoutId(ReviewSlot.MiniEvalGraph)
                    .testTag(ReviewTestTags.MiniEvalGraphSlot)
                    .fillMaxSize()
                    .background(CatChessPalette.BgApp)
                    .padding(horizontal = CatChessSpacing.Space2, vertical = 2.dp),
            ) {
                EvalGraphCanvas(
                    points = state.evalGraph,
                    currentPly = state.currentPly,
                    onSelectPly = onSelectPly,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            ReviewFlexBelowSlot(
                multiPvLines = state.multiPvLines,
                onClickLine = onClickMultiPvLine,
                modifier = Modifier
                    .layoutId(ReviewSlot.FlexBelow)
                    .testTag(ReviewTestTags.FlexBelowSlot),
            )

            ReviewBottomNavSlot(
                currentPly = state.currentPly,
                totalPlies = state.totalPlies,
                isSandboxBranch = state.isSandboxBranch,
                onFirstPly = onFirstPly,
                onPrevPly = onPrevPly,
                onNextPly = onNextPly,
                onLastPly = onLastPly,
                onFlipBoard = onFlipBoard,
                onToggleSandbox = onToggleSandbox,
                modifier = Modifier
                    .layoutId(ReviewSlot.BottomNav)
                    .testTag(ReviewTestTags.BottomNavSlot),
            )
        }

        if (state.showReportSheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = onDismissReportSheet,
                sheetState = sheetState,
                containerColor = CatChessPalette.BgElevated,
                contentColor = CatChessPalette.TextPrimary,
            ) {
                GameReportSheetContent(
                    resultPgn = state.resultPgn,
                    white = state.whiteReport,
                    black = state.blackReport,
                )
            }
        }
    }
}

@Composable
private fun ReviewTopBarSlot(
    progress: ReviewAnalysisProgressUi,
    whiteAccuracy: Float?,
    blackAccuracy: Float?,
    onNavigateBack: () -> Unit,
    onTogglePauseResume: () -> Unit,
    onCancelAnalysis: () -> Unit,
    onOpenReportSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgSurface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = CatChessSpacing.Space1),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space1),
        ) {
            IconButton(onClick = onNavigateBack, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = CatChessIcons.Back,
                    contentDescription = "Назад",
                    tint = CatChessPalette.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = if (progress.isRunning) progress.statusLabel else "Анализ",
                color = CatChessPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (whiteAccuracy != null) {
                AccuracyBadge(accuracyPercent = whiteAccuracy, label = "W")
            }
            if (blackAccuracy != null) {
                AccuracyBadge(accuracyPercent = blackAccuracy, label = "B")
            }

            if (progress.isRunning) {
                IconButton(onClick = onTogglePauseResume, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = if (progress.isPaused) CatChessIcons.Play else CatChessIcons.Pause,
                        contentDescription = if (progress.isPaused) "Продолжить" else "Пауза",
                        tint = CatChessPalette.AccentPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onCancelAnalysis, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = CatChessIcons.Close,
                        contentDescription = "Остановить",
                        tint = CatChessPalette.StatusDanger,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                IconButton(onClick = onOpenReportSheet, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = CatChessIcons.Review,
                        contentDescription = "Отчёт партии",
                        tint = CatChessPalette.AccentPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        // Fixed bottom hairline progress bar inside TopBar (0px layout shift).
        if (progress.isRunning) {
            LinearProgressIndicator(
                progress = { progress.fraction.coerceIn(0f, 1f) },
                color = if (progress.isPaused) CatChessPalette.StatusWarning else CatChessPalette.AccentPrimary,
                trackColor = CatChessPalette.BorderSubtle,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun ReviewOpeningLineSlot(
    openingText: String,
    isSandboxBranch: Boolean,
    showThreatArrow: Boolean,
    onToggleThreatArrow: () -> Unit,
    onToggleSandbox: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgApp)
            .padding(horizontal = CatChessSpacing.Space3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
    ) {
        Text(
            text = openingText.ifBlank { "Начальная позиция" },
            color = CatChessPalette.TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isSandboxBranch) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(CatChessPalette.StatusInfoContainer)
                    .border(1.dp, CatChessPalette.StatusInfo.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .clickable(onClick = onToggleSandbox)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = CatChessIcons.Branch,
                    contentDescription = "Вернуться в основную линию",
                    tint = CatChessPalette.StatusInfo,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = "Ветка / Возврат",
                    color = CatChessPalette.StatusInfo,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Icon(
            imageVector = CatChessIcons.Threat,
            contentDescription = "Стрелка угрозы",
            tint = if (showThreatArrow) CatChessPalette.StatusDanger else CatChessPalette.TextDisabled,
            modifier = Modifier
                .size(16.dp)
                .clickable(onClick = onToggleThreatArrow),
        )
    }
}

@Composable
private fun ReviewPlayerBarSlot(
    player: ReviewPlayerBarUi,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgApp)
            .padding(horizontal = CatChessSpacing.Space3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (player.isWhite) CatChessPalette.EvalWhite else CatChessPalette.BgElevated)
                .border(1.dp, CatChessPalette.BorderDefault, RoundedCornerShape(4.dp)),
        )
        Text(
            text = player.name,
            color = CatChessPalette.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (player.ratingLabel.isNotBlank()) {
            Text(
                text = "(${player.ratingLabel})",
                style = CatChessTheme.monoStyles.rating.copy(color = CatChessPalette.TextMuted),
                maxLines = 1,
                softWrap = false,
            )
        }
        if (player.materialAdvantage > 0) {
            Text(
                text = "+${player.materialAdvantage}",
                style = CatChessTheme.monoStyles.rating.copy(color = CatChessPalette.AccentPrimary),
                maxLines = 1,
                softWrap = false,
            )
        }
        if (player.accuracyPercent != null) {
            Text(
                text = String.format(Locale.US, "%.1f%%", player.accuracyPercent),
                style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextSecondary),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ReviewMoveCardSlot(
    moveLabel: String,
    classification: MoveClassification?,
    winLossFormatted: String,
    seeValueFormatted: String,
    seeMotifs: ImmutableList<SeeMotifChipUi>,
    coach: ReviewCoachUi,
    showBestArrow: Boolean,
    showMultiPvArrows: Boolean,
    onToggleBestArrow: () -> Unit,
    onToggleMultiPvArrows: () -> Unit,
    onRequestCoach: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val cardAccent = classification?.let { ClassificationColors.surfaceColorOf(it) }
        ?: CatChessPalette.BgRecessed

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = CatChessSpacing.Space2, vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(cardAccent)
            .border(1.dp, CatChessPalette.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = CatChessSpacing.Space2, vertical = 4.dp),
    ) {
        // Header row: badge + SAN + delta + SEE + quick toggles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (classification != null) {
                ClassificationBadge(classification = classification, size = 20.dp)
            }
            Text(
                text = moveLabel,
                style = CatChessTheme.monoStyles.notation.copy(
                    color = CatChessPalette.TextPrimary,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                softWrap = false,
            )
            if (winLossFormatted.isNotBlank()) {
                Text(
                    text = winLossFormatted,
                    style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.StatusDanger),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (seeValueFormatted.isNotBlank()) {
                Text(
                    text = seeValueFormatted,
                    style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.StatusInfo),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            MiniToggleChip(label = "Best", active = showBestArrow, onClick = onToggleBestArrow)
            MiniToggleChip(label = "PV", active = showMultiPvArrows, onClick = onToggleMultiPvArrows)
        }

        // Scrollable coach explanation + SEE motif chips inside fixed 76dp card
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                .drawWithContent {
                    drawContent()
                    val fadePx = 8.dp.toPx()
                    if (scrollState.canScrollBackward) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black),
                                startY = 0f,
                                endY = fadePx,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                    if (scrollState.canScrollForward) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.Black, Color.Transparent),
                                startY = (size.height - fadePx).coerceAtLeast(0f),
                                endY = size.height,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(onClick = onRequestCoach)
                    .verticalScroll(scrollState),
            ) {
                if (seeMotifs.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        items(seeMotifs, key = { it.id }) { motif ->
                            val bg = if (motif.isCritical) {
                                CatChessPalette.StatusDangerContainer
                            } else {
                                CatChessPalette.BgElevated
                            }
                            val fg = if (motif.isCritical) {
                                CatChessPalette.StatusDanger
                            } else {
                                CatChessPalette.TextSecondary
                            }
                            Text(
                                text = motif.label,
                                color = fg,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(bg)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                Text(
                    text = if (coach.isLoading) "Загрузка объяснения..." else coach.message,
                    color = if (coach.message.isBlank()) CatChessPalette.TextMuted else CatChessPalette.TextPrimary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun MiniToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        color = if (active) CatChessPalette.OnAccent else CatChessPalette.TextMuted,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (active) CatChessPalette.AccentPrimary else CatChessPalette.BgElevated)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ReviewFlexBelowSlot(
    multiPvLines: ImmutableList<ReviewMultiPvLineUi>,
    onClickLine: (ReviewMultiPvLineUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgApp)
            .padding(horizontal = CatChessSpacing.Space3, vertical = 2.dp),
    ) {
        for (idx in 0 until 3) {
            val line = multiPvLines.getOrNull(idx)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(enabled = line != null) { line?.let(onClickLine) }
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
            ) {
                if (line != null) {
                    Text(
                        text = "PV${line.rank}",
                        style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextMuted),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = "(${line.scoreFormatted})",
                        style = CatChessTheme.monoStyles.metric.copy(
                            color = if (line.rank == 1) CatChessPalette.AccentPrimary else CatChessPalette.StatusInfo,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = line.preview,
                        style = CatChessTheme.monoStyles.notation.copy(color = CatChessPalette.TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "d${line.depth}",
                        style = CatChessTheme.monoStyles.rating.copy(color = CatChessPalette.TextMuted),
                        maxLines = 1,
                        softWrap = false,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(if (idx == 0) 0.7f else if (idx == 1) 0.55f else 0.42f)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(CatChessPalette.BorderSubtle.copy(alpha = 0.45f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewBottomNavSlot(
    currentPly: Int,
    totalPlies: Int,
    isSandboxBranch: Boolean,
    onFirstPly: () -> Unit,
    onPrevPly: () -> Unit,
    onNextPly: () -> Unit,
    onLastPly: () -> Unit,
    onFlipBoard: () -> Unit,
    onToggleSandbox: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgSurface)
            .border(1.dp, CatChessPalette.BorderSubtle)
            .padding(horizontal = CatChessSpacing.Space1),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        NavIconButton(
            icon = CatChessIcons.First,
            label = "В начало",
            enabled = currentPly > 0 || isSandboxBranch,
            onClick = onFirstPly,
        )
        NavIconButton(
            icon = CatChessIcons.Prev,
            label = "Назад",
            enabled = currentPly > 0 || isSandboxBranch,
            onClick = onPrevPly,
        )
        NavIconButton(
            icon = CatChessIcons.Next,
            label = "Вперёд",
            enabled = !isSandboxBranch && currentPly < totalPlies,
            onClick = onNextPly,
        )
        NavIconButton(
            icon = CatChessIcons.Last,
            label = "В конец",
            enabled = !isSandboxBranch && currentPly < totalPlies,
            onClick = onLastPly,
        )
        NavIconButton(
            icon = CatChessIcons.FlipBoard,
            label = "Поворот",
            enabled = true,
            onClick = onFlipBoard,
        )
        NavIconButton(
            icon = CatChessIcons.Branch,
            label = if (isSandboxBranch) "Линия" else "Sandbox",
            enabled = true,
            tint = if (isSandboxBranch) CatChessPalette.StatusInfo else CatChessPalette.TextPrimary,
            onClick = onToggleSandbox,
        )
    }
}

@Composable
private fun NavIconButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = CatChessPalette.TextPrimary,
) {
    val resolvedTint = if (enabled) tint else CatChessPalette.TextDisabled
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = resolvedTint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            color = resolvedTint,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun GameReportSheetContent(
    resultPgn: String,
    white: SideSummaryReportUi,
    black: SideSummaryReportUi,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = CatChessSpacing.Space4, vertical = CatChessSpacing.Space2),
        verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space3),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Отчёт партии",
                color = CatChessPalette.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = resultPgn,
                style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentPrimary),
            )
        }

        // Accuracy summary row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
        ) {
            ReportAccuracyCard(side = white, isWhite = true, modifier = Modifier.weight(1f))
            ReportAccuracyCard(side = black, isWhite = false, modifier = Modifier.weight(1f))
        }

        HorizontalDivider(color = CatChessPalette.BorderSubtle)

        // All 10 classification category counts
        for (classification in MoveClassification.entries) {
            val wCount = white.classCounts[classification] ?: 0
            val bCount = black.classCounts[classification] ?: 0
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = wCount.toString(),
                    style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextPrimary),
                    modifier = Modifier.width(36.dp),
                )
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ClassificationBadge(classification = classification, size = 18.dp)
                    Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
                    Text(
                        text = ClassificationColors.labelOf(classification),
                        color = CatChessPalette.TextSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                }
                Text(
                    text = bCount.toString(),
                    style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextPrimary),
                    modifier = Modifier.width(36.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(CatChessSpacing.Space4))
    }
}

@Composable
private fun ReportAccuracyCard(
    side: SideSummaryReportUi,
    isWhite: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(CatChessPalette.BgSurface)
            .border(1.dp, CatChessPalette.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(CatChessSpacing.Space3),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = if (isWhite) "Белые" else "Чёрные",
            color = CatChessPalette.TextMuted,
            fontSize = 11.sp,
        )
        Text(
            text = side.name,
            color = CatChessPalette.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = side.accuracyPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "--",
            style = CatChessTheme.monoStyles.clock.copy(color = CatChessPalette.AccentPrimary),
        )
        if (side.estimatedElo != null) {
            Text(
                text = "Est. Elo ${side.estimatedElo}",
                style = CatChessTheme.monoStyles.rating.copy(color = CatChessPalette.TextSecondary),
            )
        }
    }
}
