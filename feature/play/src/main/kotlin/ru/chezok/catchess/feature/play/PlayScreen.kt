package ru.chezok.catchess.feature.play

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.collections.immutable.ImmutableList
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.designsystem.board.ChessBoardCanvas
import ru.chezok.catchess.core.designsystem.board.EvalBar
import ru.chezok.catchess.core.designsystem.board.EvalBarOrientation
import ru.chezok.catchess.core.designsystem.components.ClockPill
import ru.chezok.catchess.core.designsystem.components.CoachAvatarBadge
import ru.chezok.catchess.core.designsystem.icons.CatChessIcons
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme
import ru.chezok.catchess.core.skins.BoardTheme
import ru.chezok.catchess.core.skins.BuiltInSkins
import ru.chezok.catchess.core.skins.PieceRendererCache

/**
 * Stateful Hilt-wired entry point for `:feature:play`.
 * Navigation hosts in `:app` mount this composable directly.
 */
@Composable
fun PlayRoute(
    onNavigateBack: () -> Unit,
    onOpenReview: (gameId: Long) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    coachAvatarPainter: Painter? = null,
    pieceRendererCache: PieceRendererCache? = null,
    boardTheme: BoardTheme = BuiltInSkins.forestClassic,
    viewModel: PlayViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboardManager = LocalClipboardManager.current

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is PlayEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.text)
                is PlayEffect.CopyText -> clipboardManager.setText(AnnotatedString(effect.value))
                is PlayEffect.OpenReview -> onOpenReview(effect.gameId)
                PlayEffect.NavigateBack -> onNavigateBack()
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CatChessPalette.BgApp,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        PlayScreen(
            state = state,
            pieceRendererCache = pieceRendererCache,
            boardTheme = boardTheme,
            coachAvatarPainter = coachAvatarPainter,
            onNavigateBack = viewModel::onNavigateBack,
            onOpenSettings = onOpenSettings,
            onSquareTap = viewModel::onSquareTap,
            onMoveAttempt = viewModel::onMoveAttempt,
            onSelectPromotion = viewModel::onSelectPromotion,
            onCancelPromotion = viewModel::onCancelPromotion,
            onRequestHint = viewModel::onRequestHint,
            onUndoMove = viewModel::onUndoMove,
            onRequestResign = viewModel::onRequestResign,
            onConfirmResign = viewModel::onConfirmResign,
            onDismissResign = viewModel::onDismissResign,
            onFlipBoard = viewModel::onFlipBoard,
            onOpenMoreSheet = viewModel::onOpenMoreSheet,
            onDismissMoreSheet = viewModel::onDismissMoreSheet,
            onOpenCoachSheet = viewModel::onOpenCoachSheet,
            onDismissCoachSheet = viewModel::onDismissCoachSheet,
            onToggleMute = viewModel::onToggleMute,
            onToggleEvalBar = viewModel::onToggleEvalBar,
            onCopyFen = viewModel::onCopyFen,
            onCopyPgn = viewModel::onCopyPgn,
            onRematch = viewModel::onRematch,
            onOpenReview = viewModel::onOpenReviewFromGameOver,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        )
    }
}

