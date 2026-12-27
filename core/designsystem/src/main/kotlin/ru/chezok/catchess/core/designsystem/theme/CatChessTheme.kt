package ru.chezok.catchess.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Tabular-nums (`tnum`) numeric and notation text styles to eliminate width jitter
 * in clocks, evaluations, accuracy percentages, ratings, and engine metrics.
 */
@Immutable
data class CatChessMonoStyles(
    val clock: TextStyle,
    val eval: TextStyle,
    val notation: TextStyle,
    val metric: TextStyle,
    val accuracy: TextStyle,
    val rating: TextStyle,
)

/**
 * 4dp base spacing grid and constant Zero-Jump Board slot heights.
 */
@Immutable
object CatChessSpacing {
    val Space0: Dp = 0.dp
    val Space1: Dp = 4.dp
    val Space2: Dp = 8.dp
    val Space3: Dp = 12.dp
    val Space4: Dp = 16.dp
    val Space5: Dp = 20.dp
    val Space6: Dp = 24.dp

    val xs: Dp = Space1
    val sm: Dp = Space2
    val md: Dp = Space3
    val lg: Dp = Space4
    val xl: Dp = Space5
    val xxl: Dp = Space6

    // Fixed Zero-Jump Board layout slot constants
    val TopBarHeight: Dp = 44.dp
    val OpeningSlotHeight: Dp = 24.dp
    val CoachBannerHeight: Dp = 68.dp
    val CoachBannerLandscapeHeight: Dp = 84.dp
    val OpponentBarHeight: Dp = 48.dp
    val PlayerBarHeight: Dp = 48.dp
    val CompactPlayerBarHeight: Dp = 40.dp
    val MoveCardHeight: Dp = 76.dp
    val EvalGraphMinHeight: Dp = 48.dp
    val BottomActionsHeight: Dp = 56.dp
    val EvalBarWidth: Dp = 14.dp
    val EvalBarHorizontalHeight: Dp = 18.dp
    val EvalBarGap: Dp = 4.dp
    val EvalGutterWidth: Dp = EvalBarWidth + EvalBarGap

    // Clock and eval container min widths (paired with tnum)
    val ClockMinWidth: Dp = 76.dp
    val EvalLabelMinWidth: Dp = 48.dp
}

/**
 * Material 3 shape scale matching the dark flat-border Chess.com style.
 */
val CatChessShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(999.dp),
)

/**
 * Additional shape helpers beyond the standard Material 3 slots.
 */
object CatChessShapeTokens {
    val RadiusXs = RoundedCornerShape(4.dp)
    val RadiusSm = RoundedCornerShape(8.dp)
    val RadiusMd = RoundedCornerShape(12.dp)
    val RadiusLg = RoundedCornerShape(16.dp)
    val Pill = RoundedCornerShape(999.dp)
}

/**
 * Builds the Material 3 [Typography] scale using the supplied UI font family.
 */
fun createCatChessTypography(sansFamily: FontFamily = FontFamily.SansSerif): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = sansFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = sansFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = sansFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = sansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = sansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.15.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = sansFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = sansFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = sansFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp,
    ),
)

/**
 * Builds tabular-numeral (`tnum`) monospace styles for clocks, evaluations, notation, and metrics.
 */
fun createCatChessMonoStyles(monoFamily: FontFamily = FontFamily.Monospace): CatChessMonoStyles =
    CatChessMonoStyles(
        clock = TextStyle(
            fontFamily = monoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            letterSpacing = (-0.3).sp,
            fontFeatureSettings = "tnum",
        ),
        eval = TextStyle(
            fontFamily = monoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            letterSpacing = 0.sp,
            fontFeatureSettings = "tnum",
        ),
        notation = TextStyle(
            fontFamily = monoFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            letterSpacing = 0.sp,
            fontFeatureSettings = "tnum",
        ),
        metric = TextStyle(
            fontFamily = monoFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.sp,
            fontFeatureSettings = "tnum",
        ),
        accuracy = TextStyle(
            fontFamily = monoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.sp,
            fontFeatureSettings = "tnum",
        ),
        rating = TextStyle(
            fontFamily = monoFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            letterSpacing = 0.sp,
            fontFeatureSettings = "tnum",
        ),
    )

val CatChessTypography: Typography = createCatChessTypography()

val DefaultCatChessMonoStyles: CatChessMonoStyles = createCatChessMonoStyles()

val LocalCatChessMonoStyles = staticCompositionLocalOf { DefaultCatChessMonoStyles }

val LocalCatChessSpacing = staticCompositionLocalOf { CatChessSpacing }

/**
 * Convenience accessor for CatChessCoach extended theme tokens.
 */
object CatChessTheme {
    val monoStyles: CatChessMonoStyles
        @Composable
        @ReadOnlyComposable
        get() = LocalCatChessMonoStyles.current

    val spacing: CatChessSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalCatChessSpacing.current
}

/**
 * Root theme wrapper enforcing the dark WCAG 2.1 AA palette, 4dp spacing tokens,
 * tabular-numeral styles, and flat-border Material 3 shapes.
 */
@Composable
fun CatChessTheme(
    sansFamily: FontFamily = FontFamily.SansSerif,
    monoFamily: FontFamily = FontFamily.Monospace,
    content: @Composable () -> Unit,
) {
    val typography = remember(sansFamily) {
        if (sansFamily == FontFamily.SansSerif) CatChessTypography
        else createCatChessTypography(sansFamily)
    }
    val monoStyles = remember(monoFamily) {
        if (monoFamily == FontFamily.Monospace) DefaultCatChessMonoStyles
        else createCatChessMonoStyles(monoFamily)
    }

    CompositionLocalProvider(
        LocalCatChessMonoStyles provides monoStyles,
        LocalCatChessSpacing provides CatChessSpacing,
    ) {
        MaterialTheme(
            colorScheme = CatChessDarkColorScheme,
            typography = typography,
            shapes = CatChessShapes,
            content = content,
        )
    }
}
