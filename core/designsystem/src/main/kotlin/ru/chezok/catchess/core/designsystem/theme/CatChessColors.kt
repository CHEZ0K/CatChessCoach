package ru.chezok.catchess.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import ru.chezok.catchess.core.analytics.MoveClassification

/**
 * WCAG 2.1 AA dark graphite palette modeled on the Chess.com visual language.
 * Warm graphite surfaces avoid pure #000000/#FFFFFF halation on OLED screens.
 */
object CatChessPalette {
    // Surfaces
    val BgCanvas = Color(0xFF121210)
    val BgApp = Color(0xFF161512)
    val BgRecessed = Color(0xFF1C1A17)
    val BgSurface = Color(0xFF262421)
    val BgElevated = Color(0xFF312E2B)
    val BgOverlay = Color(0xFF3A3733)

    // Borders and scrim
    val BorderSubtle = Color(0xFF3A3733)
    val BorderDefault = Color(0xFF46433E)
    val BorderStrong = Color(0xFF5C5852)
    val BorderFocus = Color(0xFF81B64C)
    val Scrim = Color(0xB3121210)

    // Brand and accents
    val AccentPrimary = Color(0xFF81B64C)
    val AccentHover = Color(0xFF95C95F)
    val AccentPressed = Color(0xFF6C9B3E)
    val AccentMuted = Color(0xFF2E3D22)
    val BrandGreen = Color(0xFF0EB547)
    val OnAccent = Color(0xFF121210)

    // System statuses
    val StatusInfo = Color(0xFF7FB5E8)
    val StatusInfoContainer = Color(0xFF233240)
    val StatusInfoContent = Color(0xFFA7CCF0)
    val StatusWarning = Color(0xFFF7C631)
    val StatusWarningContainer = Color(0xFF3D3215)
    val StatusDanger = Color(0xFFFF6B5E)
    val StatusDangerContainer = Color(0xFF4A211E)
    val StatusDangerContent = Color(0xFFFFB4AB)

    // Typography
    val TextPrimary = Color(0xFFEDEBE9)
    val TextSecondary = Color(0xFFB8B5B0)
    val TextMuted = Color(0xFF9E9A93)
    val TextDisabled = Color(0xFF66635E)

    // Default Classic Green board tokens (used before or without a custom skin)
    val BoardLight = Color(0xFFEBECD0)
    val BoardDark = Color(0xFF739552)
    val BoardLastMoveLight = Color(0x9EF5F682)
    val BoardLastMoveDark = Color(0xC7B9CA43)
    val BoardSelected = Color(0x8CF6F669)
    val BoardPremoveLight = Color(0x8CE87A72)
    val BoardPremoveDark = Color(0x8CD15B54)
    val BoardCheckCenter = Color(0xEBFF3B30)
    val BoardLegalDot = Color(0x40121210)
    val BoardLegalRing = Color(0x52121210)

    // Vector arrow colors
    val ArrowBest = Color(0xCC81B64C)
    val ArrowThreat = Color(0xCCFF6E5E)
    val ArrowPv2 = Color(0xB374A9D8)
    val ArrowPv3 = Color(0x8C9E9A93)
    val ArrowUserOrange = Color(0xD9FFA459)

    // EvalBar & EvalGraph
    val EvalWhite = Color(0xFFEDEBE9)
    val EvalBlack = Color(0xFF2B2825)
    val EvalGraphWhiteFill = Color(0xC7EDEBE9)
    val EvalGraphBlackFill = Color(0xFF3A3733)
    val EvalGraphCenterLine = Color(0xFF5C5852)

    // Move classification badge fills (WCAG 2.1 AA >= 4.91:1 on #312E2B)
    val ClassBook = Color(0xFFD5A47D)
    val ClassBrilliant = Color(0xFF26C2A3)
    val ClassGreat = Color(0xFF74A9D8)
    val ClassBest = Color(0xFF81B64C)
    val ClassExcellent = Color(0xFF9BC25B)
    val ClassGood = Color(0xFF8DA870)
    val ClassMiss = Color(0xFFFF8066)
    val ClassInaccuracy = Color(0xFFF7C631)
    val ClassMistake = Color(0xFFFFA459)
    val ClassBlunder = Color(0xFFFF6E5E)
}

/**
 * Material 3 dark color scheme matching [CatChessPalette].
 */
val CatChessDarkColorScheme: ColorScheme = darkColorScheme(
    primary = CatChessPalette.AccentPrimary,
    onPrimary = CatChessPalette.OnAccent,
    primaryContainer = CatChessPalette.AccentMuted,
    onPrimaryContainer = CatChessPalette.AccentHover,
    secondary = CatChessPalette.ClassGreat,
    onSecondary = CatChessPalette.OnAccent,
    secondaryContainer = CatChessPalette.StatusInfoContainer,
    onSecondaryContainer = CatChessPalette.StatusInfoContent,
    tertiary = CatChessPalette.ClassBook,
    onTertiary = CatChessPalette.OnAccent,
    background = CatChessPalette.BgCanvas,
    onBackground = CatChessPalette.TextPrimary,
    surface = CatChessPalette.BgSurface,
    onSurface = CatChessPalette.TextPrimary,
    surfaceVariant = CatChessPalette.BgElevated,
    onSurfaceVariant = CatChessPalette.TextSecondary,
    surfaceContainerLowest = CatChessPalette.BgApp,
    surfaceContainerLow = CatChessPalette.BgRecessed,
    surfaceContainer = CatChessPalette.BgSurface,
    surfaceContainerHigh = CatChessPalette.BgElevated,
    surfaceContainerHighest = CatChessPalette.BgOverlay,
    outline = CatChessPalette.BorderDefault,
    outlineVariant = CatChessPalette.BorderSubtle,
    error = CatChessPalette.StatusDanger,
    onError = CatChessPalette.OnAccent,
    errorContainer = CatChessPalette.StatusDangerContainer,
    onErrorContainer = CatChessPalette.StatusDangerContent,
    scrim = CatChessPalette.Scrim,
)

