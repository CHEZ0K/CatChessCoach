package ru.chezok.catchess.core.designsystem.board

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.chess.Color as ChessColor
import ru.chezok.catchess.core.chess.Piece
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.chess.Position
import ru.chezok.catchess.core.chess.Square
import ru.chezok.catchess.core.skins.PieceCode

/**
 * Semantic kind of a vector arrow rendered on [ChessBoardCanvas].
 */
enum class ArrowKind {
    BEST_MOVE,
    THREAT,
    PV_SECONDARY,
    USER,
}

/**
 * Vector arrow between two board squares (0..63, LERF: a1 = 0, h8 = 63).
 *
 * For [ArrowKind.PV_SECONDARY], [weight] in [0f..1f] modulates opacity so weaker
 * candidate lines appear softer than stronger ones.
 */
@Immutable
data class BoardArrow(
    val fromSquare: Int,
    val toSquare: Int,
    val kind: ArrowKind,
    val weight: Float = 1f,
    val colorOverride: Color? = null,
)

/**
 * Semantic kind of a square highlight layer.
 */
enum class SquareHighlightKind {
    LAST_MOVE,
    SELECTED,
    PREMOVE,
    CHECK,
    USER_ACCENT,
}

/**
 * Square highlight overlay entry rendered beneath legal move dots and pieces.
 */
@Immutable
data class SquareHighlight(
    val square: Int,
    val kind: SquareHighlightKind,
    val colorOverride: Color? = null,
)

/**
 * Move classification badge anchored to a square corner (typically the last move destination).
 */
@Immutable
data class BoardBadge(
    val square: Int,
    val classification: MoveClassification,
)

/**
 * Active pawn promotion choice overlay state rendered inside the board boundaries.
 */
@Immutable
data class PromotionState(
    val file: Int,
    val isWhite: Boolean,
    val targetSquare: Int,
    val fromSquare: Int = Square.NONE,
)

/**
 * Trigger for animating a piece from [fromSquare] to [toSquare].
 * Increment [token] whenever a new move should animate (even between the same squares).
 */
@Immutable
data class MoveAnimationSpec(
    val fromSquare: Int,
    val toSquare: Int,
    val pieceCode: PieceCode,
    val token: Long,
)

/**
 * Immutable UI snapshot consumed by [ChessBoardCanvas].
 * Uses `kotlinx.collections.immutable` so Compose skips unnecessary board recompositions.
 */
@Immutable
data class BoardUiState(
    val pieces: ImmutableList<PieceCode?>,
    val isFlipped: Boolean = false,
    val sideToMove: ChessColor = ChessColor.WHITE,
    val selectedSquare: Int? = null,
    val legalTargets: ImmutableSet<Int> = persistentSetOf(),
    val legalCaptureTargets: ImmutableSet<Int> = persistentSetOf(),
    val lastMoveFrom: Int? = null,
    val lastMoveTo: Int? = null,
    val premoveFrom: Int? = null,
    val premoveTo: Int? = null,
    val checkSquare: Int? = null,
    val highlights: ImmutableList<SquareHighlight> = persistentListOf(),
    val arrows: ImmutableList<BoardArrow> = persistentListOf(),
    val badge: BoardBadge? = null,
    val promotion: PromotionState? = null,
    val showCoordinates: Boolean = true,
    val interactionEnabled: Boolean = true,
    val lastMoveAnimation: MoveAnimationSpec? = null,
) {
    init {
        require(pieces.size == Square.COUNT) {
            "BoardUiState.pieces must contain exactly ${Square.COUNT} entries, got ${pieces.size}"
        }
    }

    fun pieceAt(square: Int): PieceCode? =
        if (Square.isValid(square)) pieces[square] else null

    companion object {
        private val EMPTY_PIECES: ImmutableList<PieceCode?> =
            List<PieceCode?>(Square.COUNT) { null }.toImmutableList()

        fun empty(isFlipped: Boolean = false): BoardUiState = BoardUiState(
            pieces = EMPTY_PIECES,
            isFlipped = isFlipped,
        )

        fun fromPosition(
            position: Position,
            isFlipped: Boolean = false,
        ): BoardUiState = BoardUiState(
            pieces = position.toPieceCodeList(),
            isFlipped = isFlipped,
            sideToMove = position.sideToMove,
        )
    }
}

/**
 * Maps a `:core:chess` [Piece] to a `:core:skins` [PieceCode].
 */
fun Piece.toPieceCode(): PieceCode = when (this) {
    Piece.WHITE_PAWN -> PieceCode.WP
    Piece.WHITE_KNIGHT -> PieceCode.WN
    Piece.WHITE_BISHOP -> PieceCode.WB
    Piece.WHITE_ROOK -> PieceCode.WR
    Piece.WHITE_QUEEN -> PieceCode.WQ
    Piece.WHITE_KING -> PieceCode.WK
    Piece.BLACK_PAWN -> PieceCode.BP
    Piece.BLACK_KNIGHT -> PieceCode.BN
    Piece.BLACK_BISHOP -> PieceCode.BB
    Piece.BLACK_ROOK -> PieceCode.BR
    Piece.BLACK_QUEEN -> PieceCode.BQ
    Piece.BLACK_KING -> PieceCode.BK
}

/**
 * Maps a `:core:skins` [PieceCode] to its `:core:chess` [PieceType].
 */
fun PieceCode.toPieceType(): PieceType = when (this) {
    PieceCode.WP, PieceCode.BP -> PieceType.PAWN
    PieceCode.WN, PieceCode.BN -> PieceType.KNIGHT
    PieceCode.WB, PieceCode.BB -> PieceType.BISHOP
    PieceCode.WR, PieceCode.BR -> PieceType.ROOK
    PieceCode.WQ, PieceCode.BQ -> PieceType.QUEEN
    PieceCode.WK, PieceCode.BK -> PieceType.KING
}

/**
 * Extracts a 64-element [ImmutableList] of [PieceCode?] from a [Position] (LERF a1=0..h8=63).
 */
fun Position.toPieceCodeList(): ImmutableList<PieceCode?> =
    List(Square.COUNT) { sq -> pieceOrNull(sq)?.toPieceCode() }.toImmutableList()
