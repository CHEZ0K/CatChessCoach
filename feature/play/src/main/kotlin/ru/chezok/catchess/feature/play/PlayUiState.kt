package ru.chezok.catchess.feature.play

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import ru.chezok.catchess.core.chess.Color as ChessColor
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.designsystem.board.BoardUiState
import ru.chezok.catchess.core.designsystem.components.CoachToneMood
import ru.chezok.catchess.core.skins.PieceCode

/**
 * Time control configuration for a play session.
 */
@Immutable
data class TimeControlConfig(
    val label: String,
    val initialTimeMs: Long,
    val incrementMs: Long = 0L,
    val isUnlimited: Boolean = false,
) {
    companion object {
        val Blitz3Plus2 = TimeControlConfig("3+2", 180_000L, 2_000L)
        val Blitz5Plus0 = TimeControlConfig("5+0", 300_000L, 0L)
        val Rapid10Plus0 = TimeControlConfig("10+0", 600_000L, 0L)
        val Unlimited = TimeControlConfig("Без часов", 0L, 0L, isUnlimited = true)

        fun fromToken(token: String?): TimeControlConfig = when (token?.trim()) {
            "3+2" -> Blitz3Plus2
            "5+0" -> Blitz5Plus0
            "10+0" -> Rapid10Plus0
            "unlimited", "Без", "Без часов" -> Unlimited
            else -> Blitz5Plus0
        }
    }
}

/**
 * Immutable evaluation bar display snapshot.
 */
@Immutable
data class EvalDisplayUi(
    val winProbWhite: Float = 0.5f,
    val formattedScore: String = "0.00",
    val isMate: Boolean = false,
    val isWhiteAdvantage: Boolean = true,
)

/**
 * Immutable player/opponent bar state paired with tabular-numeral (`tnum`) clock formatting.
 */
@Immutable
data class PlayerBarUi(
    val name: String,
    val ratingLabel: String,
    val isWhite: Boolean,
    val clockFormatted: String,
    val isLowTime: Boolean = false,
    val isActiveTurn: Boolean = false,
    val capturedPieces: ImmutableList<PieceCode> = persistentListOf(),
    val materialAdvantage: Int = 0,
)

/**
 * Compact threat indicator rendered inside the reserved area of OpeningLineSlot/CoachBannerSlot.
 */
@Immutable
data class ThreatBannerUi(
    val label: String,
    val targetSquare: String = "",
)

/**
 * Immutable coach banner state. Displayed inside the fixed 68dp CoachBannerSlot.
 */
@Immutable
data class CoachBannerUi(
    val mood: CoachToneMood = CoachToneMood.IDLE,
    val message: String = "",
    val isStreaming: Boolean = false,
    val isFromCache: Boolean = false,
    val threatBanner: ThreatBannerUi? = null,
)

/**
 * Single MultiPV candidate line rendered inside FlexBelowSlot (always 3 reserved rows).
 */
@Immutable
data class MultiPvLineUi(
    val rank: Int,
    val scoreFormatted: String,
    val depth: Int,
    val sanPreview: String,
    val cpDeltaFromBest: Int = 0,
)

/**
 * Compact move pair item for the move strip rendered in FlexBelowSlot.
 */
@Immutable
data class MoveHistoryPairUi(
    val moveNumber: Int,
    val whiteSan: String,
    val blackSan: String? = null,
)

/**
 * Modal game-over overlay state (drawn over Scrim without moving BoardSlot).
 */
@Immutable
data class GameOverUi(
    val title: String,
    val reason: String,
    val resultPgn: String,
    val savedGameId: Long? = null,
)

/**
 * Root `@Immutable` state for [PlayScreen] supporting Compose Strong Skipping.
 */
@Immutable
data class PlayUiState(
    val board: BoardUiState = BoardUiState.empty(),
    val fen: String = FenCodec.STARTPOS_FEN,
    val eval: EvalDisplayUi = EvalDisplayUi(),
    val showEvalBar: Boolean = true,
    val isHorizontalEvalBar: Boolean = false,
    val showMultiPvInPlay: Boolean = true,
    val opponent: PlayerBarUi = PlayerBarUi(
        name = "Разрядник Тайгер",
        ratingLabel = "1450",
        isWhite = false,
        clockFormatted = "05:00",
    ),
    val player: PlayerBarUi = PlayerBarUi(
        name = "Вы",
        ratingLabel = "1500",
        isWhite = true,
        clockFormatted = "05:00",
        isActiveTurn = true,
    ),
    val playerColor: ChessColor = ChessColor.WHITE,
    val timeControlLabel: String = "5+0",
    val botId: String = "player_1450",
    val botName: String = "Разрядник Тайгер",
    val botRatingLabel: String = "1450",
    val openingText: String = "Начальная позиция",
    val coach: CoachBannerUi = CoachBannerUi(),
    val multiPvLines: ImmutableList<MultiPvLineUi> = persistentListOf(),
    val moveHistorySan: ImmutableList<String> = persistentListOf(),
    val moveHistoryPairs: ImmutableList<MoveHistoryPairUi> = persistentListOf(),
    val canUndo: Boolean = false,
    val isBotThinking: Boolean = false,
    val isHintLoading: Boolean = false,
    val isEngineReady: Boolean = false,
    val isSoundMuted: Boolean = false,
    val hasPremove: Boolean = false,
    val isGameOver: Boolean = false,
    val showResignConfirm: Boolean = false,
    val showMoreSheet: Boolean = false,
    val showCoachSheet: Boolean = false,
    val gameOverDialog: GameOverUi? = null,
)

/**
 * One-shot UI side effects emitted by [PlayViewModel].
 */
sealed interface PlayEffect {
    data class ShowMessage(val text: String) : PlayEffect
    data class CopyText(val label: String, val value: String) : PlayEffect
    data class OpenReview(val gameId: Long) : PlayEffect
    data object NavigateBack : PlayEffect
}
