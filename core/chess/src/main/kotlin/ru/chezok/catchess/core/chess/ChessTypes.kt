package ru.chezok.catchess.core.chess

import kotlinx.serialization.Serializable

/**
 * Side to move or piece color.
 */
enum class Color(val code: Int, val fenChar: Char) {
    WHITE(0, 'w'),
    BLACK(1, 'b');

    fun opposite(): Color = if (this == WHITE) BLACK else WHITE

    companion object {
        fun fromCode(code: Int): Color = if (code == 0) WHITE else BLACK

        fun fromFenChar(ch: Char): Color? = when (ch) {
            'w' -> WHITE
            'b' -> BLACK
            else -> null
        }
    }
}

/**
 * Chess piece type without color.
 */
enum class PieceType(val code: Int, val symbol: Char, val materialValue: Int) {
    PAWN(0, 'P', 1),
    KNIGHT(1, 'N', 3),
    BISHOP(2, 'B', 3),
    ROOK(3, 'R', 5),
    QUEEN(4, 'Q', 9),
    KING(5, 'K', 0);

    companion object {
        private val BY_CODE: Array<PieceType> = entries.toTypedArray()

        fun fromCode(code: Int): PieceType = BY_CODE[code]

        fun fromSymbol(ch: Char): PieceType? = when (ch.uppercaseChar()) {
            'P' -> PAWN
            'N' -> KNIGHT
            'B' -> BISHOP
            'R' -> ROOK
            'Q' -> QUEEN
            'K' -> KING
            else -> null
        }
    }
}

/**
 * All 12 colored chess pieces. Codes 0..5 are white (P..K), 6..11 are black (p..k).
 */
enum class Piece(val code: Int, val color: Color, val type: PieceType, val fenChar: Char) {
    WHITE_PAWN(0, Color.WHITE, PieceType.PAWN, 'P'),
    WHITE_KNIGHT(1, Color.WHITE, PieceType.KNIGHT, 'N'),
    WHITE_BISHOP(2, Color.WHITE, PieceType.BISHOP, 'B'),
    WHITE_ROOK(3, Color.WHITE, PieceType.ROOK, 'R'),
    WHITE_QUEEN(4, Color.WHITE, PieceType.QUEEN, 'Q'),
    WHITE_KING(5, Color.WHITE, PieceType.KING, 'K'),
    BLACK_PAWN(6, Color.BLACK, PieceType.PAWN, 'p'),
    BLACK_KNIGHT(7, Color.BLACK, PieceType.KNIGHT, 'n'),
    BLACK_BISHOP(8, Color.BLACK, PieceType.BISHOP, 'b'),
    BLACK_ROOK(9, Color.BLACK, PieceType.ROOK, 'r'),
    BLACK_QUEEN(10, Color.BLACK, PieceType.QUEEN, 'q'),
    BLACK_KING(11, Color.BLACK, PieceType.KING, 'k');

    companion object {
        const val NONE: Int = -1
        const val COUNT: Int = 12
        private val BY_CODE: Array<Piece> = entries.toTypedArray()

        fun of(color: Color, type: PieceType): Piece = BY_CODE[color.code * 6 + type.code]

        fun codeOf(colorCode: Int, typeCode: Int): Int = colorCode * 6 + typeCode

        fun fromCode(code: Int): Piece = BY_CODE[code]

        fun fromCodeOrNull(code: Int): Piece? = if (code in 0 until COUNT) BY_CODE[code] else null

        fun fromFenChar(ch: Char): Piece? = when (ch) {
            'P' -> WHITE_PAWN
            'N' -> WHITE_KNIGHT
            'B' -> WHITE_BISHOP
            'R' -> WHITE_ROOK
            'Q' -> WHITE_QUEEN
            'K' -> WHITE_KING
            'p' -> BLACK_PAWN
            'n' -> BLACK_KNIGHT
            'b' -> BLACK_BISHOP
            'r' -> BLACK_ROOK
            'q' -> BLACK_QUEEN
            'k' -> BLACK_KING
            else -> null
        }
    }
}

/**
 * Board square indexed using Little-Endian Rank-File (LERF): a1 = 0, h1 = 7, a8 = 56, h8 = 63.
 */
@JvmInline
value class Square(val index: Int) {
    val file: Int get() = index and 7
    val rank: Int get() = index ushr 3
    val bit: Long get() = 1L shl index
    val isLightSquare: Boolean get() = isLight(index)
    val name: String get() = nameOf(index)

    override fun toString(): String = if (isValid(index)) name else "none"

    companion object {
        const val NONE: Int = -1
        const val COUNT: Int = 64

        const val A1 = 0
        const val B1 = 1
        const val C1 = 2
        const val D1 = 3
        const val E1 = 4
        const val F1 = 5
        const val G1 = 6
        const val H1 = 7

        const val A8 = 56
        const val B8 = 57
        const val C8 = 58
        const val D8 = 59
        const val E8 = 60
        const val F8 = 61
        const val G8 = 62
        const val H8 = 63

        fun isValid(index: Int): Boolean = index in 0 until COUNT

        fun fileOf(index: Int): Int = index and 7

        fun rankOf(index: Int): Int = index ushr 3

        fun indexOf(file: Int, rank: Int): Int = (rank shl 3) or file

        fun isLight(index: Int): Boolean = (((index and 7) + (index ushr 3)) and 1) == 1

        fun fromFileRank(file: Int, rank: Int): Square {
            require(file in 0..7 && rank in 0..7) { "Invalid file/rank: ($file, $rank)" }
            return Square(indexOf(file, rank))
        }

        fun indexFromName(name: String): Int {
            if (name.length != 2) return NONE
            val f = name[0].lowercaseChar() - 'a'
            val r = name[1] - '1'
            if (f !in 0..7 || r !in 0..7) return NONE
            return indexOf(f, r)
        }

        fun fromName(name: String): Square? {
            val idx = indexFromName(name)
            return if (idx == NONE) null else Square(idx)
        }

        fun nameOf(index: Int): String {
            require(isValid(index)) { "Invalid square index: $index" }
            val f = ('a' + (index and 7))
            val r = ('1' + (index ushr 3))
            return "$f$r"
        }
    }
}

