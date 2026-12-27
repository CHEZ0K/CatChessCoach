package ru.chezok.catchess.core.designsystem.board

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.chess.Square
import ru.chezok.catchess.core.designsystem.icons.drawClassificationBadge
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.skins.BuiltInSkins
import ru.chezok.catchess.core.skins.PieceCode
import ru.chezok.catchess.core.skins.PieceRendererCache
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MOVE_ANIMATION_MS = 140
private const val PROMOTION_ANIMATION_MS = 150
private const val DRAG_FINGER_OFFSET_RATIO = -0.60f
private const val DRAG_LIFT_SCALE = 1.18f

private data class DragState(
    val fromSquare: Int,
    val pieceCode: PieceCode,
    val visualCenter: Offset,
    val hoverSquare: Int?,
)

/**
 * 12-layer interactive chess board rendered on Jetpack Compose [Canvas].
 *
 * Layer stack:
 * 1. Base board background / optional full-board texture.
 * 2. 8x8 light/dark squares (or optional tile textures).
 * 3. Subtle board border frame.
 * 4. Coordinates (`a-h`, `1-8`) inside edge square corners.
 * 5. Last-move highlight (supports distinct light/dark colors).
 * 6. Premove highlight.
 * 7. Selected square and custom [SquareHighlight] overlays.
 * 8. Check highlight (radial gradient under king).
 * 9. Legal move indicators (dot for quiet moves, ring for captures).
 * 10. Pieces from [PieceRendererCache] (`ImageBitmap`) with smooth 140ms move interpolation.
 * 11. Vector arrows (`BEST_MOVE`, `THREAT`, `PV_SECONDARY` scaled by weight, `USER`).
 * 12. Corner `ClassificationBadge` clamped inside board bounds.
 *
 * Drag-and-drop offsets the lifted piece upward by `-0.60f * squareSize` above the finger
 * and works alongside tap-to-move. [PromotionOverlay] renders strictly inside the board box
 * with zero layout shift.
 */
