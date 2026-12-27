package ru.chezok.catchess.core.chess

/**
 * Strict 6-field FEN parser and serializer.
 */
object FenCodec {
    const val STARTPOS_FEN: String = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    /**
     * Parses a strict 6-field FEN string into a [Position].
     * Throws [IllegalArgumentException] if the FEN is malformed or illegal.
     */
    fun decode(fen: String): Position {
        val trimmed = fen.trim()
        require(trimmed.isNotEmpty()) { "FEN string is empty" }
        val fields = trimmed.split(Regex("\\s+"))
        require(fields.size == 6) { "FEN must have exactly 6 fields, found ${fields.size}: '$fen'" }

        val boardField = fields[0]
        val sideField = fields[1]
        val castlingField = fields[2]
        val epField = fields[3]
        val halfMoveField = fields[4]
        val fullMoveField = fields[5]

        val mailbox = ByteArray(Square.COUNT) { Piece.NONE.toByte() }
        val ranks = boardField.split('/')
        require(ranks.size == 8) { "FEN board must have 8 ranks, found ${ranks.size}" }

        var whiteKings = 0
        var blackKings = 0

        for (fenRankIdx in 0 until 8) {
            val rankStr = ranks[fenRankIdx]
            val rank = 7 - fenRankIdx
            var file = 0
            var lastWasDigit = false
            for (ch in rankStr) {
                if (ch in '1'..'8') {
                    require(!lastWasDigit) { "Consecutive digits in FEN rank: '$rankStr'" }
                    file += ch - '0'
                    lastWasDigit = true
                } else {
                    lastWasDigit = false
                    val piece = Piece.fromFenChar(ch)
                        ?: throw IllegalArgumentException("Invalid piece char '$ch' in FEN rank: '$rankStr'")
                    require(file < 8) { "Too many squares in FEN rank: '$rankStr'" }
                    if (piece.type == PieceType.PAWN) {
                        require(rank in 1..6) { "Pawn on invalid rank ${rank + 1} in FEN" }
                    } else if (piece == Piece.WHITE_KING) {
                        whiteKings++
                    } else if (piece == Piece.BLACK_KING) {
                        blackKings++
                    }
                    mailbox[Square.indexOf(file, rank)] = piece.code.toByte()
                    file++
                }
            }
            require(file == 8) { "FEN rank '$rankStr' sums to $file squares instead of 8" }
        }

        require(whiteKings == 1) { "FEN must contain exactly 1 white king, found $whiteKings" }
        require(blackKings == 1) { "FEN must contain exactly 1 black king, found $blackKings" }

        val sideToMove = when (sideField) {
            "w" -> Color.WHITE
            "b" -> Color.BLACK
            else -> throw IllegalArgumentException("Invalid side to move '$sideField' in FEN")
        }

        val castlingRights = parseCastlingRights(castlingField, mailbox)

        val enPassantSquare = parseEnPassantSquare(epField, sideToMove, mailbox)

        val halfMoveClock = halfMoveField.toIntOrNull()
            ?: throw IllegalArgumentException("Invalid halfmove clock '$halfMoveField' in FEN")
        require(halfMoveClock >= 0) { "Halfmove clock must be >= 0, found $halfMoveClock" }

        val fullMoveNumber = fullMoveField.toIntOrNull()
            ?: throw IllegalArgumentException("Invalid fullmove number '$fullMoveField' in FEN")
        require(fullMoveNumber >= 1) { "Fullmove number must be >= 1, found $fullMoveNumber" }

        val position = Position.fromParsed(
            mailbox = mailbox,
            sideToMove = sideToMove,
            castlingRights = castlingRights,
            enPassantSquare = enPassantSquare,
            halfMoveClock = halfMoveClock,
            fullMoveNumber = fullMoveNumber
        )

        // Side NOT to move cannot be in check (also rejects adjacent kings).
        require(!position.isInCheck(sideToMove.opposite())) {
            "Illegal FEN: non-moving side ${sideToMove.opposite()} is in check"
        }

        return position
    }

    /**
     * Parses a FEN string, returning null instead of throwing on invalid input.
     */
    fun decodeOrNull(fen: String): Position? = try {
        decode(fen)
    } catch (_: IllegalArgumentException) {
        null
    }

    /**
     * Serializes a [Position] into a canonical 6-field FEN string.
     */
    fun encode(position: Position): String = buildString(64) {
        appendBoardAndCoreFields(this, position, canonicalLegalEp = false)
        append(' ')
        append(position.halfMoveClock)
        append(' ')
        append(position.fullMoveNumber)
    }

    /**
     * Returns the first 4 FEN fields with en passant canonicalized to "-" when
     * no strictly legal en passant capture exists. Suitable for cache keys.
     */
    fun normalizeKey(position: Position): String = buildString(64) {
        appendBoardAndCoreFields(this, position, canonicalLegalEp = true)
    }

    /**
     * Parses a FEN string and returns its canonical 4-field key.
     */
    fun normalizeKey(fen: String): String = normalizeKey(decode(fen))