/**
 * Resolved visual styling for a single [MoveClassification] badge and row highlight.
 */
@Immutable
data class ClassificationStyle(
    val classification: MoveClassification,
    val badge: Color,
    val glyph: Color,
    val surface: Color,
    val outline: Color,
    val symbol: String,
    val labelRu: String,
)

/**
 * Canonical mapping from [MoveClassification] to WCAG 2.1 AA badge, glyph, and surface colors.
 */
object ClassificationColors {
    private const val SURFACE_ALPHA = 0.14f

    val Book = ClassificationStyle(
        classification = MoveClassification.BOOK,
        badge = CatChessPalette.ClassBook,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassBook.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.BOOK.symbol,
        labelRu = MoveClassification.BOOK.labelRu,
    )

    val Brilliant = ClassificationStyle(
        classification = MoveClassification.BRILLIANT,
        badge = CatChessPalette.ClassBrilliant,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassBrilliant.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.BRILLIANT.symbol,
        labelRu = MoveClassification.BRILLIANT.labelRu,
    )

    val Great = ClassificationStyle(
        classification = MoveClassification.GREAT,
        badge = CatChessPalette.ClassGreat,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassGreat.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.GREAT.symbol,
        labelRu = MoveClassification.GREAT.labelRu,
    )

    val Best = ClassificationStyle(
        classification = MoveClassification.BEST,
        badge = CatChessPalette.ClassBest,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassBest.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.BEST.symbol,
        labelRu = MoveClassification.BEST.labelRu,
    )

    val Excellent = ClassificationStyle(
        classification = MoveClassification.EXCELLENT,
        badge = CatChessPalette.ClassExcellent,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassExcellent.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.EXCELLENT.symbol,
        labelRu = MoveClassification.EXCELLENT.labelRu,
    )

    val Good = ClassificationStyle(
        classification = MoveClassification.GOOD,
        badge = CatChessPalette.ClassGood,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassGood.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.GOOD.symbol,
        labelRu = MoveClassification.GOOD.labelRu,
    )

    val Miss = ClassificationStyle(
        classification = MoveClassification.MISS,
        badge = CatChessPalette.ClassMiss,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassMiss.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.MISS.symbol,
        labelRu = MoveClassification.MISS.labelRu,
    )

    val Inaccuracy = ClassificationStyle(
        classification = MoveClassification.INACCURACY,
        badge = CatChessPalette.ClassInaccuracy,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassInaccuracy.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.INACCURACY.symbol,
        labelRu = MoveClassification.INACCURACY.labelRu,
    )

    val Mistake = ClassificationStyle(
        classification = MoveClassification.MISTAKE,
        badge = CatChessPalette.ClassMistake,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassMistake.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.MISTAKE.symbol,
        labelRu = MoveClassification.MISTAKE.labelRu,
    )

    val Blunder = ClassificationStyle(
        classification = MoveClassification.BLUNDER,
        badge = CatChessPalette.ClassBlunder,
        glyph = CatChessPalette.OnAccent,
        surface = CatChessPalette.ClassBlunder.copy(alpha = SURFACE_ALPHA),
        outline = CatChessPalette.BgCanvas,
        symbol = MoveClassification.BLUNDER.symbol,
        labelRu = MoveClassification.BLUNDER.labelRu,
    )

    fun styleOf(classification: MoveClassification): ClassificationStyle = when (classification) {
        MoveClassification.BOOK -> Book
        MoveClassification.BRILLIANT -> Brilliant
        MoveClassification.GREAT -> Great
        MoveClassification.BEST -> Best
        MoveClassification.EXCELLENT -> Excellent
        MoveClassification.GOOD -> Good
        MoveClassification.MISS -> Miss
        MoveClassification.INACCURACY -> Inaccuracy
        MoveClassification.MISTAKE -> Mistake
        MoveClassification.BLUNDER -> Blunder
    }

    fun badgeColorOf(classification: MoveClassification): Color = styleOf(classification).badge

    fun glyphColorOf(classification: MoveClassification): Color = styleOf(classification).glyph

    fun surfaceColorOf(classification: MoveClassification): Color = styleOf(classification).surface

    fun labelOf(classification: MoveClassification): String = styleOf(classification).labelRu

    /**
     * Returns true for classifications that warrant a marker on the evaluation graph.
     */
    fun isGraphCritical(classification: MoveClassification): Boolean = when (classification) {
        MoveClassification.BRILLIANT,
        MoveClassification.GREAT,
        MoveClassification.MISS,
        MoveClassification.INACCURACY,
        MoveClassification.MISTAKE,
        MoveClassification.BLUNDER -> true
        MoveClassification.BOOK,
        MoveClassification.BEST,
        MoveClassification.EXCELLENT,
        MoveClassification.GOOD -> false
    }
}
