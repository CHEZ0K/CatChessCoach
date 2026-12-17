package ru.chezok.catchess

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import com.github.bhlangonijr.chesslib.Square
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

fun parseHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex.trim())) }.getOrDefault(fallback)

@DrawableRes
fun pieceDrawableRes(piece: Piece): Int = when (piece) {
    Piece.WHITE_PAWN -> R.drawable.piece_wp
    Piece.WHITE_ROOK -> R.drawable.piece_wr
    Piece.WHITE_KNIGHT -> R.drawable.piece_wn
    Piece.WHITE_BISHOP -> R.drawable.piece_wb
    Piece.WHITE_QUEEN -> R.drawable.piece_wq
    Piece.WHITE_KING -> R.drawable.piece_wk
    Piece.BLACK_PAWN -> R.drawable.piece_bp
    Piece.BLACK_ROOK -> R.drawable.piece_br
    Piece.BLACK_KNIGHT -> R.drawable.piece_bn
    Piece.BLACK_BISHOP -> R.drawable.piece_bb
    Piece.BLACK_QUEEN -> R.drawable.piece_bq
    Piece.BLACK_KING -> R.drawable.piece_bk
    else -> 0
}

fun boardColorsForTheme(theme: String): Pair<Color, Color> = when (theme) {
    "CLASSIC" -> Color(0xFFEEEED2) to Color(0xFF769656)
    "WOOD" -> Color(0xFFF0D9B5) to Color(0xFFB58863)
    "DARK" -> Color(0xFF566070) to Color(0xFF333A46)
    else -> Color(0x9EA2ABB8) to Color(0xB83C424C) // GLASS
}

@Composable
fun ChessPieceGraphic(
    piece: Piece,
    skin: SkinBundle,
    modifier: Modifier = Modifier
) {
    val bmp = skin.pieces[piece]
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = piece.name,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    } else {
        val resId = pieceDrawableRes(piece)
        if (resId != 0) {
            Image(
                painter = painterResource(resId),
                contentDescription = piece.name,
                contentScale = ContentScale.Fit,
                modifier = modifier
            )
        }
    }
}

@Composable
fun MoveBadgeGraphic(
    moveClass: MoveClass,
    skin: SkinBundle,
    modifier: Modifier = Modifier
) {
    if (moveClass == MoveClass.NONE) return
    val bmp = skin.badges[moveClass]
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = moveClass.titleRu,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    } else if (moveClass.badgeRes != 0) {
        Image(
            painter = painterResource(moveClass.badgeRes),
            contentDescription = moveClass.titleRu,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    }
}

@Composable
fun HorizontalEvalBar(
    evalCpWhite: Int,
    mateWhite: Int?,
    modifier: Modifier = Modifier
) {
    val targetFraction = (MoveAnalyzer.cpToWinPercentWhite(evalCpWhite, mateWhite) / 100.0)
        .toFloat()
        .coerceIn(0.04f, 0.96f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 360),
        label = "evalBar"
    )
    val label = MoveAnalyzer.formatEval(evalCpWhite, mateWhite)
    val whiteAdvantage = (mateWhite != null && mateWhite > 0) || (mateWhite == null && evalCpWhite >= 0)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(20.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0xFF393734))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(animatedFraction)
                .background(Color(0xFFEDEDED))
        )
        Text(
            text = label,
            color = if (whiteAdvantage) Color(0xFF1A1A1A) else Color(0xFFF2F2F2),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(if (whiteAdvantage) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 7.dp)
        )
    }
}

/**
 * ЖЁСТКО ЗАФИКСИРОВАННАЯ высота блока тренера (102.dp) и облачка (82.dp).
 * Доска под ним никогда не сдвигается ни на пиксель.
 * Нет текста "думает..." — новая фраза приходит плавным Crossfade.
 */
