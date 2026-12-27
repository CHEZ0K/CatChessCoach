package ru.chezok.catchess.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.ImmutableList
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.ClassificationColors
import kotlin.math.roundToInt

/**
 * Single ply data point plotted by [EvalGraphCanvas].
 */
@Immutable
data class EvalGraphPoint(
    val plyIndex: Int,
    val winProbWhite: Float,
    val classification: MoveClassification? = null,
)

/**
 * Interactive vector evaluation graph displaying White/Black win probability over a game.
 *
 * Features:
 * - Smooth cubic-bezier curve connecting ply evaluations.
 * - Distinct advantage fills above (White) and below (Black) the 50% center line.
 * - Critical move markers colored via [ClassificationColors].
 * - Vertical cursor tracking [currentPly] with tap and horizontal drag scrubbing.
 */
@Composable
fun EvalGraphCanvas(
    points: ImmutableList<EvalGraphPoint>,
    currentPly: Int,
    onSelectPly: (plyIndex: Int) -> Unit,
    modifier: Modifier = Modifier,
    graphContentDescription: String = "График оценки партии",
) {
    val shape = RoundedCornerShape(8.dp)

    fun resolvePlyForX(x: Float, width: Float): Int? {
        if (points.isEmpty() || width <= 0f) return null
        if (points.size == 1) return points[0].plyIndex
        val fraction = (x / width).coerceIn(0f, 1f)
        val idx = (fraction * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
        return points[idx].plyIndex
    }

    Canvas(
        modifier = modifier
            .clip(shape)
            .background(CatChessPalette.BgRecessed)
            .border(1.dp, CatChessPalette.BorderSubtle, shape)
            .semantics { contentDescription = graphContentDescription }
            .pointerInput(points) {
                if (points.isEmpty()) return@pointerInput
                detectTapGestures { offset ->
                    resolvePlyForX(offset.x, size.width.toFloat())?.let(onSelectPly)
                }
            }
            .pointerInput(points) {
                if (points.isEmpty()) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        resolvePlyForX(offset.x, size.width.toFloat())?.let(onSelectPly)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        resolvePlyForX(change.position.x, size.width.toFloat())?.let(onSelectPly)
                    },
                )
            }
            .fillMaxSize(),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val padY = 4.dp.toPx()
        val usableH = (h - padY * 2f).coerceAtLeast(1f)
        val midY = padY + usableH * 0.5f

        // Dashed equality midline
        drawLine(
            color = CatChessPalette.EvalGraphCenterLine.copy(alpha = 0.7f),
            start = Offset(0f, midY),
            end = Offset(w, midY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
        )

        if (points.isEmpty()) return@Canvas

        val coords = ArrayList<Offset>(points.size)
        val stepX = if (points.size > 1) w / (points.size - 1).toFloat() else 0f
        for (i in points.indices) {
            val x = if (points.size > 1) i * stepX else w / 2f
            val y = padY + usableH * (1f - points[i].winProbWhite.coerceIn(0f, 1f))
            coords.add(Offset(x, y))
        }

        // Smooth cubic-bezier curve path
        val linePath = Path().apply {
            moveTo(coords[0].x, coords[0].y)
            for (i in 1 until coords.size) {
                val prev = coords[i - 1]
                val curr = coords[i]
                val ctrlX = (prev.x + curr.x) * 0.5f
                cubicTo(ctrlX, prev.y, ctrlX, curr.y, curr.x, curr.y)
            }
        }

        // Closed fill path relative to midY
        val fillPath = Path().apply {
            addPath(linePath)
            lineTo(coords.last().x, midY)
            lineTo(coords.first().x, midY)
            close()
        }

        // White advantage fill (above midline)
        clipRect(left = 0f, top = 0f, right = w, bottom = midY) {
            drawPath(
                path = fillPath,
                color = CatChessPalette.EvalGraphWhiteFill,
            )
        }

        // Black advantage fill (below midline)
        clipRect(left = 0f, top = midY, right = w, bottom = h) {
            drawPath(
                path = fillPath,
                color = CatChessPalette.EvalGraphBlackFill,
            )
        }

        // Crisp evaluation curve stroke
        drawPath(
            path = linePath,
            color = CatChessPalette.TextPrimary.copy(alpha = 0.85f),
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Critical move markers colored via ClassificationColors
        val markerRadius = 3.2.dp.toPx()
        val markerOutline = 1.dp.toPx()
        for (i in points.indices) {
            val classification = points[i].classification ?: continue
            if (!ClassificationColors.isGraphCritical(classification)) continue
            val pt = coords[i]
            val badgeColor = ClassificationColors.badgeColorOf(classification)
            drawCircle(
                color = badgeColor,
                radius = markerRadius,
                center = pt,
            )
            drawCircle(
                color = CatChessPalette.BgCanvas,
                radius = markerRadius,
                center = pt,
                style = Stroke(width = markerOutline),
            )
        }

        // Vertical cursor for currentPly
        val currentIdx = points.indexOfFirst { it.plyIndex == currentPly }
        if (currentIdx >= 0) {
            val cursorPt = coords[currentIdx]
            drawLine(
                color = CatChessPalette.AccentPrimary,
                start = Offset(cursorPt.x, 0f),
                end = Offset(cursorPt.x, h),
                strokeWidth = 1.5.dp.toPx(),
            )
            drawCircle(
                color = CatChessPalette.AccentPrimary,
                radius = 4.2.dp.toPx(),
                center = cursorPt,
            )
            drawCircle(
                color = CatChessPalette.BgCanvas,
                radius = 4.2.dp.toPx(),
                center = cursorPt,
                style = Stroke(width = 1.2.dp.toPx()),
            )
        }
    }
}
