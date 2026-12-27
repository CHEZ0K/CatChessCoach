package ru.chezok.catchess.core.analytics

import ru.chezok.catchess.core.chess.Color
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.chess.Position

/**
 * Pure 64-bit bitboard representation and geometry helpers used internally by
 * [StaticExchangeEvaluator] and [TacticalMotifDetector].
 *
 * Piece indexing follows doc 05: 0..5 White (P, N, B, R, Q, K), 6..11 Black (p, n, b, r, q, k).
 * Square indexing follows LERF: a1 = 0, h1 = 7, a8 = 56, h8 = 63.
 */
internal data class AnalyticsBoard(
    val pieceBB: LongArray,
    val occupancyAll: Long,
    val sideToMove: Color
) {
    fun pieceIndex(color: Color, type: PieceType): Int = color.code * 6 + type.code

    fun pieces(color: Color, type: PieceType): Long = pieceBB[pieceIndex(color, type)]

    fun occupancy(color: Color): Long {
        val base = color.code * 6
        return pieceBB[base] or pieceBB[base + 1] or pieceBB[base + 2] or
            pieceBB[base + 3] or pieceBB[base + 4] or pieceBB[base + 5]
    }

    fun pieceTypeAt(square: Int): PieceType? {
        val bit = 1L shl square
        if ((occupancyAll and bit) == 0L) return null
        for (i in 0 until 12) {
            if ((pieceBB[i] and bit) != 0L) return PieceType.entries[i % 6]
        }
        return null
    }

    fun pieceColorAt(square: Int): Color? {
        val bit = 1L shl square
        if ((occupancyAll and bit) == 0L) return null
        for (i in 0 until 6) {
            if ((pieceBB[i] and bit) != 0L) return Color.WHITE
        }
        for (i in 6 until 12) {
            if ((pieceBB[i] and bit) != 0L) return Color.BLACK
        }
        return null
    }

    fun pieceAt(square: Int): Pair<Color, PieceType>? {
        val bit = 1L shl square
        if ((occupancyAll and bit) == 0L) return null
        for (i in 0 until 12) {
            if ((pieceBB[i] and bit) != 0L) {
                val color = if (i < 6) Color.WHITE else Color.BLACK
                return color to PieceType.entries[i % 6]
            }
        }
        return null
    }

    fun kingSquare(color: Color): Int {
        val bb = pieces(color, PieceType.KING)
        return if (bb == 0L) -1 else java.lang.Long.numberOfTrailingZeros(bb)
    }

    fun withMoveApplied(from: Int, to: Int, isEnPassant: Boolean, promotion: PieceType?): AnalyticsBoard {
        val nextBB = pieceBB.copyOf()
        val fromBit = 1L shl from
        val toBit = 1L shl to
        var movingIdx = -1
        for (i in 0 until 12) {
            if ((nextBB[i] and fromBit) != 0L) {
                movingIdx = i
                nextBB[i] = nextBB[i] xor fromBit
            } else if ((nextBB[i] and toBit) != 0L) {
                nextBB[i] = nextBB[i] xor toBit
            }
        }
        if (isEnPassant && movingIdx != -1) {
            val mover = if (movingIdx < 6) Color.WHITE else Color.BLACK
            val capturedSq = if (mover == Color.WHITE) to - 8 else to + 8
            val capturedPawnIdx = pieceIndex(mover.opposite(), PieceType.PAWN)
            nextBB[capturedPawnIdx] = nextBB[capturedPawnIdx] and (1L shl capturedSq).inv()
        }
        if (movingIdx != -1) {
            val mover = if (movingIdx < 6) Color.WHITE else Color.BLACK
            val targetIdx = if (promotion != null) pieceIndex(mover, promotion) else movingIdx
            nextBB[targetIdx] = nextBB[targetIdx] or toBit
        }
        var occ = 0L
        for (bb in nextBB) occ = occ or bb
        return AnalyticsBoard(nextBB, occ, sideToMove.opposite())
    }

    fun withoutSquare(square: Int): AnalyticsBoard {
        val nextBB = pieceBB.copyOf()
        val inv = (1L shl square).inv()
        var occ = 0L
        for (i in 0 until 12) {
            nextBB[i] = nextBB[i] and inv
            occ = occ or nextBB[i]
        }
        return AnalyticsBoard(nextBB, occ, sideToMove)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AnalyticsBoard) return false
        return pieceBB.contentEquals(other.pieceBB) &&
            occupancyAll == other.occupancyAll &&
            sideToMove == other.sideToMove
    }

    override fun hashCode(): Int {
        var result = pieceBB.contentHashCode()
        result = 31 * result + occupancyAll.hashCode()
        result = 31 * result + sideToMove.hashCode()
        return result
    }

    companion object {
        fun fromPosition(position: Position): AnalyticsBoard {
            val bb = position.pieceBitboards.copyOf()
            var occ = 0L
            for (v in bb) occ = occ or v
            return AnalyticsBoard(
                pieceBB = bb,
                occupancyAll = occ,
                sideToMove = position.sideToMove
            )
        }

        /**
         * Builds an [AnalyticsBoard] from FEN placement and side-to-move fields.
         * Used in tests and standalone motif/SEE evaluation.
         */
        fun fromFen(fen: String): AnalyticsBoard {
            val parts = fen.trim().split(Regex("\\s+"))
            require(parts.size >= 2) { "Invalid FEN: $fen" }
            val bb = LongArray(12)
            val ranks = parts[0].split('/')
            require(ranks.size == 8) { "FEN must have 8 ranks: $fen" }
            for (rIdx in 0 until 8) {
                val rank = 7 - rIdx
                var file = 0
                for (ch in ranks[rIdx]) {
                    if (ch in '1'..'8') {
                        file += (ch - '0')
                    } else {
                        val pieceIdx = when (ch) {
                            'P' -> 0
                            'N' -> 1
                            'B' -> 2
                            'R' -> 3
                            'Q' -> 4
                            'K' -> 5
                            'p' -> 6
                            'n' -> 7
                            'b' -> 8
                            'r' -> 9
                            'q' -> 10
                            'k' -> 11
                            else -> error("Invalid FEN piece char '$ch' in $fen")
                        }
                        val sq = rank * 8 + file
                        bb[pieceIdx] = bb[pieceIdx] or (1L shl sq)
                        file++
                    }
                }
                require(file == 8) { "FEN rank length != 8 in $fen" }
            }
            val side = if (parts[1] == "w") Color.WHITE else Color.BLACK
            var occ = 0L
            for (v in bb) occ = occ or v
            return AnalyticsBoard(bb, occ, side)
        }
    }
}

