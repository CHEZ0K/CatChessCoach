package ru.chezok.catchess.feature.review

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
 * Compile-time slot constants guaranteeing the Zero-Jump Board invariant (0f px shift)
 * for the Game Review screen.
 *
 * Portrait vertical budget:
 *   TopBar (44dp) + OpeningLine (24dp) + OpponentBar (40dp) = 108dp top anchor
 *   PlayerBar (40dp) + MoveCard (76dp) + MiniEvalGraph (48dp) + BottomNav (56dp) = 220dp bottom fixed
 *   FIXED_REVIEW_DP = 328dp
 */
object ZeroJumpReviewMetrics {
    val TopBarDp: Dp = CatChessSpacing.TopBarHeight // 44.dp
    val OpeningLineDp: Dp = CatChessSpacing.OpeningSlotHeight // 24.dp
    val OpponentBarDp: Dp = CatChessSpacing.CompactPlayerBarHeight // 40.dp
    val PlayerBarDp: Dp = CatChessSpacing.CompactPlayerBarHeight // 40.dp
    val MoveCardDp: Dp = CatChessSpacing.MoveCardHeight // 76.dp
    val MiniEvalGraphDp: Dp = CatChessSpacing.EvalGraphMinHeight // 48.dp
    val BottomNavDp: Dp = CatChessSpacing.BottomActionsHeight // 56.dp
    val EvalBarWidthDp: Dp = CatChessSpacing.EvalBarWidth // 14.dp
    val EvalBarGapDp: Dp = CatChessSpacing.EvalBarGap // 4.dp

    val TopBoardAnchorDp: Dp = TopBarDp + OpeningLineDp + OpponentBarDp // 108.dp
    val FixedReviewDp: Dp = TopBoardAnchorDp + PlayerBarDp + MoveCardDp + MiniEvalGraphDp + BottomNavDp // 328.dp

    const val MIN_BOARD_SIDE_PX: Int = 160
    const val LANDSCAPE_MAX_BOARD_FRACTION: Float = 0.56f
}

/**
 * Semantics test tags for Game Review Zero-Jump UI verification.
 */
object ReviewTestTags {
    const val TopBarSlot = "review_top_bar"
    const val OpeningLineSlot = "review_opening_line"
    const val OpponentBarSlot = "review_opponent_bar"
    const val EvalBarSlot = "review_eval_bar"
    const val BoardSlot = "review_board"
    const val PlayerBarSlot = "review_player_bar"
    const val MoveCardSlot = "review_move_card"
    const val MiniEvalGraphSlot = "review_mini_eval_graph"
    const val FlexBelowSlot = "review_flex_below"
    const val BottomNavSlot = "review_bottom_nav"
}

/**
 * Layout slot identifiers for [ZeroJumpReviewLayout].
 */
enum class ReviewSlot {
    TopBar,
    OpeningLine,
    OpponentBar,
    EvalBar,
    Board,
    PlayerBar,
    MoveCard,
    MiniEvalGraph,
    FlexBelow,
    BottomNav,
}

/**
 * Single-purpose custom [Layout] enforcing the Zero-Jump Board invariant (0f px shift)
 * on the Game Review screen.
 *
 * Computes `boardSidePx` (floored to a multiple of 8 px) and `topBoardAnchorPx` (108dp portrait)
 * strictly from constraints and constants before measuring any dynamic child.
 * Remaining vertical space (`flexBelowPx`) is placed strictly beneath [ReviewSlot.MiniEvalGraph]
 * and above [ReviewSlot.BottomNav].
 */
