package ru.chezok.catchess.core.designsystem.icons

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.designsystem.theme.ClassificationColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Canvas circular classification badge supporting all 10 [MoveClassification] categories.
 * Renders crisp vector glyphs with a contrasting #121210 outer stroke (1.5dp default).
 */
@Composable
fun ClassificationBadge(
    classification: MoveClassification,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    outlineWidth: Dp = 1.5.dp,
    contentDescription: String? = ClassificationColors.labelOf(classification),
) {
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    Canvas(modifier = semanticsModifier.size(size)) {
        val radius = this.size.minDimension / 2f
        val strokePx = outlineWidth.toPx()
        drawClassificationBadge(
            classification = classification,
            center = Offset(this.size.width / 2f, this.size.height / 2f),
            radius = (radius - strokePx / 2f).coerceAtLeast(1f),
            outlineWidthPx = strokePx,
        )
    }
}

/**
 * Reusable [DrawScope] renderer for a circular [MoveClassification] badge.
 * Used directly inside `ChessBoardCanvas` (corner badge layer) and [ClassificationBadge].
 */
fun DrawScope.drawClassificationBadge(
    classification: MoveClassification,
    center: Offset,
    radius: Float,
    outlineWidthPx: Float = 1.5.dp.toPx(),
    scale: Float = 1f,
) {
    if (radius <= 0f || scale <= 0f) return
    val r = radius * scale
    val style = ClassificationColors.styleOf(classification)

    // Badge background circle
    drawCircle(
        color = style.badge,
        radius = r,
        center = center,
    )

    // Contrasting dark border (#121210)
    if (outlineWidthPx > 0f) {
        drawCircle(
            color = style.outline,
            radius = r,
            center = center,
            style = Stroke(width = outlineWidthPx),
        )
    }

    // Inner vector glyph
    val glyph = style.glyph
    when (classification) {
        MoveClassification.BOOK -> drawBookGlyph(center, r, glyph)
        MoveClassification.BRILLIANT -> drawDoubleBangGlyph(center, r, glyph)
        MoveClassification.GREAT -> drawSingleBangGlyph(center, r, glyph)
        MoveClassification.BEST -> drawStarGlyph(center, r, glyph)
        MoveClassification.EXCELLENT -> drawCheckGlyph(center, r, glyph)
        MoveClassification.GOOD -> drawDotGlyph(center, r, glyph)
        MoveClassification.MISS -> drawCrossGlyph(center, r, glyph)
        MoveClassification.INACCURACY -> drawQuestionBangGlyph(center, r, glyph)
        MoveClassification.MISTAKE -> drawQuestionGlyph(center, r, glyph)
        MoveClassification.BLUNDER -> drawDoubleQuestionGlyph(center, r, glyph)
    }
}

