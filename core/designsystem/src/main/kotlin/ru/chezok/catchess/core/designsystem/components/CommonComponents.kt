package ru.chezok.catchess.core.designsystem.components

import android.animation.ValueAnimator
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme
import java.util.Locale

/**
 * Mood state for the AI coach avatar ring, mirroring `:core:ai` `CoachToneMood`.
 */
enum class CoachToneMood {
    IDLE,
    HAPPY,
    THINKING,
    WARNING,
    ALERT;

    val ringColor: Color
        get() = when (this) {
            IDLE -> CatChessPalette.BorderStrong
            HAPPY -> CatChessPalette.AccentPrimary
            THINKING -> CatChessPalette.StatusInfo
            WARNING -> CatChessPalette.StatusWarning
            ALERT -> CatChessPalette.StatusDanger
        }

    val containerColor: Color
        get() = when (this) {
            IDLE -> CatChessPalette.BgElevated
            HAPPY -> CatChessPalette.AccentMuted
            THINKING -> CatChessPalette.StatusInfoContainer
            WARNING -> CatChessPalette.StatusWarningContainer
            ALERT -> CatChessPalette.StatusDangerContainer
        }
}

/**
 * Flat-border dark card matching the Chess.com dark graphite elevation language.
 */
@Composable
fun CatCard(
    modifier: Modifier = Modifier,
    containerColor: Color = CatChessPalette.BgSurface,
    borderColor: Color = CatChessPalette.BorderSubtle,
    cornerRadius: Dp = 12.dp,
    contentPadding: PaddingValues = PaddingValues(CatChessSpacing.Space3),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val clickModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    Surface(
        modifier = modifier
            .clip(shape)
            .then(clickModifier),
        shape = shape,
        color = containerColor,
        contentColor = CatChessPalette.TextPrimary,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content,
        )
    }
}

/**
 * Fixed-width tabular-numeral (`tnum`) chess clock pill preventing horizontal jitter.
 */
@Composable
fun ClockPill(
    timeFormatted: String,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    isLowTime: Boolean = false,
    minWidth: Dp = CatChessSpacing.ClockMinWidth,
) {
    val bgColor = when {
        isLowTime && isActive -> CatChessPalette.StatusDangerContainer
        isLowTime -> CatChessPalette.StatusDangerContainer.copy(alpha = 0.65f)
        isActive -> CatChessPalette.BgElevated
        else -> CatChessPalette.BgRecessed
    }
    val textColor = when {
        isLowTime -> CatChessPalette.StatusDanger
        isActive -> CatChessPalette.TextPrimary
        else -> CatChessPalette.TextMuted
    }
    val borderColor = when {
        isLowTime && isActive -> CatChessPalette.StatusDanger
        isActive -> CatChessPalette.AccentPrimary
        else -> CatChessPalette.BorderSubtle
    }
    val shape = RoundedCornerShape(8.dp)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth)
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = CatChessSpacing.Space2, vertical = CatChessSpacing.Space1),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = timeFormatted,
            style = CatChessTheme.monoStyles.clock.copy(color = textColor),
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Compact `tnum` accuracy badge (CAPS-style percentage) with WCAG-safe color tiers.
 */
@Composable
fun AccuracyBadge(
    accuracyPercent: Float,
    modifier: Modifier = Modifier,
    label: String? = null,
) {
    val clamped = accuracyPercent.coerceIn(0f, 100f)
    val accent = when {
        clamped >= 85f -> CatChessPalette.ClassBest
        clamped >= 70f -> CatChessPalette.ClassExcellent
        clamped >= 55f -> CatChessPalette.ClassInaccuracy
        else -> CatChessPalette.ClassBlunder
    }
    val formatted = String.format(Locale.US, "%.1f%%", clamped)
    val shape = RoundedCornerShape(8.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.45f), shape)
            .padding(horizontal = CatChessSpacing.Space2, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextSecondary),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(CatChessSpacing.Space1))
        }
        Text(
            text = formatted,
            style = CatChessTheme.monoStyles.accuracy.copy(color = accent),
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Circular coach avatar badge displaying a caller-supplied [Painter] (e.g. drawable from `:app`)
 * framed by a mood-colored ring driven by [CoachToneMood].
 *
 * When [painter] is null, renders a minimal vector cat silhouette fallback.
 */
@Composable
fun CoachAvatarBadge(
    mood: CoachToneMood,
    modifier: Modifier = Modifier,
    painter: Painter? = null,
    size: Dp = 40.dp,
    ringWidth: Dp = 2.dp,
    reducedMotion: Boolean = !isCommonAnimatorEnabled(),
    avatarContentDescription: String = "Аватар тренера",
) {
    val ringColor = mood.ringColor
    val bgColor = mood.containerColor

    val pulseAlpha = if (mood == CoachToneMood.THINKING && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "coachThinkingPulse")
        val value by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = EaseInOutSine),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "coachThinkingAlpha",
        )
        value
    } else {
        1f
    }

    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = avatarContentDescription },
        contentAlignment = Alignment.Center,
    ) {
        // Outer mood ring (pulses cleanly in graphicsLayer during THINKING)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = pulseAlpha }
                .border(width = ringWidth, color = ringColor, shape = CircleShape),
        )

        // Inner circular clipped avatar
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(ringWidth + 1.dp)
                .clip(CircleShape)
                .background(bgColor),
            contentAlignment = Alignment.Center,
        ) {
            if (painter != null) {
                Image(
                    painter = painter,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                FallbackCatSilhouette(
                    strokeColor = ringColor,
                    modifier = Modifier.fillMaxSize(0.72f),
                )
            }
        }
    }
}

@Composable
private fun FallbackCatSilhouette(
    strokeColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = this.size.width
        val h = this.size.height
        val stroke = (minOf(w, h) * 0.09f).coerceAtLeast(1.4f)

        val headPath = Path().apply {
            moveTo(w * 0.22f, h * 0.44f)
            lineTo(w * 0.20f, h * 0.16f)
            lineTo(w * 0.40f, h * 0.32f)
            lineTo(w * 0.60f, h * 0.32f)
            lineTo(w * 0.80f, h * 0.16f)
            lineTo(w * 0.78f, h * 0.44f)
            cubicTo(
                w * 0.84f, h * 0.70f,
                w * 0.70f, h * 0.86f,
                w * 0.50f, h * 0.86f,
            )
            cubicTo(
                w * 0.30f, h * 0.86f,
                w * 0.16f, h * 0.70f,
                w * 0.22f, h * 0.44f,
            )
            close()
        }
        drawPath(
            path = headPath,
            color = strokeColor,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawCircle(
            color = strokeColor,
            radius = minOf(w, h) * 0.055f,
            center = Offset(w * 0.39f, h * 0.54f),
        )
        drawCircle(
            color = strokeColor,
            radius = minOf(w, h) * 0.055f,
            center = Offset(w * 0.61f, h * 0.54f),
        )
    }
}

private fun isCommonAnimatorEnabled(): Boolean = try {
    ValueAnimator.areAnimatorsEnabled()
} catch (_: Throwable) {
    true
}