@Composable
fun ChessBoardCanvas(
    state: BoardUiState,
    pieceRendererCache: PieceRendererCache?,
    modifier: Modifier = Modifier,
    boardTheme: ru.chezok.catchess.core.skins.BoardTheme = BuiltInSkins.forestClassic,
    fullBoardTexture: ImageBitmap? = null,
    lightTileTexture: ImageBitmap? = null,
    darkTileTexture: ImageBitmap? = null,
    reducedMotion: Boolean = !isSystemAnimatorEnabled(),
    onSquareTap: (square: Int) -> Unit = {},
    onMoveAttempt: (fromSquare: Int, toSquare: Int) -> Unit = { _, _ -> },
    onSelectPromotion: (pieceType: PieceType) -> Unit = {},
    onCancelPromotion: () -> Unit = {},
    boardContentDescription: String = "Шахматная доска",
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val cacheVersion = pieceRendererCache?.cacheVersion?.collectAsState()?.value ?: 0

    // Piece move animation (140ms)
    val moveAnimProgress = remember { Animatable(1f) }
    var activeAnim by remember { mutableStateOf<MoveAnimationSpec?>(null) }

    LaunchedEffect(state.lastMoveAnimation?.token, reducedMotion) {
        val spec = state.lastMoveAnimation
        if (spec == null || spec.fromSquare == spec.toSquare || reducedMotion) {
            activeAnim = null
            moveAnimProgress.snapTo(1f)
        } else {
            activeAnim = spec
            moveAnimProgress.snapTo(0f)
            moveAnimProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = MOVE_ANIMATION_MS,
                    easing = FastOutSlowInEasing,
                ),
            )
            activeAnim = null
        }
    }

    // Badge pop-in scale (clamped inside board bounds; never changes layout)
    val badgeAnim = remember { Animatable(1f) }
    LaunchedEffect(state.badge?.square, state.badge?.classification, reducedMotion) {
        if (state.badge == null || reducedMotion) {
            badgeAnim.snapTo(1f)
        } else {
            badgeAnim.snapTo(0.6f)
            badgeAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 160,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }

    var dragState by remember { mutableStateOf<DragState?>(null) }

    // Pre-resolve theme colors once per theme change
    val lightSquareColor = remember(boardTheme) { Color(boardTheme.lightSquareArgb) }
    val darkSquareColor = remember(boardTheme) { Color(boardTheme.darkSquareArgb) }
    val lastMoveLightColor = remember(boardTheme) {
        Color(boardTheme.highlightLastMoveLightArgb ?: boardTheme.highlightLastMoveArgb)
    }
    val lastMoveDarkColor = remember(boardTheme) {
        Color(boardTheme.highlightLastMoveDarkArgb ?: boardTheme.highlightLastMoveArgb)
    }
    val selectedColor = remember(boardTheme) { Color(boardTheme.highlightSelectedArgb) }
    val premoveColor = remember(boardTheme) { Color(boardTheme.highlightPremoveArgb) }
    val checkCenterColor = remember(boardTheme) { Color(boardTheme.highlightCheckArgb) }
    val coordLightColor = remember(boardTheme) { Color(boardTheme.coordinateLightArgb) }
    val coordDarkColor = remember(boardTheme) { Color(boardTheme.coordinateDarkArgb) }
    val moveDotColor = remember(boardTheme) { Color(boardTheme.moveDotArgb) }
    val captureRingColor = remember(boardTheme) { Color(boardTheme.captureRingArgb) }
    val borderColor = remember(boardTheme) { Color(boardTheme.boardBorderArgb) }
    val arrowBestColor = remember(boardTheme) { Color(boardTheme.arrowBestArgb) }
    val arrowThreatColor = remember(boardTheme) { Color(boardTheme.arrowThreatArgb) }
    val arrowUserColor = remember(boardTheme) { Color(boardTheme.arrowUserArgb) }

    val promotionAlpha by animateFloatAsState(
        targetValue = if (state.promotion != null) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else PROMOTION_ANIMATION_MS,
            easing = FastOutSlowInEasing,
        ),
        label = "promotionAlpha",
    )

    BoxWithConstraints(
        modifier = modifier
            .aspectRatio(1f)
            .semantics { contentDescription = boardContentDescription },
    ) {
        val boardSidePx = remember(constraints.maxWidth, constraints.maxHeight) {
            minOf(constraints.maxWidth, constraints.maxHeight)
        }
        val squareSizePx = boardSidePx / 8f

        val gestureModifier = if (state.interactionEnabled && state.promotion == null) {
            Modifier.pointerInput(
                state.isFlipped,
                state.pieces,
                state.selectedSquare,
                state.legalTargets,
                boardSidePx,
            ) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                    val startPos = down.position
                    val sqSize = size.width / 8f
                    if (sqSize <= 0f) return@awaitEachGesture

                    val fromSquare = offsetToSquare(startPos, sqSize, state.isFlipped)
                    val fromPiece = if (fromSquare != null) state.pieceAt(fromSquare) else null

                    var isDragging = false
                    var totalDrag = 0f
                    var lastPos = startPos

                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        val currentPos = change.position
                        lastPos = currentPos

                        if (!change.pressed) {
                            change.consume()
                            break
                        }

                        val delta = change.positionChange()
                        totalDrag += hypot(delta.x, delta.y)

                        if (!isDragging && totalDrag > touchSlop && fromSquare != null && fromPiece != null) {
                            isDragging = true
                        }

                        if (isDragging && fromSquare != null && fromPiece != null) {
                            change.consume()
                            val liftedCenter = Offset(
                                x = currentPos.x,
                                y = currentPos.y + DRAG_FINGER_OFFSET_RATIO * sqSize,
                            )
                            val hover = offsetToSquare(liftedCenter, sqSize, state.isFlipped)
                            dragState = DragState(
                                fromSquare = fromSquare,
                                pieceCode = fromPiece,
                                visualCenter = liftedCenter,
                                hoverSquare = hover,
                            )
                        }
                    }

                    if (isDragging && fromSquare != null) {
                        val liftedEnd = Offset(
                            x = lastPos.x,
                            y = lastPos.y + DRAG_FINGER_OFFSET_RATIO * sqSize,
                        )
                        val dropSquare = offsetToSquare(liftedEnd, sqSize, state.isFlipped)
                        dragState = null
                        if (dropSquare != null && dropSquare != fromSquare) {
                            onMoveAttempt(fromSquare, dropSquare)
                        } else if (dropSquare == fromSquare) {
                            onSquareTap(fromSquare)
                        }
                    } else if (fromSquare != null) {
                        onSquareTap(fromSquare)
                    }
                }
            }
        } else {
            Modifier
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .then(gestureModifier),
        ) {
            // Read cacheVersion inside DrawScope so newly rendered bitmaps trigger redraw immediately.
            @Suppress("UNUSED_EXPRESSION")
            cacheVersion
            val sqSize = size.width / 8f
            val sqInt = sqSize.roundToInt().coerceAtLeast(1)

            // Layer 1 & 2: Full-board texture OR 8x8 colored/textured squares
            if (fullBoardTexture != null) {
                drawImage(
                    image = fullBoardTexture,
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
            } else {
                for (row in 0 until 8) {
                    for (col in 0 until 8) {
                        val square = visualToSquare(col, row, state.isFlipped)
                        val isLight = Square.isLight(square)
                        val x0 = (col * sqSize).roundToInt()
                        val y0 = (row * sqSize).roundToInt()
                        val x1 = ((col + 1) * sqSize).roundToInt()
                        val y1 = ((row + 1) * sqSize).roundToInt()
                        val tile = if (isLight) lightTileTexture else darkTileTexture
                        if (tile != null) {
                            drawImage(
                                image = tile,
                                dstOffset = IntOffset(x0, y0),
                                dstSize = IntSize(x1 - x0, y1 - y0),
                                filterQuality = FilterQuality.Medium,
                            )
                        } else {
                            drawRect(
                                color = if (isLight) lightSquareColor else darkSquareColor,
                                topLeft = Offset(x0.toFloat(), y0.toFloat()),
                                size = Size((x1 - x0).toFloat(), (y1 - y0).toFloat()),
                            )
                        }
                    }
                }
            }

            // Layer 3: Subtle board border hairline
            drawRect(
                color = borderColor,
                style = Stroke(width = 1.dp.toPx()),
            )

            // Layer 5: Last-move highlight
            val lastFrom = state.lastMoveFrom
            val lastTo = state.lastMoveTo
            if (lastFrom != null && Square.isValid(lastFrom)) {
                val c = if (Square.isLight(lastFrom)) lastMoveLightColor else lastMoveDarkColor
                drawSquareRect(lastFrom, sqSize, state.isFlipped, c)
            }
            if (lastTo != null && Square.isValid(lastTo)) {
                val c = if (Square.isLight(lastTo)) lastMoveLightColor else lastMoveDarkColor
                drawSquareRect(lastTo, sqSize, state.isFlipped, c)
            }

            // Layer 6: Premove highlight
            state.premoveFrom?.takeIf { Square.isValid(it) }?.let {
                drawSquareRect(it, sqSize, state.isFlipped, premoveColor)
            }
            state.premoveTo?.takeIf { Square.isValid(it) }?.let {
                drawSquareRect(it, sqSize, state.isFlipped, premoveColor)
            }

            // Layer 7: Selected square & custom highlights
            state.selectedSquare?.takeIf { Square.isValid(it) }?.let {
                drawSquareRect(it, sqSize, state.isFlipped, selectedColor)
            }
            for (hl in state.highlights) {
                if (!Square.isValid(hl.square)) continue
                val color = hl.colorOverride ?: when (hl.kind) {
                    SquareHighlightKind.LAST_MOVE ->
                        if (Square.isLight(hl.square)) lastMoveLightColor else lastMoveDarkColor
                    SquareHighlightKind.SELECTED -> selectedColor
                    SquareHighlightKind.PREMOVE -> premoveColor
                    SquareHighlightKind.CHECK -> checkCenterColor
                    SquareHighlightKind.USER_ACCENT -> CatChessPalette.ArrowUserOrange.copy(alpha = 0.45f)
                }
                if (hl.kind == SquareHighlightKind.CHECK) {
                    drawCheckGradient(hl.square, sqSize, state.isFlipped, color)
                } else {
                    drawSquareRect(hl.square, sqSize, state.isFlipped, color)
                }
            }

            // Layer 8: Check radial gradient under king
            state.checkSquare?.takeIf { Square.isValid(it) }?.let {
                drawCheckGradient(it, sqSize, state.isFlipped, checkCenterColor)
            }

            // Drag hover square feedback ring
            dragState?.hoverSquare?.let { hoverSq ->
                val topLeft = squareTopLeft(hoverSq, sqSize, state.isFlipped)
                drawRect(
                    color = Color.White.copy(alpha = 0.38f),
                    topLeft = topLeft + Offset(1.5f, 1.5f),
                    size = Size(sqSize - 3f, sqSize - 3f),
                    style = Stroke(width = (sqSize * 0.055f).coerceAtLeast(2f)),
                )
            }

            // Layer 4: Coordinates inside edge square corners
            if (state.showCoordinates && sqSize >= 18f) {
                drawCoordinates(
                    sqSize = sqSize,
                    isFlipped = state.isFlipped,
                    coordLightColor = coordLightColor,
                    coordDarkColor = coordDarkColor,
                    textMeasurer = textMeasurer,
                )
            }

            // Layer 9: Legal move indicators (dot for quiet moves, ring for captures)
            for (target in state.legalTargets) {
                if (!Square.isValid(target)) continue
                val center = squareCenter(target, sqSize, state.isFlipped)
                val isCapture = target in state.legalCaptureTargets || state.pieceAt(target) != null
                if (isCapture) {
                    val strokeW = (sqSize * 0.088f).coerceAtLeast(2.5f)
                    drawCircle(
                        color = captureRingColor,
                        radius = (sqSize * 0.45f) - strokeW / 2f,
                        center = center,
                        style = Stroke(width = strokeW),
                    )
                } else {
                    drawCircle(
                        color = moveDotColor,
                        radius = sqSize * 0.165f,
                        center = center,
                    )
                }
            }

            // Layer 10: Pieces from PieceRendererCache with 140ms interpolation
            val anim = activeAnim
            val currentDrag = dragState
            val animProgress = moveAnimProgress.value

            for (sq in 0 until Square.COUNT) {
                val piece = state.pieces[sq] ?: continue
                // Skip piece being dragged (drawn elevated below)
                if (currentDrag != null && currentDrag.fromSquare == sq) {
                    // Ghost piece left at origin at low alpha
                    pieceRendererCache?.getPiece(piece, sqInt)?.let { img ->
                        drawPieceAt(
                            bitmap = img,
                            topLeft = squareTopLeft(sq, sqSize, state.isFlipped),
                            sqSize = sqSize,
                            alpha = 0.28f,
                        )
                    }
                    continue
                }
                // Skip destination piece while move animation interpolates it
                if (anim != null && anim.toSquare == sq && animProgress < 1f) {
                    continue
                }

                val bitmap = pieceRendererCache?.getPiece(piece, sqInt) ?: continue
                drawPieceAt(
                    bitmap = bitmap,
                    topLeft = squareTopLeft(sq, sqSize, state.isFlipped),
                    sqSize = sqSize,
                )
            }

            // Draw animated moving piece on top of static pieces
            if (anim != null && animProgress < 1f) {
                val startTL = squareTopLeft(anim.fromSquare, sqSize, state.isFlipped)
                val endTL = squareTopLeft(anim.toSquare, sqSize, state.isFlipped)
                val currentTL = Offset(
                    x = startTL.x + (endTL.x - startTL.x) * animProgress,
                    y = startTL.y + (endTL.y - startTL.y) * animProgress,
                )
                pieceRendererCache?.getPiece(anim.pieceCode, sqInt)?.let { img ->
                    drawPieceAt(bitmap = img, topLeft = currentTL, sqSize = sqSize)
                }
            }

            // Layer 11: Vector arrows
            for (arrow in state.arrows) {
                if (!Square.isValid(arrow.fromSquare) || !Square.isValid(arrow.toSquare)) continue
                if (arrow.fromSquare == arrow.toSquare) continue

                val resolvedColor = arrow.colorOverride ?: when (arrow.kind) {
                    ArrowKind.BEST_MOVE -> arrowBestColor
                    ArrowKind.THREAT -> arrowThreatColor
                    ArrowKind.PV_SECONDARY -> CatChessPalette.ArrowPv2.copy(
                        alpha = (0.30f + 0.45f * arrow.weight.coerceIn(0f, 1f)),
                    )
                    ArrowKind.USER -> arrowUserColor
                }
                drawBoardArrow(
                    fromSq = arrow.fromSquare,
                    toSq = arrow.toSquare,
                    sqSize = sqSize,
                    isFlipped = state.isFlipped,
                    color = resolvedColor,
                    isSecondary = arrow.kind == ArrowKind.PV_SECONDARY,
                )
            }

            // Layer 12: Corner ClassificationBadge clamped strictly inside board bounds
            state.badge?.takeIf { Square.isValid(it.square) }?.let { badge ->
                val sqTL = squareTopLeft(badge.square, sqSize, state.isFlipped)
                val badgeRadius = (sqSize * 0.21f).coerceAtLeast(with(density) { 8.dp.toPx() })
                val rawCx = sqTL.x + sqSize - badgeRadius * 0.55f
                val rawCy = sqTL.y + badgeRadius * 0.55f
                val pad = badgeRadius + with(density) { 1.5.dp.toPx() }
                val cx = rawCx.coerceIn(pad, size.width - pad)
                val cy = rawCy.coerceIn(pad, size.height - pad)
                drawClassificationBadge(
                    classification = badge.classification,
                    center = Offset(cx, cy),
                    radius = badgeRadius,
                    outlineWidthPx = with(density) { 1.5.dp.toPx() },
                    scale = badgeAnim.value,
                )
            }

            // Lifted dragged piece rendered above arrows & badges (-0.60f * squareSize above finger)
            if (currentDrag != null) {
                pieceRendererCache?.getPiece(currentDrag.pieceCode, sqInt)?.let { img ->
                    val drawSize = sqSize * DRAG_LIFT_SCALE
                    val topLeft = Offset(
                        x = currentDrag.visualCenter.x - drawSize / 2f,
                        y = currentDrag.visualCenter.y - drawSize / 2f,
                    )
                    // Subtle soft drop shadow beneath lifted piece
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.28f),
                        radius = drawSize * 0.34f,
                        center = Offset(currentDrag.visualCenter.x, currentDrag.visualCenter.y + drawSize * 0.08f),
                    )
                    drawImage(
                        image = img,
                        dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
                        dstSize = IntSize(drawSize.roundToInt(), drawSize.roundToInt()),
                        filterQuality = FilterQuality.High,
                    )
                }
            }
        }

        // Embedded PromotionOverlay strictly inside BoardSlot bounds (Zero-Jump invariant!)
        val promotion = state.promotion
        if (promotion != null && promotionAlpha > 0f) {
            PromotionOverlay(
                promotion = promotion,
                isFlipped = state.isFlipped,
                squareSizePx = squareSizePx,
                alpha = promotionAlpha,
                pieceRendererCache = pieceRendererCache,
                onSelect = onSelectPromotion,
                onCancel = onCancelPromotion,
            )
        }
    }
}

