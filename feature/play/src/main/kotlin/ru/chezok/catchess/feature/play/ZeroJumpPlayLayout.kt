package ru.chezok.catchess.feature.play

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import kotlin.math.min

/**
 * Compile-time slot constants guaranteeing the Zero-Jump Board invariant (0f px shift).
 *
 * Portrait vertical budget:
 *   TopBar (44dp) + OpeningLine (24dp) + CoachBanner (68dp) + OpponentBar (48dp) = 184dp top anchor
 *   PlayerBar (48dp) + BottomActions (56dp) = 104dp bottom fixed
 *   FIXED_VERTICAL_DP = 288dp
 */
object ZeroJumpPlayMetrics {
    val TopBarDp: Dp = CatChessSpacing.TopBarHeight
    val OpeningLineDp: Dp = CatChessSpacing.OpeningSlotHeight
    val CoachBannerDp: Dp = CatChessSpacing.CoachBannerHeight
    val CoachBannerLandscapeDp: Dp = CatChessSpacing.CoachBannerLandscapeHeight
    val OpponentBarDp: Dp = CatChessSpacing.OpponentBarHeight
    val PlayerBarDp: Dp = CatChessSpacing.PlayerBarHeight
    val BottomActionsDp: Dp = CatChessSpacing.BottomActionsHeight
    val EvalBarWidthDp: Dp = CatChessSpacing.EvalBarWidth
    val EvalBarGapDp: Dp = CatChessSpacing.EvalBarGap
    val EvalBarHorizontalDp: Dp = CatChessSpacing.EvalBarHorizontalHeight

    val TopBoardAnchorDp: Dp = TopBarDp + OpeningLineDp + CoachBannerDp + OpponentBarDp // 184.dp
    val FixedVerticalDp: Dp = TopBoardAnchorDp + PlayerBarDp + BottomActionsDp // 288.dp

    const val MIN_BOARD_SIDE_PX: Int = 160
    const val LANDSCAPE_MAX_BOARD_FRACTION: Float = 0.56f
}

/**
 * Semantics test tags exported for Compose UI Zero-Jump verification tests.
 */
object ZeroJumpTestTags {
    const val TopBarSlot = "zero_jump_top_bar"
    const val OpeningLineSlot = "zero_jump_opening_line"
    const val CoachBannerSlot = "zero_jump_coach_banner"
    const val CoachBannerScroll = "zero_jump_coach_banner_scroll"
    const val OpponentBarSlot = "zero_jump_opponent_bar"
    const val EvalBarSlot = "zero_jump_eval_bar"
    const val BoardSlot = "zero_jump_board"
    const val PlayerBarSlot = "zero_jump_player_bar"
    const val FlexBelowSlot = "zero_jump_flex_below"
    const val BottomActionsSlot = "zero_jump_bottom_actions"
    const val MultiPvSlot = "zero_jump_multi_pv"
    const val PromotionOverlay = "zero_jump_promotion_overlay"
}

/**
 * Layout slot identifiers for [ZeroJumpPlayLayout].
 */
enum class PlaySlot {
    TopBar,
    OpeningLine,
    CoachBanner,
    OpponentBar,
    EvalBar,
    Board,
    PlayerBar,
    FlexBelow,
    BottomActions,
}

/**
 * Single-purpose custom [Layout] enforcing the Zero-Jump Board invariant (0f px shift).
 *
 * The board rectangle (`left`, `top`, `side`) is computed strictly from window constraints,
 * orientation, EvalBar mode, and compile-time slot heights BEFORE measuring any dynamic child.
 * `boardSidePx` is floored to a multiple of 8 px to prevent sub-pixel seams between squares.
 * All remaining vertical space (`flexBelowPx`) is placed strictly beneath the board and PlayerBar.
 */
