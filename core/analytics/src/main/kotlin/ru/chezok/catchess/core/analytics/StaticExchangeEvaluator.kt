package ru.chezok.catchess.core.analytics

import ru.chezok.catchess.core.chess.Color
import ru.chezok.catchess.core.chess.Move
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.chess.Position
import kotlin.math.max

/**
 * Exact Static Exchange Evaluation (SEE) with:
 * - Least Valuable Piece (LVP) ordering;
 * - X-ray attacker discovery via local occupancy updates;
 * - Absolute pin filtering (including pins along vs off the exchange ray);
 * - En passant capture removal;
 * - Pawn promotion bonus on rank 1 / 8;
 * - Full negamax gain[] fold without risky early cutoffs.
 */
class StaticExchangeEvaluator {

    companion object {
        const val VAL_PAWN = 100
        const val VAL_KNIGHT = 320
        const val VAL_BISHOP = 330
        const val VAL_ROOK = 500
        const val VAL_QUEEN = 900
        const val VAL_KING = 20_000

        const val SACRIFICE_CAPTURE_THRESHOLD = -50
        const val SACRIFICE_QUIET_THRESHOLD = -250

        private val ORDERED_TYPES = arrayOf(
            PieceType.PAWN,
            PieceType.KNIGHT,
            PieceType.BISHOP,
            PieceType.ROOK,
            PieceType.QUEEN,
            PieceType.KING
        )

        fun pieceValue(type: PieceType): Int = when (type) {
            PieceType.PAWN -> VAL_PAWN
            PieceType.KNIGHT -> VAL_KNIGHT
            PieceType.BISHOP -> VAL_BISHOP
            PieceType.ROOK -> VAL_ROOK
            PieceType.QUEEN -> VAL_QUEEN
            PieceType.KING -> VAL_KING
        }
    }

    /**
     * Evaluates the net material balance (in centipawns) of optimal mutual captures on [move.to].
     */
    fun evaluate(position: Position, move: Move): Int {
        val board = AnalyticsBoard.fromPosition(position)
        return evaluateBoard(
            board = board,
            from = move.from,
            to = move.to,
            isEnPassant = move.isEnPassant,
            promotion = move.promotionType
        )
    }

    /**
     * Returns true if the piece on [square] in [positionAfter] is undefended, attacked by at least
     * one opposing piece, and the best capture on [square] wins at least a pawn (SEE >= 100).
     */
    fun isHangingAfterMove(positionAfter: Position, square: Int): Boolean {
        val board = AnalyticsBoard.fromPosition(positionAfter)
        return isHangingOnBoard(board, square)
    }

    /**
     * Returns true if [move] is a real material sacrifice based on [seeValue] (for captures / direct
     * exchanges) or leaves a non-pawn piece exposed after a quiet move (SEE <= -250).
     */
    fun isSacrifice(positionBefore: Position, move: Move, seeValue: Int): Boolean {
        if (move.isCapture && seeValue >= 0) return false
        if (seeValue < SACRIFICE_CAPTURE_THRESHOLD) return true
        if (!move.isCapture) {
            val exposed = evaluateQuietExposed(positionBefore, move)
            return exposed <= SACRIFICE_QUIET_THRESHOLD
        }
        return false
    }

    /**
     * Evaluates how much material the moved piece could lose immediately on [move.to] if left
     * en prise after a quiet move (negative values indicate material loss for the mover).
     */
    fun evaluateQuietExposed(positionBefore: Position, move: Move): Int {
        val boardBefore = AnalyticsBoard.fromPosition(positionBefore)
        return evaluateQuietExposedOnBoard(
            boardBefore = boardBefore,
            from = move.from,
            to = move.to,
            promotion = move.promotionType
        )
    }

    internal fun evaluateQuietExposedOnBoard(
        boardBefore: AnalyticsBoard,
        from: Int,
        to: Int,
        promotion: PieceType? = null
    ): Int {
        val mover = boardBefore.pieceColorAt(from) ?: return 0
        val after = boardBefore.withMoveApplied(from, to, isEnPassant = false, promotion = promotion)
        val bestOppSee = bestCaptureSeeOnSquare(after, to, mover.opposite())
        return if (bestOppSee > 0) -bestOppSee else 0
    }

    internal fun isHangingOnBoard(board: AnalyticsBoard, square: Int): Boolean {
        val (ownerColor, ownerType) = board.pieceAt(square) ?: return false
        if (ownerType == PieceType.KING) return false
        val opp = ownerColor.opposite()
        val attackers = BitboardGeometry.attackersTo(board, square, opp)
        if (attackers == 0L) return false
        val defenders = BitboardGeometry.attackersTo(board, square, ownerColor)
        if (defenders != 0L) return false
        return bestCaptureSeeOnSquare(board, square, opp) >= VAL_PAWN
    }