/**
 * Stateless Play screen enforcing the Zero-Jump Board invariant (0f px shift)
 * through [ZeroJumpPlayLayout].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayScreen(
    state: PlayUiState,
    pieceRendererCache: PieceRendererCache?,
    modifier: Modifier = Modifier,
    boardTheme: BoardTheme = BuiltInSkins.forestClassic,
    coachAvatarPainter: Painter? = null,
    isLandscapeOverride: Boolean? = null,
    onNavigateBack: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onSquareTap: (Int) -> Unit = {},
    onMoveAttempt: (Int, Int) -> Unit = { _, _ -> },
    onSelectPromotion: (PieceType) -> Unit = {},
    onCancelPromotion: () -> Unit = {},
    onRequestHint: () -> Unit = {},
    onUndoMove: () -> Unit = {},
    onRequestResign: () -> Unit = {},
    onConfirmResign: () -> Unit = {},
    onDismissResign: () -> Unit = {},
    onFlipBoard: () -> Unit = {},
    onOpenMoreSheet: () -> Unit = {},
    onDismissMoreSheet: () -> Unit = {},
    onOpenCoachSheet: () -> Unit = {},
    onDismissCoachSheet: () -> Unit = {},
    onToggleMute: () -> Unit = {},
    onToggleEvalBar: () -> Unit = {},
    onCopyFen: () -> Unit = {},
    onCopyPgn: () -> Unit = {},
    onRematch: () -> Unit = {},
    onOpenReview: () -> Unit = {},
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
        ZeroJumpPlayLayout(
            isLandscape = isLandscape,
            showVerticalEvalBar = state.showEvalBar && !state.isHorizontalEvalBar,
            showHorizontalEvalBar = state.showEvalBar && state.isHorizontalEvalBar,
            modifier = Modifier.fillMaxSize(),
        ) {
            PlayTopBarSlot(
                timeControlLabel = state.timeControlLabel,
                botName = state.botName,
                isEngineReady = state.isEngineReady,
                onNavigateBack = onNavigateBack,
                onOpenSettings = onOpenSettings,
                modifier = Modifier
                    .layoutId(PlaySlot.TopBar)
                    .testTag(ZeroJumpTestTags.TopBarSlot),
            )

            OpeningLineSlot(
                openingText = state.openingText,
                threatBanner = state.coach.threatBanner,
                modifier = Modifier
                    .layoutId(PlaySlot.OpeningLine)
                    .testTag(ZeroJumpTestTags.OpeningLineSlot),
            )

            CoachBannerSlot(
                coach = state.coach,
                coachAvatarPainter = coachAvatarPainter,
                onClick = onOpenCoachSheet,
                modifier = Modifier
                    .layoutId(PlaySlot.CoachBanner)
                    .testTag(ZeroJumpTestTags.CoachBannerSlot),
            )

            PlayerBarSlot(
                player = state.opponent,
                isBot = true,
                isThinking = state.isBotThinking,
                modifier = Modifier
                    .layoutId(PlaySlot.OpponentBar)
                    .testTag(ZeroJumpTestTags.OpponentBarSlot),
            )

            if (state.showEvalBar) {
                EvalBar(
                    winProbWhite = state.eval.winProbWhite,
                    formattedScore = state.eval.formattedScore,
                    isWhiteAdvantage = state.eval.isWhiteAdvantage,
                    orientation = if (state.isHorizontalEvalBar) {
                        EvalBarOrientation.HORIZONTAL
                    } else {
                        EvalBarOrientation.VERTICAL
                    },
                    isFlipped = state.board.isFlipped,
                    modifier = Modifier
                        .layoutId(PlaySlot.EvalBar)
                        .testTag(ZeroJumpTestTags.EvalBarSlot),
                )
            }

            Box(
                modifier = Modifier
                    .layoutId(PlaySlot.Board)
                    .testTag(ZeroJumpTestTags.BoardSlot),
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

            PlayerBarSlot(
                player = state.player,
                isBot = false,
                isThinking = false,
                modifier = Modifier
                    .layoutId(PlaySlot.PlayerBar)
                    .testTag(ZeroJumpTestTags.PlayerBarSlot),
            )

            PlayFlexBelowSlot(
                movePairs = state.moveHistoryPairs,
                multiPvLines = state.multiPvLines,
                showMultiPv = state.showMultiPvInPlay,
                modifier = Modifier
                    .layoutId(PlaySlot.FlexBelow)
                    .testTag(ZeroJumpTestTags.FlexBelowSlot),
            )

            PlayBottomActionsSlot(
                canUndo = state.canUndo,
                isGameOver = state.isGameOver,
                isHintLoading = state.isHintLoading,
                onRequestHint = onRequestHint,
                onUndoMove = onUndoMove,
                onRequestResign = onRequestResign,
                onFlipBoard = onFlipBoard,
                onOpenMoreSheet = onOpenMoreSheet,
                modifier = Modifier
                    .layoutId(PlaySlot.BottomActions)
                    .testTag(ZeroJumpTestTags.BottomActionsSlot),
            )
        }

        // Resignation confirmation overlay (does not shift BoardSlot).
        if (state.showResignConfirm) {
            AlertDialog(
                onDismissRequest = onDismissResign,
                containerColor = CatChessPalette.BgElevated,
                title = {
                    Text(
                        text = "Сдаться в партии?",
                        color = CatChessPalette.TextPrimary,
                    )
                },
                text = {
                    Text(
                        text = "Партия будет засчитана как поражение и сохранена в журнале.",
                        color = CatChessPalette.TextSecondary,
                    )
                },
                confirmButton = {
                    Button(
                        onClick = onConfirmResign,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CatChessPalette.StatusDanger,
                            contentColor = CatChessPalette.OnAccent,
                        ),
                    ) {
                        Text(text = "Сдаться")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismissResign) {
                        Text(text = "Отмена", color = CatChessPalette.TextSecondary)
                    }
                },
            )
        }

        // Game-over dialog rendered strictly above Scrim without shifting BoardSlot.
        val gameOver = state.gameOverDialog
        if (gameOver != null) {
            AlertDialog(
                onDismissRequest = {},
                containerColor = CatChessPalette.BgElevated,
                title = {
                    Column {
                        Text(
                            text = gameOver.title,
                            color = CatChessPalette.TextPrimary,
                        )
                        Text(
                            text = "${gameOver.reason} (${gameOver.resultPgn})",
                            style = CatChessTheme.monoStyles.metric.copy(
                                color = CatChessPalette.TextSecondary,
                            ),
                        )
                    }
                },
                text = {
                    Text(
                        text = "Выберите дальнейшее действие: разбор партии, реванш или возврат назад.",
                        color = CatChessPalette.TextSecondary,
                    )
                },
                confirmButton = {
                    Button(
                        onClick = onOpenReview,
                        enabled = gameOver.savedGameId != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CatChessPalette.AccentPrimary,
                            contentColor = CatChessPalette.OnAccent,
                        ),
                    ) {
                        Text(text = "Game Review")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                        OutlinedButton(onClick = onRematch) {
                            Text(text = "Реванш", color = CatChessPalette.TextPrimary)
                        }
                        TextButton(onClick = onNavigateBack) {
                            Text(text = "Выход", color = CatChessPalette.TextSecondary)
                        }
                    }
                },
            )
        }

        // More actions bottom sheet (overlay; zero layout shift).
        if (state.showMoreSheet) {
            val sheetState = rememberModalBottomSheetState()
            ModalBottomSheet(
                onDismissRequest = onDismissMoreSheet,
                sheetState = sheetState,
                containerColor = CatChessPalette.BgElevated,
                contentColor = CatChessPalette.TextPrimary,
            ) {
                PlayMoreSheetContent(
                    isSoundMuted = state.isSoundMuted,
                    showEvalBar = state.showEvalBar,
                    onToggleMute = {
                        onToggleMute()
                        onDismissMoreSheet()
                    },
                    onToggleEvalBar = {
                        onToggleEvalBar()
                        onDismissMoreSheet()
                    },
                    onCopyFen = {
                        onCopyFen()
                        onDismissMoreSheet()
                    },
                    onCopyPgn = {
                        onCopyPgn()
                        onDismissMoreSheet()
                    },
                    onRematch = {
                        onRematch()
                        onDismissMoreSheet()
                    },
                )
            }
        }

        // Full coach commentary sheet (overlay; zero layout shift).
        if (state.showCoachSheet) {
            val sheetState = rememberModalBottomSheetState()
            ModalBottomSheet(
                onDismissRequest = onDismissCoachSheet,
                sheetState = sheetState,
                containerColor = CatChessPalette.BgElevated,
                contentColor = CatChessPalette.TextPrimary,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = CatChessSpacing.Space4, vertical = CatChessSpacing.Space3),
                    verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space3),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space3),
                    ) {
                        CoachAvatarBadge(
                            mood = state.coach.mood,
                            painter = coachAvatarPainter,
                            size = 44.dp,
                        )
                        Column {
                            Text(
                                text = "CatChessCoach",
                                color = CatChessPalette.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (state.coach.isFromCache) "Из кэша" else "Разбор позиции",
                                color = CatChessPalette.TextMuted,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    Text(
                        text = state.coach.message.ifBlank { "Комментарий появится после следующего хода." },
                        color = CatChessPalette.TextPrimary,
                        lineHeight = 21.sp,
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space4))
                }
            }
        }
    }
}

@Composable
private fun PlayTopBarSlot(
    timeControlLabel: String,
    botName: String,
    isEngineReady: Boolean,
    onNavigateBack: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgSurface)
            .padding(horizontal = CatChessSpacing.Space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onNavigateBack, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = CatChessIcons.Back,
                contentDescription = "Назад",
                tint = CatChessPalette.TextPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = timeControlLabel,
            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentPrimary),
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = "  |  ",
            color = CatChessPalette.BorderStrong,
            maxLines = 1,
        )
        Text(
            text = botName,
            color = CatChessPalette.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .padding(horizontal = CatChessSpacing.Space1)
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    if (isEngineReady) CatChessPalette.AccentPrimary else CatChessPalette.StatusWarning,
                ),
        )
        IconButton(onClick = onOpenSettings, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = CatChessIcons.Settings,
                contentDescription = "Настройки",
                tint = CatChessPalette.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun OpeningLineSlot(
    openingText: String,
    threatBanner: ThreatBannerUi?,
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
        if (threatBanner != null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(CatChessPalette.StatusDangerContainer)
                    .border(1.dp, CatChessPalette.StatusDanger.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = CatChessIcons.Threat,
                    contentDescription = "Угроза",
                    tint = CatChessPalette.StatusDanger,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = if (threatBanner.targetSquare.isNotBlank()) {
                        "${threatBanner.label} ${threatBanner.targetSquare}"
                    } else {
                        threatBanner.label
                    },
                    color = CatChessPalette.StatusDanger,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
internal fun CoachBannerSlot(
    coach: CoachBannerUi,
    coachAvatarPainter: Painter?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = CatChessSpacing.Space2, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(CatChessPalette.BgRecessed)
            .border(1.dp, CatChessPalette.BorderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = CatChessSpacing.Space2, vertical = CatChessSpacing.Space1),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoachAvatarBadge(
                mood = coach.mood,
                painter = coachAvatarPainter,
                size = 40.dp,
            )
            Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        val fadePx = 10.dp.toPx()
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
                        .testTag(ZeroJumpTestTags.CoachBannerScroll)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = coach.message.ifBlank { "Тренер наблюдает за партией." },
                        color = if (coach.message.isBlank()) CatChessPalette.TextMuted else CatChessPalette.TextPrimary,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerBarSlot(
    player: PlayerBarUi,
    isBot: Boolean,
    isThinking: Boolean,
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
                .size(28.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (player.isWhite) CatChessPalette.EvalWhite else CatChessPalette.BgElevated)
                .border(1.dp, CatChessPalette.BorderDefault, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isBot) CatChessIcons.Cpu else CatChessIcons.Shield,
                contentDescription = null,
                tint = if (player.isWhite) CatChessPalette.OnAccent else CatChessPalette.TextPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space1),
            ) {
                Text(
                    text = player.name,
                    color = CatChessPalette.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "(${player.ratingLabel})",
                    style = CatChessTheme.monoStyles.rating.copy(color = CatChessPalette.TextMuted),
                    maxLines = 1,
                    softWrap = false,
                )
                if (isThinking) {
                    Text(
                        text = "думает",
                        color = CatChessPalette.StatusInfo,
                        fontSize = 11.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space1),
            ) {
                if (player.capturedPieces.isNotEmpty()) {
                    val countText = "x${player.capturedPieces.size}"
                    Text(
                        text = countText,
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
            }
        }
        ClockPill(
            timeFormatted = player.clockFormatted,
            isActive = player.isActiveTurn,
            isLowTime = player.isLowTime,
        )
    }
}

@Composable
private fun PlayFlexBelowSlot(
    movePairs: ImmutableList<MoveHistoryPairUi>,
    multiPvLines: ImmutableList<MultiPvLineUi>,
    showMultiPv: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(movePairs.size) {
        if (movePairs.isNotEmpty()) {
            listState.animateScrollToItem(movePairs.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgApp),
    ) {
        HorizontalDivider(color = CatChessPalette.BorderSubtle, thickness = 1.dp)

        // Move strip (horizontal scroll)
        if (movePairs.isNotEmpty()) {
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .background(CatChessPalette.BgRecessed),
                contentPadding = PaddingValues(horizontal = CatChessSpacing.Space3),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space3),
            ) {
                items(movePairs, key = { it.moveNumber }) { pair ->
                    val label = if (pair.blackSan != null) {
                        "${pair.moveNumber}. ${pair.whiteSan} ${pair.blackSan}"
                    } else {
                        "${pair.moveNumber}. ${pair.whiteSan}"
                    }
                    Text(
                        text = label,
                        style = CatChessTheme.monoStyles.notation.copy(color = CatChessPalette.TextSecondary),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // Fixed 3-row MultiPV area strictly below the board and PlayerBar.
        if (showMultiPv) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(ZeroJumpTestTags.MultiPvSlot)
                    .padding(horizontal = CatChessSpacing.Space3, vertical = CatChessSpacing.Space1),
            ) {
                for (slotIndex in 0 until 3) {
                    val line = multiPvLines.getOrNull(slotIndex)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp),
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
                                text = line.sanPreview,
                                style = CatChessTheme.monoStyles.notation.copy(color = CatChessPalette.TextPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(if (slotIndex == 0) 0.72f else if (slotIndex == 1) 0.56f else 0.44f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(CatChessPalette.BorderSubtle.copy(alpha = 0.5f)),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayBottomActionsSlot(
    canUndo: Boolean,
    isGameOver: Boolean,
    isHintLoading: Boolean,
    onRequestHint: () -> Unit,
    onUndoMove: () -> Unit,
    onRequestResign: () -> Unit,
    onFlipBoard: () -> Unit,
    onOpenMoreSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgSurface)
            .border(width = 1.dp, color = CatChessPalette.BorderSubtle)
            .padding(horizontal = CatChessSpacing.Space1),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        ActionBarButton(
            icon = CatChessIcons.Hint,
            label = "Подсказка",
            enabled = !isGameOver && !isHintLoading,
            tint = if (isHintLoading) CatChessPalette.StatusInfo else CatChessPalette.TextPrimary,
            onClick = onRequestHint,
        )
        ActionBarButton(
            icon = CatChessIcons.Undo,
            label = "Отмена",
            enabled = canUndo,
            onClick = onUndoMove,
        )
        ActionBarButton(
            icon = CatChessIcons.Resign,
            label = "Сдаться",
            enabled = !isGameOver,
            tint = CatChessPalette.StatusDanger,
            onClick = onRequestResign,
        )
        ActionBarButton(
            icon = CatChessIcons.FlipBoard,
            label = "Поворот",
            enabled = true,
            onClick = onFlipBoard,
        )
        ActionBarButton(
            icon = CatChessIcons.More,
            label = "Ещё",
            enabled = true,
            onClick = onOpenMoreSheet,
        )
    }
}

@Composable
private fun ActionBarButton(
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
            .padding(horizontal = CatChessSpacing.Space2, vertical = 4.dp),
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
private fun PlayMoreSheetContent(
    isSoundMuted: Boolean,
    showEvalBar: Boolean,
    onToggleMute: () -> Unit,
    onToggleEvalBar: () -> Unit,
    onCopyFen: () -> Unit,
    onCopyPgn: () -> Unit,
    onRematch: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = CatChessSpacing.Space4, vertical = CatChessSpacing.Space2),
    ) {
        SheetActionRow(
            icon = if (isSoundMuted) CatChessIcons.VolumeOn else CatChessIcons.VolumeOff,
            label = if (isSoundMuted) "Включить звук" else "Выключить звук",
            onClick = onToggleMute,
        )
        SheetActionRow(
            icon = CatChessIcons.Review,
            label = if (showEvalBar) "Скрыть EvalBar" else "Показать EvalBar",
            onClick = onToggleEvalBar,
        )
        SheetActionRow(
            icon = CatChessIcons.Copy,
            label = "Копировать FEN",
            onClick = onCopyFen,
        )
        SheetActionRow(
            icon = CatChessIcons.Export,
            label = "Копировать PGN",
            onClick = onCopyPgn,
        )
        SheetActionRow(
            icon = CatChessIcons.Play,
            label = "Новая партия (реванш)",
            onClick = onRematch,
        )
        Spacer(modifier = Modifier.height(CatChessSpacing.Space4))
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = CatChessSpacing.Space2, vertical = CatChessSpacing.Space3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space3),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = CatChessPalette.TextSecondary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            color = CatChessPalette.TextPrimary,
            fontSize = 15.sp,
        )
    }
}