@Composable
fun ZeroJumpPlayLayout(
    isLandscape: Boolean,
    showVerticalEvalBar: Boolean,
    modifier: Modifier = Modifier,
    showHorizontalEvalBar: Boolean = false,
    content: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier,
        content = content,
    ) { measurables, constraints ->
        val maxW = constraints.maxWidth
        val maxH = constraints.maxHeight

        val topBarPx = ZeroJumpPlayMetrics.TopBarDp.roundToPx()
        val openingPx = ZeroJumpPlayMetrics.OpeningLineDp.roundToPx()
        val coachPx = ZeroJumpPlayMetrics.CoachBannerDp.roundToPx()
        val coachLandscapePx = ZeroJumpPlayMetrics.CoachBannerLandscapeDp.roundToPx()
        val opponentPx = ZeroJumpPlayMetrics.OpponentBarDp.roundToPx()
        val playerPx = ZeroJumpPlayMetrics.PlayerBarDp.roundToPx()
        val actionsPx = ZeroJumpPlayMetrics.BottomActionsDp.roundToPx()

        val hasVerticalEval = showVerticalEvalBar && !showHorizontalEvalBar
        val hasHorizontalEval = showHorizontalEvalBar
        val evalWidthPx = if (hasVerticalEval) ZeroJumpPlayMetrics.EvalBarWidthDp.roundToPx() else 0
        val evalGapPx = if (hasVerticalEval) ZeroJumpPlayMetrics.EvalBarGapDp.roundToPx() else 0
        val evalGutterPx = evalWidthPx + evalGapPx
        val evalHorizontalHeightPx = if (hasHorizontalEval) {
            ZeroJumpPlayMetrics.EvalBarHorizontalDp.roundToPx()
        } else {
            0
        }
        val evalHorizontalGapPx = if (hasHorizontalEval) {
            ZeroJumpPlayMetrics.EvalBarGapDp.roundToPx()
        } else {
            0
        }

        val byId = measurables.associateBy { it.layoutId }

        if (!isLandscape) {
            val fixedVertPx = topBarPx + openingPx + coachPx + opponentPx +
                evalHorizontalHeightPx + evalHorizontalGapPx + playerPx + actionsPx
            val availableW = (maxW - evalGutterPx).coerceAtLeast(0)
            val availableH = (maxH - fixedVertPx).coerceAtLeast(0)
            val rawSide = min(availableW, availableH)
                .coerceAtLeast(min(ZeroJumpPlayMetrics.MIN_BOARD_SIDE_PX, min(availableW, availableH)))
            val boardSide = ((rawSide / 8) * 8).coerceAtLeast(0)

            val rowWidth = evalGutterPx + boardSide
            val rowLeft = ((maxW - rowWidth) / 2).coerceAtLeast(0)
            val boardLeft = rowLeft + evalGutterPx
            val topBoardAnchorPx = topBarPx + openingPx + coachPx + opponentPx
            val evalHorizTop = topBoardAnchorPx
            val boardTop = topBoardAnchorPx + evalHorizontalHeightPx + evalHorizontalGapPx
            val playerTop = boardTop + boardSide
            val flexTop = playerTop + playerPx
            val flexHeight = (maxH - flexTop - actionsPx).coerceAtLeast(0)

            val topBar = byId[PlaySlot.TopBar]?.measure(Constraints.fixed(maxW, topBarPx))
            val opening = byId[PlaySlot.OpeningLine]?.measure(Constraints.fixed(maxW, openingPx))
            val coach = byId[PlaySlot.CoachBanner]?.measure(Constraints.fixed(maxW, coachPx))
            val opponent = byId[PlaySlot.OpponentBar]?.measure(Constraints.fixed(maxW, opponentPx))
            val evalBar = when {
                hasVerticalEval -> byId[PlaySlot.EvalBar]?.measure(
                    Constraints.fixed(evalWidthPx, boardSide),
                )
                hasHorizontalEval -> byId[PlaySlot.EvalBar]?.measure(
                    Constraints.fixed(boardSide, evalHorizontalHeightPx),
                )
                else -> null
            }
            val board = byId[PlaySlot.Board]?.measure(Constraints.fixed(boardSide, boardSide))
            val player = byId[PlaySlot.PlayerBar]?.measure(Constraints.fixed(maxW, playerPx))
            val flexBelow = byId[PlaySlot.FlexBelow]?.measure(Constraints.fixed(maxW, flexHeight))
            val actions = byId[PlaySlot.BottomActions]?.measure(Constraints.fixed(maxW, actionsPx))

            layout(maxW, maxH) {
                var y = 0
                topBar?.placeRelative(0, y)
                y += topBarPx
                opening?.placeRelative(0, y)
                y += openingPx
                coach?.placeRelative(0, y)
                y += coachPx
                opponent?.placeRelative(0, y)

                if (hasVerticalEval) {
                    evalBar?.placeRelative(rowLeft, boardTop)
                } else if (hasHorizontalEval) {
                    evalBar?.placeRelative(boardLeft, evalHorizTop)
                }
                board?.placeRelative(boardLeft, boardTop)
                player?.placeRelative(0, playerTop)
                flexBelow?.placeRelative(0, flexTop)
                actions?.placeRelative(0, (maxH - actionsPx).coerceAtLeast(0))
            }
        } else {
            // Landscape phone / tablet layout: board column on left, info panel on right.
            val maxBoardColW = (maxW * ZeroJumpPlayMetrics.LANDSCAPE_MAX_BOARD_FRACTION).toInt()
            val availW = (maxBoardColW - evalGutterPx).coerceAtLeast(0)
            val availH = (maxH - opponentPx - playerPx - evalHorizontalHeightPx - evalHorizontalGapPx)
                .coerceAtLeast(0)
            val rawSide = min(availW, availH)
            val boardSide = ((rawSide / 8) * 8).coerceAtLeast(0)

            val boardColW = boardSide + evalGutterPx
            val totalBoardColH = opponentPx + evalHorizontalHeightPx + evalHorizontalGapPx + boardSide + playerPx
            val boardColTop = ((maxH - totalBoardColH) / 2).coerceAtLeast(0)
            val boardTop = boardColTop + opponentPx + evalHorizontalHeightPx + evalHorizontalGapPx
            val sideLeft = boardColW
            val sideW = (maxW - sideLeft).coerceAtLeast(0)
            val flexSideH = (maxH - topBarPx - openingPx - coachLandscapePx - actionsPx).coerceAtLeast(0)

            val opponent = byId[PlaySlot.OpponentBar]?.measure(Constraints.fixed(boardColW, opponentPx))
            val evalBar = when {
                hasVerticalEval -> byId[PlaySlot.EvalBar]?.measure(
                    Constraints.fixed(evalWidthPx, boardSide),
                )
                hasHorizontalEval -> byId[PlaySlot.EvalBar]?.measure(
                    Constraints.fixed(boardSide, evalHorizontalHeightPx),
                )
                else -> null
            }
            val board = byId[PlaySlot.Board]?.measure(Constraints.fixed(boardSide, boardSide))
            val player = byId[PlaySlot.PlayerBar]?.measure(Constraints.fixed(boardColW, playerPx))

            val topBar = byId[PlaySlot.TopBar]?.measure(Constraints.fixed(sideW, topBarPx))
            val opening = byId[PlaySlot.OpeningLine]?.measure(Constraints.fixed(sideW, openingPx))
            val coach = byId[PlaySlot.CoachBanner]?.measure(Constraints.fixed(sideW, coachLandscapePx))
            val flexBelow = byId[PlaySlot.FlexBelow]?.measure(Constraints.fixed(sideW, flexSideH))
            val actions = byId[PlaySlot.BottomActions]?.measure(Constraints.fixed(sideW, actionsPx))

            layout(maxW, maxH) {
                opponent?.placeRelative(0, boardColTop)
                board?.placeRelative(0, boardTop)
                if (hasVerticalEval) {
                    evalBar?.placeRelative(boardSide + evalGapPx, boardTop)
                } else if (hasHorizontalEval) {
                    evalBar?.placeRelative(0, boardColTop + opponentPx)
                }
                player?.placeRelative(0, boardTop + boardSide)

                var sy = 0
                topBar?.placeRelative(sideLeft, sy)
                sy += topBarPx
                opening?.placeRelative(sideLeft, sy)
                sy += openingPx
                coach?.placeRelative(sideLeft, sy)
                sy += coachLandscapePx
                flexBelow?.placeRelative(sideLeft, sy)
                actions?.placeRelative(sideLeft, (maxH - actionsPx).coerceAtLeast(0))
            }
        }
    }
}