@Composable
fun CoachBubbleBlock(
    coach: CoachProfile,
    skin: SkinBundle,
    message: String,
    source: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(102.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(RoundedCornerShape(14.dp))
        ) {
            val customFile = coach.avatarUri?.let { File(it) }?.takeIf { it.exists() }
            when {
                customFile != null -> AsyncImage(
                    model = customFile,
                    contentDescription = coach.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                )
                coach.isDefault && skin.coachAvatar != null -> Image(
                    bitmap = skin.coachAvatar,
                    contentDescription = coach.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                else -> Image(
                    painter = painterResource(R.drawable.ic_coach_cat),
                    contentDescription = coach.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Canvas(
            modifier = Modifier
                .width(10.dp)
                .height(20.dp)
        ) {
            val path = Path().apply {
                moveTo(size.width, 0f)
                lineTo(0f, size.height * 0.52f)
                lineTo(size.width, size.height)
                close()
            }
            drawPath(path, Color.White)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(82.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Crossfade(
                targetState = message,
                animationSpec = tween(durationMillis = 220),
                label = "coachText",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 8.dp)
                    .verticalScroll(rememberScrollState())
            ) { currentText ->
                val fontSize = when {
                    currentText.length > 125 -> 12.sp
                    currentText.length > 85 -> 13.sp
                    else -> 14.sp
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = currentText,
                        color = Color(0xFF1A1C20),
                        fontSize = fontSize,
                        lineHeight = (fontSize.value + 3.5f).sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            val dotColor = when (source) {
                "API" -> Color(0xFF4CAF50)
                "CACHE" -> Color(0xFF9E9E9E)
                else -> Color(0xFF607D8B)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    }
}

@Composable
fun ChessBoardView(
    fen: String,
    flipped: Boolean,
    theme: String,
    skin: SkinBundle,
    coordLightHex: String,
    coordDarkHex: String,
    highlightHex: String,
    interactive: Boolean,
    selectedSquare: Square?,
    legalTargets: Set<Square>,
    showLegalMoves: Boolean,
    lastMoveUci: String,
    moveBadge: MoveClass,
    moveAnim: MoveAnimationState?,
    hintArrowUci: String,
    threatArrowUci: String,
    onSquareTap: (Square) -> Unit,
    onPieceDrop: (Square, Square) -> Unit,
    modifier: Modifier = Modifier
) {
    val board = remember(fen) {
        Board().apply { runCatching { loadFromFen(fen) } }
    }

    val (lightColor, darkColor) = boardColorsForTheme(theme)
    val useSkinBoard = skin.board != null && theme == "GLASS"
    val coordLightColor = remember(coordLightHex) { parseHexColor(coordLightHex, Color(0xFFB9B9B9)) }
    val coordDarkColor = remember(coordDarkHex) { parseHexColor(coordDarkHex, Color(0xFF636363)) }
    val highlightColor = remember(highlightHex) {
        parseHexColor(highlightHex, Color(0xFF6D90A6)).copy(alpha = 0.50f)
    }

    val lastFrom = remember(lastMoveUci) {
        if (lastMoveUci.length >= 4) runCatching { Square.valueOf(lastMoveUci.substring(0, 2).uppercase()) }.getOrNull() else null
    }
    val lastTo = remember(lastMoveUci) {
        if (lastMoveUci.length >= 4) runCatching { Square.valueOf(lastMoveUci.substring(2, 4).uppercase()) }.getOrNull() else null
    }
    val checkedKingSq = remember(board, fen) {
        if (board.isKingAttacked) board.getKingSquare(board.sideToMove) else null
    }

    val animProgress = remember { Animatable(1f) }
    LaunchedEffect(moveAnim?.nonce) {
        if (moveAnim != null) {
            animProgress.snapTo(0f)
            animProgress.animateTo(1f, animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))
        } else {
            animProgress.snapTo(1f)
        }
    }

    val badgeScale = remember { Animatable(1f) }
    LaunchedEffect(lastMoveUci, moveBadge) {
        if (lastMoveUci.isNotBlank() && moveBadge != MoveClass.NONE) {
            badgeScale.snapTo(0.35f)
            badgeScale.animateTo(1f, animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing))
        }
    }

    var draggingFrom by remember(fen) { mutableStateOf<Square?>(null) }
    var dragPosPx by remember(fen) { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    ) {
        val density = LocalDensity.current
        val boardPx = with(density) { maxWidth.toPx() }
        val sqPx = boardPx / 8f
        val sqDp = maxWidth / 8f

        fun offsetToSquare(offset: Offset): Square? {
            val col = (offset.x / sqPx).toInt().coerceIn(0, 7)
            val row = (offset.y / sqPx).toInt().coerceIn(0, 7)
            val file = if (flipped) 7 - col else col
            val rank = if (flipped) row else 7 - row
            return runCatching { Square.valueOf("${'A' + file}${rank + 1}") }.getOrNull()
        }

        fun squareCenter(sq: Square): Offset {
            val file = sq.file.ordinal
            val rank = sq.rank.ordinal
            val col = if (flipped) 7 - file else file
            val row = if (flipped) rank else 7 - rank
            return Offset((col + 0.5f) * sqPx, (row + 0.5f) * sqPx)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(flipped, interactive, fen) {
                    if (!interactive) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startSq = offsetToSquare(down.position)
                        var dragged = false
                        val startPos = down.position

                        if (startSq != null && board.getPiece(startSq) != Piece.NONE &&
                            board.getPiece(startSq).pieceSide == board.sideToMove
                        ) {
                            dragPosPx = down.position
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (!change.pressed) {
                                val endSq = offsetToSquare(change.position)
                                if (dragged && draggingFrom != null && endSq != null && endSq != draggingFrom) {
                                    onPieceDrop(draggingFrom!!, endSq)
                                } else if (startSq != null) {
                                    onSquareTap(startSq)
                                }
                                draggingFrom = null
                                break
                            } else {
                                val dist = (change.position - startPos).getDistance()
                                if (!dragged && dist > sqPx * 0.22f && startSq != null &&
                                    board.getPiece(startSq) != Piece.NONE &&
                                    board.getPiece(startSq).pieceSide == board.sideToMove
                                ) {
                                    dragged = true
                                    draggingFrom = startSq
                                    onSquareTap(startSq)
                                }
                                if (dragged) {
                                    dragPosPx = change.position
                                    change.consume()
                                }
                            }
                        }
                    }
                }
        ) {
            // Оригинальная текстура доски Chess.com (если скопирована в skin/board.png)
            if (useSkinBoard && skin.board != null) {
                Image(
                    bitmap = skin.board,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )
            }

            val isSliding = moveAnim != null && animProgress.value < 0.99f

            for (row in 0..7) {
                for (col in 0..7) {
                    val file = if (flipped) 7 - col else col
                    val rank = if (flipped) row else 7 - row
                    val sq = Square.valueOf("${'A' + file}${rank + 1}")
                    val isLight = (file + rank) % 2 != 0
                    val baseBg = if (useSkinBoard) Color.Transparent else if (isLight) lightColor else darkColor
                    val piece = board.getPiece(sq)
                    val isLast = sq == lastFrom || sq == lastTo
                    val isSelected = sq == selectedSquare
                    val isCheckedKing = sq == checkedKingSq
                    val isLegal = showLegalMoves && sq in legalTargets
                    val hideForAnim = isSliding && sq == moveAnim?.to

                    Box(
                        modifier = Modifier
                            .offset(x = sqDp * col, y = sqDp * row)
                            .size(sqDp)
                            .background(baseBg)
                    ) {
                        if (isLast) {
                            Box(modifier = Modifier.fillMaxSize().background(highlightColor))
                        }
                        if (isSelected) {
                            Box(modifier = Modifier.fillMaxSize().background(Color(0x66F5D547)))
                        }
                        if (isCheckedKing) {
                            Box(modifier = Modifier.fillMaxSize().background(Color(0x88E53935)))
                        }

                        if (col == 0) {
                            Text(
                                text = "${rank + 1}",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isLight) coordDarkColor else coordLightColor,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 2.dp, top = 1.dp)
                            )
                        }
                        if (row == 7) {
                            Text(
                                text = "${'a' + file}",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isLight) coordDarkColor else coordLightColor,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 2.dp, bottom = 1.dp)
                            )
                        }

                        if (isLegal) {
                            if (piece == Piece.NONE) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(sqDp * 0.28f)
                                        .clip(CircleShape)
                                        .background(Color(0x5A0E1014))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(sqDp * 0.88f)
                                        .border(3.dp, Color(0x780E1014), CircleShape)
                                )
                            }
                        }

                        if (piece != Piece.NONE && sq != draggingFrom && !hideForAnim) {
                            ChessPieceGraphic(
                                piece = piece,
                                skin = skin,
                                modifier = Modifier.fillMaxSize().padding(1.5.dp)
                            )
                        }

                        if (sq == lastTo && moveBadge != MoveClass.NONE && !isSliding) {
                            MoveBadgeGraphic(
                                moveClass = moveBadge,
                                skin = skin,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(sqDp * 0.44f)
                                    .offset(x = 3.dp, y = (-3).dp)
                                    .scale(badgeScale.value)
                            )
                        }
                    }
                }
            }

            // Векторные стрелки поверх фигур
            Canvas(modifier = Modifier.fillMaxSize()) {
                fun drawChessArrow(uci: String, color: Color) {
                    if (uci.length < 4) return
                    val fromSq = runCatching { Square.valueOf(uci.substring(0, 2).uppercase()) }.getOrNull() ?: return
                    val toSq = runCatching { Square.valueOf(uci.substring(2, 4).uppercase()) }.getOrNull() ?: return
                    val start = squareCenter(fromSq)
                    val end = squareCenter(toSq)
                    val dx = end.x - start.x
                    val dy = end.y - start.y
                    val angle = atan2(dy, dx)
                    val headLen = sqPx * 0.36f
                    val shaftEnd = Offset(
                        end.x - cos(angle) * headLen * 0.65f,
                        end.y - sin(angle) * headLen * 0.65f
                    )
                    drawLine(
                        color = color,
                        start = start,
                        end = shaftEnd,
                        strokeWidth = sqPx * 0.16f,
                        cap = StrokeCap.Round
                    )
                    val headWidthAngle = 0.52f
                    val p1 = Offset(
                        end.x - cos(angle - headWidthAngle) * headLen,
                        end.y - sin(angle - headWidthAngle) * headLen
                    )
                    val p2 = Offset(
                        end.x - cos(angle + headWidthAngle) * headLen,
                        end.y - sin(angle + headWidthAngle) * headLen
                    )
                    val headPath = Path().apply {
                        moveTo(end.x, end.y)
                        lineTo(p1.x, p1.y)
                        lineTo(p2.x, p2.y)
                        close()
                    }
                    drawPath(headPath, color)
                }

                if (threatArrowUci.length >= 4) drawChessArrow(threatArrowUci, Color(0xCCE53935))
                if (hintArrowUci.length >= 4) drawChessArrow(hintArrowUci, Color(0xCC7FA650))
            }

            // Плавное скольжение фигуры при ходе
            if (isSliding && moveAnim != null) {
                val startC = squareCenter(moveAnim.from)
                val endC = squareCenter(moveAnim.to)
                val t = animProgress.value
                val curX = startC.x + (endC.x - startC.x) * t
                val curY = startC.y + (endC.y - startC.y) * t
                val half = (sqPx * 0.5f).roundToInt()
                ChessPieceGraphic(
                    piece = moveAnim.piece,
                    skin = skin,
                    modifier = Modifier
                        .offset { IntOffset(curX.roundToInt() - half, curY.roundToInt() - half) }
                        .size(sqDp)
                        .padding(1.5.dp)
                )
            }

            // Перетаскиваемая фигура под пальцем
            val activeDragSq = draggingFrom
            if (activeDragSq != null) {
                val dragPiece = board.getPiece(activeDragSq)
                val half = (sqPx * 0.6f).roundToInt()
                ChessPieceGraphic(
                    piece = dragPiece,
                    skin = skin,
                    modifier = Modifier
                        .offset { IntOffset(dragPosPx.x.roundToInt() - half, dragPosPx.y.roundToInt() - half) }
                        .size(sqDp * 1.2f)
                )
            }
        }
    }
}