@Composable
fun ZeroJumpReviewLayout(
    isLandscape: Boolean,
    showVerticalEvalBar: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier,
        content = content,
    ) { measurables, constraints ->
        val maxW = constraints.maxWidth
        val maxH = constraints.maxHeight

        val topBarPx = ZeroJumpReviewMetrics.TopBarDp.roundToPx()
        val openingPx = ZeroJumpReviewMetrics.OpeningLineDp.roundToPx()
        val opponentPx = ZeroJumpReviewMetrics.OpponentBarDp.roundToPx()
        val playerPx = ZeroJumpReviewMetrics.PlayerBarDp.roundToPx()
        val moveCardPx = ZeroJumpReviewMetrics.MoveCardDp.roundToPx()
        val evalGraphPx = ZeroJumpReviewMetrics.MiniEvalGraphDp.roundToPx()
        val bottomNavPx = ZeroJumpReviewMetrics.BottomNavDp.roundToPx()
        val evalWidthPx = if (showVerticalEvalBar) ZeroJumpReviewMetrics.EvalBarWidthDp.roundToPx() else 0
        val evalGapPx = if (showVerticalEvalBar) ZeroJumpReviewMetrics.EvalBarGapDp.roundToPx() else 0
        val evalGutterPx = evalWidthPx + evalGapPx

        val byId = measurables.associateBy { it.layoutId }

        if (!isLandscape) {
            val fixedVertPx = topBarPx + openingPx + opponentPx + playerPx +
                moveCardPx + evalGraphPx + bottomNavPx
            val availableW = (maxW - evalGutterPx).coerceAtLeast(0)
            val availableH = (maxH - fixedVertPx).coerceAtLeast(0)
            val rawSide = min(availableW, availableH)
                .coerceAtLeast(min(ZeroJumpReviewMetrics.MIN_BOARD_SIDE_PX, min(availableW, availableH)))
            val boardSide = ((rawSide / 8) * 8).coerceAtLeast(0)

            val rowWidth = evalGutterPx + boardSide
            val rowLeft = ((maxW - rowWidth) / 2).coerceAtLeast(0)
            val boardLeft = rowLeft + evalGutterPx
            val boardTop = topBarPx + openingPx + opponentPx
            val playerTop = boardTop + boardSide
            val moveCardTop = playerTop + playerPx
            val evalGraphTop = moveCardTop + moveCardPx
            val flexTop = evalGraphTop + evalGraphPx
            val flexHeight = (maxH - flexTop - bottomNavPx).coerceAtLeast(0)

            val topBar = byId[ReviewSlot.TopBar]?.measure(Constraints.fixed(maxW, topBarPx))
            val opening = byId[ReviewSlot.OpeningLine]?.measure(Constraints.fixed(maxW, openingPx))
            val opponent = byId[ReviewSlot.OpponentBar]?.measure(Constraints.fixed(maxW, opponentPx))
            val evalBar = if (showVerticalEvalBar) {
                byId[ReviewSlot.EvalBar]?.measure(Constraints.fixed(evalWidthPx, boardSide))
            } else {
                null
            }
            val board = byId[ReviewSlot.Board]?.measure(Constraints.fixed(boardSide, boardSide))
            val player = byId[ReviewSlot.PlayerBar]?.measure(Constraints.fixed(maxW, playerPx))
            val moveCard = byId[ReviewSlot.MoveCard]?.measure(Constraints.fixed(maxW, moveCardPx))
            val evalGraph = byId[ReviewSlot.MiniEvalGraph]?.measure(Constraints.fixed(maxW, evalGraphPx))
            val flexBelow = byId[ReviewSlot.FlexBelow]?.measure(Constraints.fixed(maxW, flexHeight))
            val bottomNav = byId[ReviewSlot.BottomNav]?.measure(Constraints.fixed(maxW, bottomNavPx))

            layout(maxW, maxH) {
                var y = 0
                topBar?.placeRelative(0, y)
                y += topBarPx
                opening?.placeRelative(0, y)
                y += openingPx
                opponent?.placeRelative(0, y)

                evalBar?.placeRelative(rowLeft, boardTop)
                board?.placeRelative(boardLeft, boardTop)
                player?.placeRelative(0, playerTop)
                moveCard?.placeRelative(0, moveCardTop)
                evalGraph?.placeRelative(0, evalGraphTop)
                flexBelow?.placeRelative(0, flexTop)
                bottomNav?.placeRelative(0, (maxH - bottomNavPx).coerceAtLeast(0))
            }
        } else {
            // Landscape / tablet: board column on left, review panel on right.
            val maxBoardColW = (maxW * ZeroJumpReviewMetrics.LANDSCAPE_MAX_BOARD_FRACTION).toInt()
            val availW = (maxBoardColW - evalGutterPx).coerceAtLeast(0)
            val availH = (maxH - opponentPx - playerPx).coerceAtLeast(0)
            val rawSide = min(availW, availH)
            val boardSide = ((rawSide / 8) * 8).coerceAtLeast(0)

            val boardColW = boardSide + evalGutterPx
            val boardColTop = ((maxH - (opponentPx + boardSide + playerPx)) / 2).coerceAtLeast(0)
            val boardTop = boardColTop + opponentPx
            val sideLeft = boardColW
            val sideW = (maxW - sideLeft).coerceAtLeast(0)
            val moveCardLandPx = moveCardPx + 12.dp.roundToPx()
            val flexSideH = (maxH - topBarPx - openingPx - moveCardLandPx - evalGraphPx - bottomNavPx)
                .coerceAtLeast(0)

            val opponent = byId[ReviewSlot.OpponentBar]?.measure(Constraints.fixed(boardColW, opponentPx))
            val board = byId[ReviewSlot.Board]?.measure(Constraints.fixed(boardSide, boardSide))
            val evalBar = if (showVerticalEvalBar) {
                byId[ReviewSlot.EvalBar]?.measure(Constraints.fixed(evalWidthPx, boardSide))
            } else {
                null
            }
            val player = byId[ReviewSlot.PlayerBar]?.measure(Constraints.fixed(boardColW, playerPx))

            val topBar = byId[ReviewSlot.TopBar]?.measure(Constraints.fixed(sideW, topBarPx))
            val opening = byId[ReviewSlot.OpeningLine]?.measure(Constraints.fixed(sideW, openingPx))
            val moveCard = byId[ReviewSlot.MoveCard]?.measure(Constraints.fixed(sideW, moveCardLandPx))
            val evalGraph = byId[ReviewSlot.MiniEvalGraph]?.measure(Constraints.fixed(sideW, evalGraphPx))
            val flexBelow = byId[ReviewSlot.FlexBelow]?.measure(Constraints.fixed(sideW, flexSideH))
            val bottomNav = byId[ReviewSlot.BottomNav]?.measure(Constraints.fixed(sideW, bottomNavPx))

            layout(maxW, maxH) {
                opponent?.placeRelative(0, boardColTop)
                board?.placeRelative(0, boardTop)
                evalBar?.placeRelative(boardSide + evalGapPx, boardTop)
                player?.placeRelative(0, boardTop + boardSide)

                var sy = 0
                topBar?.placeRelative(sideLeft, sy)
                sy += topBarPx
                opening?.placeRelative(sideLeft, sy)
                sy += openingPx
                moveCard?.placeRelative(sideLeft, sy)
                sy += moveCardLandPx
                evalGraph?.placeRelative(sideLeft, sy)
                sy += evalGraphPx
                flexBelow?.placeRelative(sideLeft, sy)
                bottomNav?.placeRelative(sideLeft, (maxH - bottomNavPx).coerceAtLeast(0))
            }
        }
    }
}