/**
 * Stateless chess geometry lookup tables and ray-based sliding attack helpers.
 */
internal object BitboardGeometry {

    val KNIGHT_ATTACKS = LongArray(64)
    val KING_ATTACKS = LongArray(64)
    val PAWN_ATTACKS = Array(2) { LongArray(64) }
    val BETWEEN_BB = Array(64) { LongArray(64) }
    val LINE_BB = Array(64) { LongArray(64) }

    val CENTER_SQUARES = intArrayOf(
        squareOf('d', 4),
        squareOf('e', 4),
        squareOf('d', 5),
        squareOf('e', 5)
    )

    private val KNIGHT_DIRS = arrayOf(
        -2 to -1, -2 to 1, -1 to -2, -1 to 2,
        1 to -2, 1 to 2, 2 to -1, 2 to 1
    )
    private val KING_DIRS = arrayOf(
        -1 to -1, -1 to 0, -1 to 1,
        0 to -1, 0 to 1,
        1 to -1, 1 to 0, 1 to 1
    )
    private val BISHOP_DIRS = arrayOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
    private val ROOK_DIRS = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    init {
        for (sq in 0 until 64) {
            val r = sq ushr 3
            val f = sq and 7

            var kAtt = 0L
            for ((dr, df) in KNIGHT_DIRS) {
                val nr = r + dr
                val nf = f + df
                if (nr in 0..7 && nf in 0..7) kAtt = kAtt or (1L shl (nr * 8 + nf))
            }
            KNIGHT_ATTACKS[sq] = kAtt

            var kgAtt = 0L
            for ((dr, df) in KING_DIRS) {
                val nr = r + dr
                val nf = f + df
                if (nr in 0..7 && nf in 0..7) kgAtt = kgAtt or (1L shl (nr * 8 + nf))
            }
            KING_ATTACKS[sq] = kgAtt

            var wpAtt = 0L
            if (r + 1 <= 7) {
                if (f - 1 >= 0) wpAtt = wpAtt or (1L shl ((r + 1) * 8 + (f - 1)))
                if (f + 1 <= 7) wpAtt = wpAtt or (1L shl ((r + 1) * 8 + (f + 1)))
            }
            PAWN_ATTACKS[Color.WHITE.code][sq] = wpAtt

            var bpAtt = 0L
            if (r - 1 >= 0) {
                if (f - 1 >= 0) bpAtt = bpAtt or (1L shl ((r - 1) * 8 + (f - 1)))
                if (f + 1 <= 7) bpAtt = bpAtt or (1L shl ((r - 1) * 8 + (f + 1)))
            }
            PAWN_ATTACKS[Color.BLACK.code][sq] = bpAtt
        }

        for (a in 0 until 64) {
            val ra = a ushr 3
            val fa = a and 7
            for (b in 0 until 64) {
                if (a == b) continue
                val rb = b ushr 3
                val fb = b and 7
                val dr = rb - ra
                val df = fb - fa
                val isOrtho = (dr == 0 || df == 0)
                val isDiag = (kotlin.math.abs(dr) == kotlin.math.abs(df))
                if (!isOrtho && !isDiag) continue

                val stepR = dr.compareTo(0)
                val stepF = df.compareTo(0)

                var between = 0L
                var cr = ra + stepR
                var cf = fa + stepF
                while (cr != rb || cf != fb) {
                    between = between or (1L shl (cr * 8 + cf))
                    cr += stepR
                    cf += stepF
                }
                BETWEEN_BB[a][b] = between

                var line = (1L shl a) or (1L shl b) or between
                var nr = ra - stepR
                var nf = fa - stepF
                while (nr in 0..7 && nf in 0..7) {
                    line = line or (1L shl (nr * 8 + nf))
                    nr -= stepR
                    nf -= stepF
                }
                nr = rb + stepR
                nf = fb + stepF
                while (nr in 0..7 && nf in 0..7) {
                    line = line or (1L shl (nr * 8 + nf))
                    nr += stepR
                    nf += stepF
                }
                LINE_BB[a][b] = line
            }
        }
    }