@Composable
private fun PromotionOverlay(
    promotion: PromotionState,
    isFlipped: Boolean,
    squareSizePx: Float,
    alpha: Float,
    pieceRendererCache: PieceRendererCache?,
    onSelect: (PieceType) -> Unit,
    onCancel: () -> Unit,
) {
    val density = LocalDensity.current
    val col = if (isFlipped) 7 - promotion.file else promotion.file
    val startsAtTop = promotion.isWhite != isFlipped
    val topRow = if (startsAtTop) 0 else 4
    val sqDp = with(density) { squareSizePx.toDp() }
    val sqInt = squareSizePx.roundToInt().coerceAtLeast(1)

    val orderedPieces = remember(promotion.isWhite, startsAtTop) {
        val base = if (promotion.isWhite) {
            listOf(PieceCode.WQ, PieceCode.WR, PieceCode.WB, PieceCode.WN)
        } else {
            listOf(PieceCode.BQ, PieceCode.BR, PieceCode.BB, PieceCode.BN)
        }
        if (startsAtTop) base else base.reversed()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha }
            .background(CatChessPalette.Scrim)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onCancel,
            ),
    ) {
        Column(
            modifier = Modifier
                .offset {
                    IntOffset(
                        x = (col * squareSizePx).roundToInt(),
                        y = (topRow * squareSizePx).roundToInt(),
                    )
                }
                .size(width = sqDp, height = sqDp * 4)
                .graphicsLayer {
                    val scale = 0.90f + 0.10f * alpha
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(8.dp))
                .background(CatChessPalette.BgElevated)
                .border(1.dp, CatChessPalette.BorderStrong, RoundedCornerShape(8.dp)),
        ) {
            for (pieceCode in orderedPieces) {
                Box(
                    modifier = Modifier
                        .size(sqDp)
                        .clickable { onSelect(pieceCode.toPieceType()) },
                    contentAlignment = Alignment.Center,
                ) {
                    val bitmap = remember(pieceCode, sqInt, pieceRendererCache) {
                        pieceRendererCache?.getPiece(pieceCode, sqInt)
                    }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        if (bitmap != null) {
                            val pad = size.width * 0.06f
                            drawImage(
                                image = bitmap,
                                dstOffset = IntOffset(pad.roundToInt(), pad.roundToInt()),
                                dstSize = IntSize(
                                    (size.width - pad * 2f).roundToInt(),
                                    (size.height - pad * 2f).roundToInt(),
                                ),
                                filterQuality = FilterQuality.High,
                            )
                        } else {
                            // Minimal geometric fallback if cache isn't ready
                            drawCircle(
                                color = if (pieceCode.isWhite) CatChessPalette.TextPrimary else CatChessPalette.BgCanvas,
                                radius = size.minDimension * 0.28f,
                                center = center,
                            )
                            drawCircle(
                                color = CatChessPalette.BorderStrong,
                                radius = size.minDimension * 0.28f,
                                center = center,
                                style = Stroke(width = 2.dp.toPx()),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawSquareRect(
    square: Int,
    sqSize: Float,
    isFlipped: Boolean,
    color: Color,
) {
    val col = visualCol(square, isFlipped)
    val row = visualRow(square, isFlipped)
    val left = (col * sqSize).roundToInt().toFloat()
    val top = (row * sqSize).roundToInt().toFloat()
    val right = ((col + 1) * sqSize).roundToInt().toFloat()
    val bottom = ((row + 1) * sqSize).roundToInt().toFloat()
    drawRect(
        color = color,
        topLeft = Offset(left, top),
        size = Size(right - left, bottom - top),
    )
}

private fun DrawScope.drawCheckGradient(
    square: Int,
    sqSize: Float,
    isFlipped: Boolean,
    centerColor: Color,
) {
    val center = squareCenter(square, sqSize, isFlipped)
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(
                centerColor.copy(alpha = 0.92f),
                centerColor.copy(alpha = 0.55f),
                Color.Transparent,
            ),
            center = center,
            radius = sqSize * 0.62f,
        ),
        topLeft = squareTopLeft(square, sqSize, isFlipped),
        size = Size(sqSize, sqSize),
    )
}

private fun DrawScope.drawPieceAt(
    bitmap: ImageBitmap,
    topLeft: Offset,
    sqSize: Float,
    alpha: Float = 1f,
) {
    drawImage(
        image = bitmap,
        dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
        dstSize = IntSize(sqSize.roundToInt().coerceAtLeast(1), sqSize.roundToInt().coerceAtLeast(1)),
        alpha = alpha,
        filterQuality = FilterQuality.High,
    )
}

private fun DrawScope.drawCoordinates(
    sqSize: Float,
    isFlipped: Boolean,
    coordLightColor: Color,
    coordDarkColor: Color,
    textMeasurer: TextMeasurer,
) {
    val fontSizeSp = (sqSize / density * 0.22f).coerceIn(8.5f, 12f).sp
    val pad = (sqSize * 0.06f).coerceAtLeast(2f)

    // Ranks (1..8) on left-most visual column
    for (row in 0 until 8) {
        val square = visualToSquare(0, row, isFlipped)
        val isLight = Square.isLight(square)
        val label = ('1' + Square.rankOf(square)).toString()
        val result = textMeasurer.measure(
            text = label,
            style = TextStyle(
                color = if (isLight) coordLightColor else coordDarkColor,
                fontSize = fontSizeSp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
        drawText(
            textLayoutResult = result,
            topLeft = Offset(pad, row * sqSize + pad * 0.6f),
        )
    }

    // Files (a..h) on bottom-most visual row
    for (col in 0 until 8) {
        val square = visualToSquare(col, 7, isFlipped)
        val isLight = Square.isLight(square)
        val label = ('a' + Square.fileOf(square)).toString()
        val result = textMeasurer.measure(
            text = label,
            style = TextStyle(
                color = if (isLight) coordLightColor else coordDarkColor,
                fontSize = fontSizeSp,
                fontWeight = FontWeight.SemiBold,
            ),
        )
        drawText(
            textLayoutResult = result,
            topLeft = Offset(
                x = (col + 1) * sqSize - result.size.width - pad,
                y = size.height - result.size.height - pad * 0.4f,
            ),
        )
    }
}

private fun DrawScope.drawBoardArrow(
    fromSq: Int,
    toSq: Int,
    sqSize: Float,
    isFlipped: Boolean,
    color: Color,
    isSecondary: Boolean,
) {
    val start = squareCenter(fromSq, sqSize, isFlipped)
    val end = squareCenter(toSq, sqSize, isFlipped)

    val df = abs(Square.fileOf(toSq) - Square.fileOf(fromSq))
    val dr = abs(Square.rankOf(toSq) - Square.rankOf(fromSq))
    val isKnightMove = (df == 1 && dr == 2) || (df == 2 && dr == 1)

    val shaftWidth = if (isSecondary) sqSize * 0.12f else sqSize * 0.17f
    val headLength = if (isSecondary) sqSize * 0.30f else sqSize * 0.36f
    val headHalfWidth = if (isSecondary) sqSize * 0.19f else sqSize * 0.24f

    if (isKnightMove) {
        val elbow = if (df == 1) {
            Offset(start.x, end.y)
        } else {
            Offset(end.x, start.y)
        }
        val angle = atan2(end.y - elbow.y, end.x - elbow.x)
        val shaftEnd = Offset(
            x = end.x - cos(angle) * (headLength * 0.72f),
            y = end.y - sin(angle) * (headLength * 0.72f),
        )
        val path = Path().apply {
            moveTo(start.x, start.y)
            lineTo(elbow.x, elbow.y)
            lineTo(shaftEnd.x, shaftEnd.y)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = shaftWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawArrowHead(tip = end, angle = angle, length = headLength, halfWidth = headHalfWidth, color = color)
    } else {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dist = hypot(dx, dy)
        if (dist <= headLength * 0.5f) return
        val angle = atan2(dy, dx)
        val shaftStart = Offset(
            x = start.x + cos(angle) * (sqSize * 0.14f),
            y = start.y + sin(angle) * (sqSize * 0.14f),
        )
        val shaftEnd = Offset(
            x = end.x - cos(angle) * (headLength * 0.72f),
            y = end.y - sin(angle) * (headLength * 0.72f),
        )
        drawLine(
            color = color,
            start = shaftStart,
            end = shaftEnd,
            strokeWidth = shaftWidth,
            cap = StrokeCap.Round,
        )
        drawArrowHead(tip = end, angle = angle, length = headLength, halfWidth = headHalfWidth, color = color)
    }
}

private fun DrawScope.drawArrowHead(
    tip: Offset,
    angle: Float,
    length: Float,
    halfWidth: Float,
    color: Color,
) {
    val base = Offset(
        x = tip.x - cos(angle) * length,
        y = tip.y - sin(angle) * length,
    )
    val perpX = -sin(angle) * halfWidth
    val perpY = cos(angle) * halfWidth

    val headPath = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(base.x + perpX, base.y + perpY)
        lineTo(base.x - perpX, base.y - perpY)
        close()
    }
    drawPath(path = headPath, color = color)
}

private fun visualCol(square: Int, isFlipped: Boolean): Int {
    val file = Square.fileOf(square)
    return if (isFlipped) 7 - file else file
}

private fun visualRow(square: Int, isFlipped: Boolean): Int {
    val rank = Square.rankOf(square)
    return if (isFlipped) rank else 7 - rank
}

private fun visualToSquare(col: Int, row: Int, isFlipped: Boolean): Int {
    val file = if (isFlipped) 7 - col else col
    val rank = if (isFlipped) row else 7 - row
    return Square.indexOf(file, rank)
}

private fun squareTopLeft(square: Int, sqSize: Float, isFlipped: Boolean): Offset = Offset(
    x = visualCol(square, isFlipped) * sqSize,
    y = visualRow(square, isFlipped) * sqSize,
)

private fun squareCenter(square: Int, sqSize: Float, isFlipped: Boolean): Offset = Offset(
    x = (visualCol(square, isFlipped) + 0.5f) * sqSize,
    y = (visualRow(square, isFlipped) + 0.5f) * sqSize,
)

private fun offsetToSquare(offset: Offset, sqSize: Float, isFlipped: Boolean): Int? {
    val col = floor(offset.x / sqSize).toInt()
    val row = floor(offset.y / sqSize).toInt()
    if (col !in 0..7 || row !in 0..7) return null
    return visualToSquare(col, row, isFlipped)
}

private fun isSystemAnimatorEnabled(): Boolean = try {
    ValueAnimator.areAnimatorsEnabled()
} catch (_: Throwable) {
    true
}
