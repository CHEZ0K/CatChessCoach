package ru.chezok.catchess

import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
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
    else -> Color(0xBD9AA4B0) to Color(0xBF434952) // GLASS (как на скриншоте)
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
            .height(22.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFF3D3B38))
            .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(4.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(animatedFraction)
                .background(Color(0xFFF2F2F2))
        )
        Text(
            text = label,
            color = if (whiteAdvantage) Color(0xFF1A1A1A) else Color(0xFFF2F2F2),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(if (whiteAdvantage) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 8.dp)
        )
    }
}

@Composable
fun CoachBubbleBlock(
    coach: CoachProfile,
    message: String,
    isThinking: Boolean,
    source: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Аватар тренера (по умолчанию векторный котик)
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(RoundedCornerShape(14.dp))
        ) {
            val customFile = coach.avatarUri?.let { File(it) }?.takeIf { it.exists() }
            if (customFile != null) {
                AsyncImage(
                    model = customFile,
                    contentDescription = coach.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(14.dp))
                )
            } else {
                Image(
                    painter = painterResource(R.drawable.ic_coach_cat),
                    contentDescription = coach.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Хвостик облачка
        Canvas(
            modifier = Modifier
                .width(12.dp)
                .height(22.dp)
        ) {
            val path = Path().apply {
                moveTo(size.width, 0f)
                lineTo(0f, size.height * 0.52f)
                lineTo(size.width, size.height)
                close()
            }
            drawPath(path, Color.White)
        }

        // Белое облачко реплики
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            val displayText = if (isThinking) "${coach.name} думает..." else message
            Text(
                text = displayText,
                color = Color(0xFF1A1C20),
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontStyle = if (isThinking) FontStyle.Italic else FontStyle.Normal,
                fontWeight = FontWeight.Medium
            )
            // Маленькая точка статуса источника (зелёная API / серая CACHE)
            val dotColor = when (source) {
                "API" -> Color(0xFF4CAF50)
                "CACHE" -> Color(0xFF9E9E9E)
                else -> Color(0xFF607D8B)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(7.dp)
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
    interactive: Boolean,
    selectedSquare: Square?,
    legalTargets: Set<Square>,
    showLegalMoves: Boolean,
    lastMoveUci: String,
    moveBadge: MoveClass,
    hintArrowUci: String,
    threatArrowUci: String,
    onSquareTap: (Square) -> Unit,
    onPieceDrop: (Square, Square) -> Unit,
    modifier: Modifier = Modifier
) {
    val board = remember(fen) {
        Board().apply {
            try {
                loadFromFen(fen)
            } catch (_: Exception) {
            }
        }
    }

    val (lightColor, darkColor) = boardColorsForTheme(theme)
    val lastFrom = remember(lastMoveUci) {
        if (lastMoveUci.length >= 4) runCatching { Square.valueOf(lastMoveUci.substring(0, 2).uppercase()) }.getOrNull() else null
    }
    val lastTo = remember(lastMoveUci) {
        if (lastMoveUci.length >= 4) runCatching { Square.valueOf(lastMoveUci.substring(2, 4).uppercase()) }.getOrNull() else null
    }
    val checkedKingSq = remember(board, fen) {
        if (board.isKingAttacked) board.getKingSquare(board.sideToMove) else null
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
            val name = "${'A' + file}${rank + 1}"
            return runCatching { Square.valueOf(name) }.getOrNull()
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

                        if (startSq != null && board.getPiece(startSq) != Piece.NONE && board.getPiece(startSq).pieceSide == board.sideToMove) {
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
            // Сетка 8x8 клеток
            for (row in 0..7) {
                for (col in 0..7) {
                    val file = if (flipped) 7 - col else col
                    val rank = if (flipped) row else 7 - row
                    val sq = Square.valueOf("${'A' + file}${rank + 1}")
                    val isLight = (file + rank) % 2 != 0
                    val baseBg = if (isLight) lightColor else darkColor
                    val piece = board.getPiece(sq)
                    val isLast = sq == lastFrom || sq == lastTo
                    val isSelected = sq == selectedSquare
                    val isCheckedKing = sq == checkedKingSq
                    val isLegal = showLegalMoves && sq in legalTargets

                    Box(
                        modifier = Modifier
                            .offset(x = sqDp * col, y = sqDp * row)
                            .size(sqDp)
                            .background(baseBg)
                    ) {
                        if (isLast) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0x55A7C957))
                            )
                        }
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0x66F5D547))
                            )
                        }
                        if (isCheckedKing) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0x88E53935))
                            )
                        }

                        // Координаты на крайних клетках
                        if (col == 0) {
                            Text(
                                text = "${rank + 1}",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isLight) Color(0xCC2C323B) else Color(0xCCDCE2EA),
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
                                color = if (isLight) Color(0xCC2C323B) else Color(0xCCDCE2EA),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 2.dp, bottom = 1.dp)
                            )
                        }

                        // Индикатор легального хода
                        if (isLegal) {
                            if (piece == Piece.NONE) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(sqDp * 0.30f)
                                        .clip(CircleShape)
                                        .background(Color(0x6614161A))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(sqDp * 0.88f)
                                        .border(3.dp, Color(0x8814161A), CircleShape)
                                )
                            }
                        }

                        // Фигура (скрываем на исходной клетке, если она сейчас перетаскивается)
                        if (piece != Piece.NONE && sq != draggingFrom) {
                            val resId = pieceDrawableRes(piece)
                            if (resId != 0) {
                                Image(
                                    painter = painterResource(resId),
                                    contentDescription = piece.name,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(2.dp)
                                )
                            }
                        }

                        // Векторный значок оценки хода в правом верхнем углу клетки назначения
                        if (sq == lastTo && moveBadge != MoveClass.NONE && moveBadge.badgeRes != 0) {
                            Image(
                                painter = painterResource(moveBadge.badgeRes),
                                contentDescription = moveBadge.titleRu,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(sqDp * 0.44f)
                                    .offset(x = 3.dp, y = (-3).dp)
                            )
                        }
                    }
                }
            }

            // Векторные стрелки поверх фигур (зелёная — подсказка/лучший ход, красная — угроза)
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

                if (threatArrowUci.length >= 4) {
                    drawChessArrow(threatArrowUci, Color(0xCCE53935))
                }
                if (hintArrowUci.length >= 4) {
                    drawChessArrow(hintArrowUci, Color(0xCC68B647))
                }
            }

            // Перетаскиваемая фигура под пальцем
            val activeDragSq = draggingFrom
            if (activeDragSq != null) {
                val dragPiece = board.getPiece(activeDragSq)
                val resId = pieceDrawableRes(dragPiece)
                if (resId != 0) {
                    val half = (sqPx * 0.6f).roundToInt()
                    Image(
                        painter = painterResource(resId),
                        contentDescription = null,
                        modifier = Modifier
                            .offset { IntOffset(dragPosPx.x.roundToInt() - half, dragPosPx.y.roundToInt() - half) }
                            .size(sqDp * 1.2f)
                    )
                }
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
            drawLine(
                color = Color(0x44FFFFFF),
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1.5f
            )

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
                drawLine(
                    color = Color(0xFF81B64C),
                    start = Offset(selX, 0f),
                    end = Offset(selX, size.height),
                    strokeWidth = 2f
                )
                drawCircle(
                    color = Color(0xFF81B64C),
                    radius = 6f,
                    center = Offset(selX, selY)
                )
            }
        }
    }
}