    fun squareOf(file: Char, rank: Int): Int = (rank - 1) * 8 + (file - 'a')

    fun squareName(square: Int): String = "${'a' + (square and 7)}${'1' + (square ushr 3)}"

    fun parseSquare(name: String): Int {
        require(name.length == 2) { "Invalid square name: $name" }
        val f = name[0] - 'a'
        val r = name[1] - '1'
        require(f in 0..7 && r in 0..7) { "Invalid square name: $name" }
        return r * 8 + f
    }

    fun bishopAttacks(sq: Int, occupancy: Long): Long = rayAttacks(sq, occupancy, BISHOP_DIRS)

    fun rookAttacks(sq: Int, occupancy: Long): Long = rayAttacks(sq, occupancy, ROOK_DIRS)

    fun queenAttacks(sq: Int, occupancy: Long): Long = bishopAttacks(sq, occupancy) or rookAttacks(sq, occupancy)

    fun attacksFrom(sq: Int, type: PieceType, color: Color, occupancy: Long): Long = when (type) {
        PieceType.PAWN -> PAWN_ATTACKS[color.code][sq]
        PieceType.KNIGHT -> KNIGHT_ATTACKS[sq]
        PieceType.BISHOP -> bishopAttacks(sq, occupancy)
        PieceType.ROOK -> rookAttacks(sq, occupancy)
        PieceType.QUEEN -> queenAttacks(sq, occupancy)
        PieceType.KING -> KING_ATTACKS[sq]
    }