/**
 * Coarse game phase classification.
 */
@Serializable
enum class GamePhase {
    OPENING,
    MIDDLEGAME,
    ENDGAME
}

/**
 * Reason for a drawn game or claimable draw.
 */
enum class DrawReason {
    NONE,
    STALEMATE,
    FIFTY_MOVE,
    THREEFOLD_REPETITION,
    INSUFFICIENT_MATERIAL,
    SEVENTY_FIVE_MOVE,
    FIVEFOLD_REPETITION
}

/**
 * PGN termination marker.
 */
enum class GameTermination(val pgnToken: String) {
    ONGOING("*"),
    WHITE_WINS("1-0"),
    BLACK_WINS("0-1"),
    DRAW("1/2-1/2");

    companion object {
        fun fromPgnResult(token: String): GameTermination = when (token.trim()) {
            "1-0" -> WHITE_WINS
            "0-1" -> BLACK_WINS
            "1/2-1/2" -> DRAW
            else -> ONGOING
        }
    }
}

/**
 * Compact 32-bit packed chess move.
 *
 * Bit layout (28 bits used, non-negative for all valid moves):
 * - bits 0..5   (6): from square (0..63)
 * - bits 6..11  (6): to square (0..63)
 * - bits 12..15 (4): moving piece code (0..11)
 * - bits 16..19 (4): captured piece code (0..11, or 15 if none)
 * - bits 20..23 (4): promotion piece type code (1..4, or 15 if none)
 * - bits 24..27 (4): flags (NORMAL, CAPTURE, EP, CASTLE_KING, CASTLE_QUEEN, DOUBLE_PUSH)
 */
@JvmInline
value class Move(val raw: Int) {
    val from: Int get() = raw and 0x3F
    val to: Int get() = (raw ushr 6) and 0x3F
    val fromSquare: Square get() = Square(from)
    val toSquare: Square get() = Square(to)
    val pieceCode: Int get() = (raw ushr 12) and 0x0F
    val piece: Piece get() = Piece.fromCode(pieceCode)
    val capturedCode: Int get() = (raw ushr 16) and 0x0F
    val capturedPiece: Piece? get() = if (capturedCode == NO_PIECE) null else Piece.fromCodeOrNull(capturedCode)
    val promoCode: Int get() = (raw ushr 20) and 0x0F
    val promotionType: PieceType? get() = if (promoCode == NO_PROMO) null else PieceType.fromCode(promoCode)
    val flags: Int get() = (raw ushr 24) and 0x0F

    val isCapture: Boolean get() = flags == FLAG_CAPTURE || flags == FLAG_EP
    val isEnPassant: Boolean get() = flags == FLAG_EP
    val isCastleKing: Boolean get() = flags == FLAG_CASTLE_KING
    val isCastleQueen: Boolean get() = flags == FLAG_CASTLE_QUEEN
    val isCastle: Boolean get() = flags == FLAG_CASTLE_KING || flags == FLAG_CASTLE_QUEEN
    val isDoublePush: Boolean get() = flags == FLAG_DOUBLE_PUSH
    val isPromotion: Boolean get() = promoCode != NO_PROMO
    val isValid: Boolean get() = raw >= 0

    fun toUci(): String = buildString(5) {
        append('a' + (from and 7))
        append('1' + (from ushr 3))
        append('a' + (to and 7))
        append('1' + (to ushr 3))
        val p = promoCode
        if (p != NO_PROMO) {
            append(PieceType.fromCode(p).symbol.lowercaseChar())
        }
    }

    override fun toString(): String = if (isValid) toUci() else "none"

    companion object {
        const val NO_PIECE: Int = 15
        const val NO_PROMO: Int = 15

        const val FLAG_NORMAL: Int = 0
        const val FLAG_CAPTURE: Int = 1
        const val FLAG_EP: Int = 2
        const val FLAG_CASTLE_KING: Int = 3
        const val FLAG_CASTLE_QUEEN: Int = 4
        const val FLAG_DOUBLE_PUSH: Int = 5

        val NONE: Move = Move(-1)

        fun pack(
            from: Int,
            to: Int,
            piece: Int,
            captured: Int = NO_PIECE,
            promo: Int = NO_PROMO,
            flags: Int = FLAG_NORMAL
        ): Move = Move(
            (from and 0x3F) or
                ((to and 0x3F) shl 6) or
                ((piece and 0x0F) shl 12) or
                ((captured and 0x0F) shl 16) or
                ((promo and 0x0F) shl 20) or
                ((flags and 0x0F) shl 24)
        )
    }
}

/**
 * Irreversible position state saved during makeMove for fast, allocation-free unmakeMove.
 */
class UndoState(
    var castlingRights: Int = 0,
    var enPassantSquare: Int = Square.NONE,
    var legalEpFile: Int = -1,
    var halfMoveClock: Int = 0,
    var fullMoveNumber: Int = 1,
    var capturedPiece: Int = Piece.NONE,
    var zobristHash: Long = 0L
)
