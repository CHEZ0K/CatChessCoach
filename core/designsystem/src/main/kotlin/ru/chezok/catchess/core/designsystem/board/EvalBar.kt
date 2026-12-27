package ru.chezok.catchess.core.designsystem.board

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.WinProbabilityCalculator
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme

/**
 * Display orientation for [EvalBar].
 */
enum class EvalBarOrientation {
    VERTICAL,
    HORIZONTAL,
}

/**
 * Smooth vertical or horizontal evaluation bar driven by a [ScoreValue].
 * Automatically flips polarity when [isFlipped] is true.
 */
@Composable
fun EvalBar(
    scoreWhitePov: ScoreValue,
    modifier: Modifier = Modifier,
    orientation: EvalBarOrientation = EvalBarOrientation.VERTICAL,
    isFlipped: Boolean = false,
    reducedMotion: Boolean = !isEvalAnimatorEnabled(),
) {
    val winProbWhite = WinProbabilityCalculator.evalBarFractionWhite(scoreWhitePov)
    val isWhiteAdvantage = when {
        scoreWhitePov.isMate() -> (scoreWhitePov.mate ?: 0) >= 0
        scoreWhitePov.isTablebaseWin() -> true
        scoreWhitePov.isTablebaseLoss() -> false
        else -> (scoreWhitePov.cp ?: 0) >= 0
    }
    EvalBar(
        winProbWhite = winProbWhite,
        formattedScore = scoreWhitePov.formatCompact(),
        isWhiteAdvantage = isWhiteAdvantage,
        modifier = modifier,
        orientation = orientation,
        isFlipped = isFlipped,
        reducedMotion = reducedMotion,
    )
}

/**
 * Smooth vertical or horizontal evaluation bar rendered with `tnum` score typography.
 *
 * @param winProbWhite Normalized White share in `[0f..1f]`.
 * @param formattedScore Compact evaluation label (e.g. `"+1.42"`, `"-0.08"`, `"M+4"`).
 * @param isWhiteAdvantage Controls label placement and contrast color.
 * @param isFlipped Mirrors the white/black sides to match a flipped board.
 */
@Composable
fun EvalBar(
    winProbWhite: Float,
    formattedScore: String,
    modifier: Modifier = Modifier,
    isWhiteAdvantage: Boolean = winProbWhite >= 0.5f,
    orientation: EvalBarOrientation = EvalBarOrientation.VERTICAL,
    isFlipped: Boolean = false,
    reducedMotion: Boolean = !isEvalAnimatorEnabled(),
) {
    val clamped = winProbWhite.coerceIn(0f, 1f)
    val animatedWhiteShare by animateFloatAsState(
        targetValue = clamped,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                stiffness = 220f,
                dampingRatio = 0.88f,
                visibilityThreshold = 0.001f,
            )
        },
        label = "evalBarShare",
    )

    val shape = RoundedCornerShape(4.dp)
    val labelColor = if (isWhiteAdvantage) CatChessPalette.OnAccent else CatChessPalette.TextPrimary

    val labelAlignment = when (orientation) {
        EvalBarOrientation.VERTICAL -> when {
            isWhiteAdvantage && !isFlipped -> Alignment.BottomCenter
            isWhiteAdvantage && isFlipped -> Alignment.TopCenter
            !isWhiteAdvantage && !isFlipped -> Alignment.TopCenter
            else -> Alignment.BottomCenter
        }
        EvalBarOrientation.HORIZONTAL -> when {
            isWhiteAdvantage && !isFlipped -> Alignment.CenterStart
            isWhiteAdvantage && isFlipped -> Alignment.CenterEnd
            !isWhiteAdvantage && !isFlipped -> Alignment.CenterEnd
            else -> Alignment.CenterStart
        }
    }

    val evalStyle = CatChessTheme.monoStyles.eval.copy(
        color = labelColor,
        fontSize = if (orientation == EvalBarOrientation.VERTICAL) 8.sp else 11.sp,
        lineHeight = if (orientation == EvalBarOrientation.VERTICAL) 9.sp else 13.sp,
    )

    Box(
        modifier = modifier
            .clip(shape)
            .background(CatChessPalette.EvalBlack)
            .border(1.dp, CatChessPalette.BorderSubtle, shape)
            .semantics { contentDescription = "Оценка позиции $formattedScore" },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            when (orientation) {
                EvalBarOrientation.VERTICAL -> {
                    val whiteH = size.height * animatedWhiteShare
                    val blackH = size.height - whiteH
                    if (!isFlipped) {
                        // Black on top, White on bottom
                        drawRect(
                            color = CatChessPalette.EvalBlack,
                            topLeft = Offset.Zero,
                            size = Size(size.width, blackH),
                        )
                        drawRect(
                            color = CatChessPalette.EvalWhite,
                            topLeft = Offset(0f, blackH),
                            size = Size(size.width, whiteH),
                        )
                    } else {
                        // White on top, Black on bottom
                        drawRect(
                            color = CatChessPalette.EvalWhite,
                            topLeft = Offset.Zero,
                            size = Size(size.width, whiteH),
                        )
                        drawRect(
                            color = CatChessPalette.EvalBlack,
                            topLeft = Offset(0f, whiteH),
                            size = Size(size.width, blackH),
                        )
                    }
                    // Subtle center equality tick
                    val midY = size.height / 2f
                    drawLine(
                        color = CatChessPalette.BorderStrong.copy(alpha = 0.55f),
                        start = Offset(0f, midY),
                        end = Offset(size.width, midY),
                        strokeWidth = 1.dp.toPx(),
                    )
                }

                EvalBarOrientation.HORIZONTAL -> {
                    val whiteW = size.width * animatedWhiteShare
                    val blackW = size.width - whiteW
                    if (!isFlipped) {
                        // White on left, Black on right
                        drawRect(
                            color = CatChessPalette.EvalWhite,
                            topLeft = Offset.Zero,
                            size = Size(whiteW, size.height),
                        )
                        drawRect(
                            color = CatChessPalette.EvalBlack,
                            topLeft = Offset(whiteW, 0f),
                            size = Size(blackW, size.height),
                        )
                    } else {
                        // Black on left, White on right
                        drawRect(
                            color = CatChessPalette.EvalBlack,
                            topLeft = Offset.Zero,
                            size = Size(blackW, size.height),
                        )
                        drawRect(
                            color = CatChessPalette.EvalWhite,
                            topLeft = Offset(blackW, 0f),
                            size = Size(whiteW, size.height),
                        )
                    }
                    val midX = size.width / 2f
                    drawLine(
                        color = CatChessPalette.BorderStrong.copy(alpha = 0.55f),
                        start = Offset(midX, 0f),
                        end = Offset(midX, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        }

        if (formattedScore.isNotEmpty()) {
            val hPad = if (orientation == EvalBarOrientation.VERTICAL) 1.dp else 6.dp
            val vPad = if (orientation == EvalBarOrientation.VERTICAL) 3.dp else 0.dp
            Text(
                text = formattedScore,
                style = evalStyle,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .align(labelAlignment)
                    .padding(horizontal = hPad, vertical = vPad),
            )
        }
    }
}

private fun isEvalAnimatorEnabled(): Boolean = try {
    ValueAnimator.areAnimatorsEnabled()
} catch (_: Throwable) {
    true
}