@Composable
fun EvalHistoryGraph(
    moves: List<MoveRecord>,
    selectedIndex: Int,
    onSelectPly: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (moves.isEmpty()) return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF20232A))
            .border(1.dp, Color(0xFF343944), RoundedCornerShape(10.dp))
            .pointerInput(moves.size) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val idx = ((down.position.x / size.width) * moves.size)
                        .toInt()
                        .coerceIn(0, moves.lastIndex)
                    onSelectPly(idx)
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val midY = size.height / 2f
            drawLine(Color(0x44FFFFFF), Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.5f)
            val stepX = if (moves.size > 1) size.width / (moves.size - 1).toFloat() else size.width
            val linePath = Path()
            val fillPath = Path()

            moves.forEachIndexed { idx, rec ->
                val x = idx * stepX
                val whitePct = MoveAnalyzer.cpToWinPercentWhite(rec.evalCpAfter, rec.mateAfter).toFloat() / 100f
                val y = size.height * (1f - whitePct).coerceIn(0.04f, 0.96f)
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, midY)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo((moves.size - 1) * stepX, midY)
            fillPath.close()

            drawPath(fillPath, Color(0x44E8EDF2))
            drawPath(linePath, Color(0xFFE8EDF2), style = Stroke(width = 2.5f))

            if (selectedIndex in moves.indices) {
                val selX = selectedIndex * stepX
                val rec = moves[selectedIndex]
                val whitePct = MoveAnalyzer.cpToWinPercentWhite(rec.evalCpAfter, rec.mateAfter).toFloat() / 100f
                val selY = size.height * (1f - whitePct).coerceIn(0.04f, 0.96f)
                drawLine(Color(0xFF81B64C), Offset(selX, 0f), Offset(selX, size.height), strokeWidth = 2f)
                drawCircle(Color(0xFF81B64C), radius = 6f, center = Offset(selX, selY))
            }
        }
    }
}