    private fun rayAttacks(sq: Int, occupancy: Long, dirs: Array<Pair<Int, Int>>): Long {
        val r = sq ushr 3
        val f = sq and 7
        var mask = 0L
        for ((dr, df) in dirs) {
            var nr = r + dr
            var nf = f + df
            while (nr in 0..7 && nf in 0..7) {
                val bit = 1L shl (nr * 8 + nf)
                mask = mask or bit
                if ((occupancy and bit) != 0L) break
                nr += dr
                nf += df
            }
        }
        return mask
    }

    /**
     * Bitboard of all pieces belonging to [byColor] currently attacking [target] under [occupancy].
     */
    fun attackersTo(
        board: AnalyticsBoard,
        target: Int,
        byColor: Color,
        occupancy: Long = board.occupancyAll,
        removedMask: Long = 0L
    ): Long {
        val alive = removedMask.inv()
        val pawns = board.pieces(byColor, PieceType.PAWN) and alive
        val knights = board.pieces(byColor, PieceType.KNIGHT) and alive
        val bishops = board.pieces(byColor, PieceType.BISHOP) and alive
        val rooks = board.pieces(byColor, PieceType.ROOK) and alive
        val queens = board.pieces(byColor, PieceType.QUEEN) and alive
        val king = board.pieces(byColor, PieceType.KING) and alive

        val oppPawnAtt = PAWN_ATTACKS[byColor.opposite().code][target]
        return (oppPawnAtt and pawns) or
            (KNIGHT_ATTACKS[target] and knights) or
            (KING_ATTACKS[target] and king) or
            (bishopAttacks(target, occupancy) and (bishops or queens)) or
            (rookAttacks(target, occupancy) and (rooks or queens))
    }

    /**
     * Returns true if the piece at [pieceSq] (belonging to [color]) is absolutely pinned to its
     * own king along a ray that does NOT coincide with the ray to [targetSq].
     */
    fun isAbsolutelyPinnedOffRay(
        board: AnalyticsBoard,
        pieceSq: Int,
        targetSq: Int,
        color: Color,
        occupancy: Long,
        removedMask: Long = 0L
    ): Boolean {
        val kingSq = board.kingSquare(color)
        if (kingSq == -1 || pieceSq == kingSq) return false
        val kingLine = LINE_BB[kingSq][pieceSq]
        if (kingLine == 0L) return false
        // Moving along the pin ray itself keeps the king shielded.
        if ((kingLine and (1L shl targetSq)) != 0L) return false
        // Another blocker between king and piece means this piece is not the sole shield.
        if ((BETWEEN_BB[kingSq][pieceSq] and occupancy) != 0L) return false

        val opp = color.opposite()
        val alive = removedMask.inv()
        val isOrtho = (kingSq ushr 3 == pieceSq ushr 3) || ((kingSq and 7) == (pieceSq and 7))
        val occWithoutPiece = occupancy xor (1L shl pieceSq)
        val sliders = if (isOrtho) {
            (board.pieces(opp, PieceType.ROOK) or board.pieces(opp, PieceType.QUEEN)) and alive
        } else {
            (board.pieces(opp, PieceType.BISHOP) or board.pieces(opp, PieceType.QUEEN)) and alive
        }
        val rayAttacks = if (isOrtho) {
            rookAttacks(kingSq, occWithoutPiece)
        } else {
            bishopAttacks(kingSq, occWithoutPiece)
        }
        return (rayAttacks and sliders and kingLine) != 0L
    }

    /**
     * Walks outward from [fromSq] in direction ([stepR], [stepF]) and returns the first occupied square
     * under [occupancy], or -1 if the board edge is reached first.
     */
    fun firstBlockerOnRay(fromSq: Int, stepR: Int, stepF: Int, occupancy: Long): Int {
        var r = (fromSq ushr 3) + stepR
        var f = (fromSq and 7) + stepF
        while (r in 0..7 && f in 0..7) {
            val sq = r * 8 + f
            if ((occupancy and (1L shl sq)) != 0L) return sq
            r += stepR
            f += stepF
        }
        return -1
    }
}