    internal fun bestCaptureSeeOnSquare(
        board: AnalyticsBoard,
        targetSquare: Int,
        attackerSide: Color
    ): Int {
        val lvp = getLeastValuablePiece(
            board = board,
            target = targetSquare,
            side = attackerSide,
            occupied = board.occupancyAll,
            removedMask = 0L
        ) ?: return 0
        if (lvp.second == PieceType.KING) {
            val oppHasAttacker = getLeastValuablePiece(
                board = board,
                target = targetSquare,
                side = attackerSide.opposite(),
                occupied = board.occupancyAll xor (1L shl lvp.first),
                removedMask = 1L shl lvp.first
            ) != null
            if (oppHasAttacker) return 0
        }
        return evaluateBoard(
            board = board,
            from = lvp.first,
            to = targetSquare,
            isEnPassant = false,
            promotion = if (lvp.second == PieceType.PAWN && isPromotionRank(targetSquare)) {
                PieceType.QUEEN
            } else {
                null
            }
        )
    }

    internal fun evaluateBoard(
        board: AnalyticsBoard,
        from: Int,
        to: Int,
        isEnPassant: Boolean = false,
        promotion: PieceType? = null
    ): Int {
        val (moverColor, attackerType) = board.pieceAt(from) ?: return 0

        val gain = IntArray(32)
        var depth = 0
        var occupied = board.occupancyAll
        var removedMask = 0L

        val initialVictimVal = if (isEnPassant) {
            val capturedSq = if (moverColor == Color.WHITE) to - 8 else to + 8
            occupied = occupied xor (1L shl capturedSq)
            removedMask = removedMask or (1L shl capturedSq)
            VAL_PAWN
        } else {
            board.pieceTypeAt(to)?.let { pieceValue(it) } ?: 0
        }

        val promoBonus0 = if (promotion != null) pieceValue(promotion) - VAL_PAWN else 0
        gain[0] = initialVictimVal + promoBonus0

        var pieceOnTargetVal = if (promotion != null) pieceValue(promotion) else pieceValue(attackerType)

        // Remove the moving attacker from its origin square to reveal any X-ray sliders behind it.
        occupied = occupied xor (1L shl from)
        removedMask = removedMask or (1L shl from)
        occupied = occupied or (1L shl to)

        var sideToMove = moverColor.opposite()
        val promoRank = isPromotionRank(to)

        while (depth < 31) {
            val lvp = getLeastValuablePiece(
                board = board,
                target = to,
                side = sideToMove,
                occupied = occupied,
                removedMask = removedMask
            ) ?: break

            val lvpSq = lvp.first
            val lvpType = lvp.second

            // King may only recapture if opponent has zero remaining legal attackers on target.
            if (lvpType == PieceType.KING) {
                val oppHasAttacker = getLeastValuablePiece(
                    board = board,
                    target = to,
                    side = sideToMove.opposite(),
                    occupied = occupied xor (1L shl lvpSq),
                    removedMask = removedMask or (1L shl lvpSq)
                ) != null
                if (oppHasAttacker) break
            }

            depth++
            val promoBonus = if (lvpType == PieceType.PAWN && promoRank) {
                VAL_QUEEN - VAL_PAWN
            } else {
                0
            }

            gain[depth] = pieceOnTargetVal - gain[depth - 1] + promoBonus
            pieceOnTargetVal = if (promoBonus > 0) VAL_QUEEN else pieceValue(lvpType)
            occupied = occupied xor (1L shl lvpSq)
            removedMask = removedMask or (1L shl lvpSq)
            sideToMove = sideToMove.opposite()
        }

        // Full negamax fold: either side may stop exchanging when further capture is unfavorable.
        for (i in depth - 1 downTo 0) {
            gain[i] = -max(-gain[i], gain[i + 1])
        }

        return gain[0]
    }

    private fun getLeastValuablePiece(
        board: AnalyticsBoard,
        target: Int,
        side: Color,
        occupied: Long,
        removedMask: Long
    ): Pair<Int, PieceType>? {
        val attackers = BitboardGeometry.attackersTo(board, target, side, occupied, removedMask)
        if (attackers == 0L) return null

        val alive = removedMask.inv()
        for (type in ORDERED_TYPES) {
            var candidates = attackers and board.pieces(side, type) and alive
            while (candidates != 0L) {
                val sq = java.lang.Long.numberOfTrailingZeros(candidates)
                candidates = candidates and (candidates - 1L)
                if (type != PieceType.KING &&
                    BitboardGeometry.isAbsolutelyPinnedOffRay(board, sq, target, side, occupied, removedMask)
                ) {
                    continue
                }
                return sq to type
            }
        }
        return null
    }

    private fun isPromotionRank(square: Int): Boolean {
        val rank = square ushr 3
        return rank == 0 || rank == 7
    }
}