private fun DrawScope.drawBookGlyph(center: Offset, r: Float, color: Color) {
    val w = r * 0.62f
    val h = r * 0.44f
    val spineDrop = r * 0.08f
    val strokeW = (r * 0.14f).coerceAtLeast(1.2f)

    val path = Path().apply {
        // Left page
        moveTo(center.x, center.y - h * 0.55f + spineDrop)
        cubicTo(
            center.x - w * 0.35f, center.y - h * 0.9f,
            center.x - w * 0.72f, center.y - h * 0.85f,
            center.x - w, center.y - h * 0.65f,
        )
        lineTo(center.x - w, center.y + h * 0.6f)
        cubicTo(
            center.x - w * 0.68f, center.y + h * 0.42f,
            center.x - w * 0.32f, center.y + h * 0.45f,
            center.x, center.y + h * 0.82f,
        )
        // Right page
        cubicTo(
            center.x + w * 0.32f, center.y + h * 0.45f,
            center.x + w * 0.68f, center.y + h * 0.42f,
            center.x + w, center.y + h * 0.6f,
        )
        lineTo(center.x + w, center.y - h * 0.65f)
        cubicTo(
            center.x + w * 0.72f, center.y - h * 0.85f,
            center.x + w * 0.35f, center.y - h * 0.9f,
            center.x, center.y - h * 0.55f + spineDrop,
        )
        close()
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawLine(
        color = color,
        start = Offset(center.x, center.y - h * 0.55f + spineDrop),
        end = Offset(center.x, center.y + h * 0.82f),
        strokeWidth = strokeW,
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawSingleBangGlyph(center: Offset, r: Float, color: Color) {
    val strokeW = (r * 0.24f).coerceAtLeast(1.8f)
    drawLine(
        color = color,
        start = Offset(center.x, center.y - r * 0.52f),
        end = Offset(center.x, center.y + r * 0.12f),
        strokeWidth = strokeW,
        cap = StrokeCap.Round,
    )
    drawCircle(
        color = color,
        radius = strokeW * 0.58f,
        center = Offset(center.x, center.y + r * 0.46f),
    )
}

private fun DrawScope.drawDoubleBangGlyph(center: Offset, r: Float, color: Color) {
    val offset = r * 0.24f
    val strokeW = (r * 0.20f).coerceAtLeast(1.5f)
    for (dir in listOf(-1f, 1f)) {
        val x = center.x + dir * offset
        drawLine(
            color = color,
            start = Offset(x, center.y - r * 0.50f),
            end = Offset(x, center.y + r * 0.11f),
            strokeWidth = strokeW,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = color,
            radius = strokeW * 0.58f,
            center = Offset(x, center.y + r * 0.45f),
        )
    }
}

private fun DrawScope.drawStarGlyph(center: Offset, r: Float, color: Color) {
    val outer = r * 0.62f
    val inner = outer * 0.44f
    val path = Path()
    for (i in 0 until 10) {
        val angle = -PI / 2.0 + i * (PI / 5.0)
        val dist = if (i % 2 == 0) outer else inner
        val px = center.x + (cos(angle) * dist).toFloat()
        val py = center.y + (sin(angle) * dist).toFloat() + r * 0.03f
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    drawPath(path = path, color = color)
}

private fun DrawScope.drawCheckGlyph(center: Offset, r: Float, color: Color) {
    val strokeW = (r * 0.24f).coerceAtLeast(1.8f)
    val path = Path().apply {
        moveTo(center.x - r * 0.44f, center.y + r * 0.04f)
        lineTo(center.x - r * 0.12f, center.y + r * 0.36f)
        lineTo(center.x + r * 0.48f, center.y - r * 0.30f)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun DrawScope.drawDotGlyph(center: Offset, r: Float, color: Color) {
    drawCircle(
        color = color,
        radius = r * 0.28f,
        center = center,
    )
}

private fun DrawScope.drawCrossGlyph(center: Offset, r: Float, color: Color) {
    val d = r * 0.38f
    val strokeW = (r * 0.24f).coerceAtLeast(1.8f)
    drawLine(
        color = color,
        start = Offset(center.x - d, center.y - d),
        end = Offset(center.x + d, center.y + d),
        strokeWidth = strokeW,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(center.x + d, center.y - d),
        end = Offset(center.x - d, center.y + d),
        strokeWidth = strokeW,
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawQuestionMarkStroke(
    cx: Float,
    cy: Float,
    height: Float,
    width: Float,
    strokeW: Float,
    color: Color,
) {
    val topY = cy - height * 0.5f
    val arcPath = Path().apply {
        moveTo(cx - width * 0.46f, topY + height * 0.28f)
        cubicTo(
            cx - width * 0.46f, topY - height * 0.02f,
            cx + width * 0.50f, topY - height * 0.02f,
            cx + width * 0.50f, topY + height * 0.28f,
        )
        cubicTo(
            cx + width * 0.50f, topY + height * 0.50f,
            cx, topY + height * 0.48f,
            cx, topY + height * 0.68f,
        )
    }
    drawPath(
        path = arcPath,
        color = color,
        style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawCircle(
        color = color,
        radius = strokeW * 0.58f,
        center = Offset(cx, topY + height * 0.96f),
    )
}

private fun DrawScope.drawQuestionGlyph(center: Offset, r: Float, color: Color) {
    val strokeW = (r * 0.22f).coerceAtLeast(1.6f)
    drawQuestionMarkStroke(
        cx = center.x,
        cy = center.y - r * 0.02f,
        height = r * 0.96f,
        width = r * 0.62f,
        strokeW = strokeW,
        color = color,
    )
}

private fun DrawScope.drawDoubleQuestionGlyph(center: Offset, r: Float, color: Color) {
    val strokeW = (r * 0.17f).coerceAtLeast(1.3f)
    val offset = r * 0.27f
    val h = r * 0.88f
    val w = r * 0.46f
    drawQuestionMarkStroke(center.x - offset, center.y - r * 0.02f, h, w, strokeW, color)
    drawQuestionMarkStroke(center.x + offset, center.y - r * 0.02f, h, w, strokeW, color)
}

private fun DrawScope.drawQuestionBangGlyph(center: Offset, r: Float, color: Color) {
    val strokeW = (r * 0.18f).coerceAtLeast(1.4f)
    val qx = center.x - r * 0.20f
    drawQuestionMarkStroke(
        cx = qx,
        cy = center.y - r * 0.02f,
        height = r * 0.88f,
        width = r * 0.46f,
        strokeW = strokeW,
        color = color,
    )
    val bx = center.x + r * 0.31f
    drawLine(
        color = color,
        start = Offset(bx, center.y - r * 0.44f),
        end = Offset(bx, center.y + r * 0.12f),
        strokeWidth = strokeW,
        cap = StrokeCap.Round,
    )
    drawCircle(
        color = color,
        radius = strokeW * 0.58f,
        center = Offset(bx, center.y + r * 0.42f),
    )
}