    private fun appendBoardAndCoreFields(
        sb: StringBuilder,
        position: Position,
        canonicalLegalEp: Boolean
    ) {
        for (rank in 7 downTo 0) {
            var emptyCount = 0
            for (file in 0 until 8) {
                val pieceCode = position.pieceAt(Square.indexOf(file, rank))
                if (pieceCode == Piece.NONE) {
                    emptyCount++
                } else {
                    if (emptyCount > 0) {
                        sb.append(emptyCount)
                        emptyCount = 0
                    }
                    sb.append(Piece.fromCode(pieceCode).fenChar)
                }
            }
            if (emptyCount > 0) {
                sb.append(emptyCount)
            }
            if (rank > 0) {
                sb.append('/')
            }
        }
        sb.append(' ')
        sb.append(position.sideToMove.fenChar)
        sb.append(' ')
        val cr = position.castlingRights
        if (cr == 0) {
            sb.append('-')
        } else {
            if ((cr and Position.CASTLE_WK) != 0) sb.append('K')
            if ((cr and Position.CASTLE_WQ) != 0) sb.append('Q')
            if ((cr and Position.CASTLE_BK) != 0) sb.append('k')
            if ((cr and Position.CASTLE_BQ) != 0) sb.append('q')
        }
        sb.append(' ')
        val showEp = if (canonicalLegalEp) {
            position.legalEpFile != -1 && position.enPassantSquare != Square.NONE
        } else {
            position.enPassantSquare != Square.NONE
        }
        if (showEp) {
            sb.append(Square.nameOf(position.enPassantSquare))
        } else {
            sb.append('-')
        }
    }

    private fun parseCastlingRights(field: String, mailbox: ByteArray): Int {
        if (field == "-") return 0
        require(field.length in 1..4) { "Invalid castling field '$field' in FEN" }
        var mask = 0
        var lastOrder = -1
        for (ch in field) {
            val (bit, order) = when (ch) {
                'K' -> Position.CASTLE_WK to 0
                'Q' -> Position.CASTLE_WQ to 1
                'k' -> Position.CASTLE_BK to 2
                'q' -> Position.CASTLE_BQ to 3
                else -> throw IllegalArgumentException("Invalid castling char '$ch' in FEN")
            }
            require((mask and bit) == 0) { "Duplicate castling char '$ch' in FEN" }
            require(order > lastOrder) { "Castling field '$field' must be in canonical KQkq order" }
            mask = mask or bit
            lastOrder = order
        }

        if ((mask and Position.CASTLE_WK) != 0) {
            require(mailbox[Square.E1].toInt() == Piece.WHITE_KING.code &&
                mailbox[Square.H1].toInt() == Piece.WHITE_ROOK.code) {
                "FEN has 'K' castling right but white king/rook not on e1/h1"
            }
        }
        if ((mask and Position.CASTLE_WQ) != 0) {
            require(mailbox[Square.E1].toInt() == Piece.WHITE_KING.code &&
                mailbox[Square.A1].toInt() == Piece.WHITE_ROOK.code) {
                "FEN has 'Q' castling right but white king/rook not on e1/a1"
            }
        }
        if ((mask and Position.CASTLE_BK) != 0) {
            require(mailbox[Square.E8].toInt() == Piece.BLACK_KING.code &&
                mailbox[Square.H8].toInt() == Piece.BLACK_ROOK.code) {
                "FEN has 'k' castling right but black king/rook not on e8/h8"
            }
        }
        if ((mask and Position.CASTLE_BQ) != 0) {
            require(mailbox[Square.E8].toInt() == Piece.BLACK_KING.code &&
                mailbox[Square.A8].toInt() == Piece.BLACK_ROOK.code) {
                "FEN has 'q' castling right but black king/rook not on e8/a8"
            }
        }
        return mask
    }

    private fun parseEnPassantSquare(field: String, sideToMove: Color, mailbox: ByteArray): Int {
        if (field == "-") return Square.NONE
        val epSq = Square.indexFromName(field)
        require(epSq != Square.NONE && field[0] in 'a'..'h') {
            "Invalid en passant square '$field' in FEN"
        }
        val epRank = Square.rankOf(epSq)
        if (sideToMove == Color.WHITE) {
            require(epRank == 5) { "White to move cannot have en passant square '$field' (expected rank 6)" }
            require(mailbox[epSq].toInt() == Piece.NONE) { "En passant square '$field' must be empty" }
            require(mailbox[epSq + 8].toInt() == Piece.NONE) { "En passant origin square above '$field' must be empty" }
            require(mailbox[epSq - 8].toInt() == Piece.BLACK_PAWN.code) {
                "En passant square '$field' requires a black pawn on '${Square.nameOf(epSq - 8)}'"
            }
        } else {
            require(epRank == 2) { "Black to move cannot have en passant square '$field' (expected rank 3)" }
            require(mailbox[epSq].toInt() == Piece.NONE) { "En passant square '$field' must be empty" }
            require(mailbox[epSq - 8].toInt() == Piece.NONE) { "En passant origin square below '$field' must be empty" }
            require(mailbox[epSq + 8].toInt() == Piece.WHITE_PAWN.code) {
                "En passant square '$field' requires a white pawn on '${Square.nameOf(epSq + 8)}'"
            }
        }
        return epSq
    }
}
