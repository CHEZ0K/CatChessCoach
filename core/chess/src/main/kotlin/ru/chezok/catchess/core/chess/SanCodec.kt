package ru.chezok.catchess.core.chess

/**
 * Standard Algebraic Notation (SAN) formatter and tolerant parser.
 */
object SanCodec {
    /**
     * Converts a legal [move] in [position] into canonical SAN with disambiguation
     * (file -> rank -> both), castling ("O-O" / "O-O-O"), promotion ("=Q"), and
     * check/checkmate suffix ("+" / "#").
     */
    fun toSan(position: Position, move: Move): String {
        val sb = StringBuilder(8)
        when {
            move.isCastleKing -> sb.append("O-O")
            move.isCastleQueen -> sb.append("O-O-O")
            else -> {
                val piece = move.piece
                val fromFile = Square.fileOf(move.from)
                val fromRank = Square.rankOf(move.from)
                if (piece.type == PieceType.PAWN) {
                    if (move.isCapture) {
                        sb.append('a' + fromFile)
                        sb.append('x')
                    }
                    sb.append(Square.nameOf(move.to))
                    move.promotionType?.let {
                        sb.append('=')
                        sb.append(it.symbol)
                    }
                } else {
                    sb.append(piece.type.symbol)
                    val legalMoves = position.generateLegalMoves()
                    var sameFileConflict = false
                    var sameRankConflict = false
                    var anyConflict = false
                    for (other in legalMoves) {
                        if (other.raw == move.raw) continue
                        if (other.pieceCode == move.pieceCode && other.to == move.to) {
                            anyConflict = true
                            if (Square.fileOf(other.from) == fromFile) sameFileConflict = true
                            if (Square.rankOf(other.from) == fromRank) sameRankConflict = true
                        }
                    }
                    if (anyConflict) {
                        if (!sameFileConflict) {
                            sb.append('a' + fromFile)
                        } else if (!sameRankConflict) {
                            sb.append('1' + fromRank)
                        } else {
                            sb.append('a' + fromFile)
                            sb.append('1' + fromRank)
                        }
                    }
                    if (move.isCapture) {
                        sb.append('x')
                    }
                    sb.append(Square.nameOf(move.to))
                }
            }
        }

        val undo = position.makeMove(move)
        try {
            if (position.isInCheck()) {
                if (position.isCheckmate()) {
                    sb.append('#')
                } else {
                    sb.append('+')
                }
            }
        } finally {
            position.unmakeMove(move, undo)
        }
        return sb.toString()
    }

    /**
     * Parses a SAN move token in [position], returning the matching legal [Move] or null.
     * Supports "O-O"/"O-O-O", "0-0"/"0-0-0", optional "e.p.", trailing "+","#","!","?".
     */
    fun parseSan(position: Position, san: String): Move? {
        var token = san.trim()
        if (token.isEmpty()) return null

        // Remove trailing whitespace and symbolic annotations / check / mate markers.
        while (token.isNotEmpty() && token.last() in "!?+# \t") {
            token = token.dropLast(1)
        }
        // Strip legacy "e.p." suffix.
        if (token.endsWith("e.p.", ignoreCase = true)) {
            token = token.dropLast(4).trimEnd()
        }
        if (token.isEmpty()) return null

        val legalMoves = position.generateLegalMoves()

        // Castling (accept both letter O and digit 0).
        val castleNormalized = token.replace('0', 'O').uppercase()
        if (castleNormalized == "O-O") {
            return legalMoves.firstOrNull { it.isCastleKing }
        }
        if (castleNormalized == "O-O-O") {
            return legalMoves.firstOrNull { it.isCastleQueen }
        }

        // Promotion suffix (e.g. "=Q", "=n", or bare trailing "Q" after destination square).
        var promoType: PieceType? = null
        val eqIdx = token.indexOf('=')
        if (eqIdx >= 0) {
            val promoPart = token.substring(eqIdx + 1)
            if (promoPart.length != 1) return null
            promoType = parsePromotionChar(promoPart[0]) ?: return null
            token = token.substring(0, eqIdx)
        } else if (token.length >= 3 && token.last() in "NBRQnbrq" && token[token.length - 2] in '1'..'8') {
            promoType = parsePromotionChar(token.last())
            token = token.dropLast(1)
        }

        // Leading piece symbol (uppercase only, because lowercase 'b' is the b-file pawn).
        val pieceType: PieceType
        if (token.isNotEmpty() && token[0] in "NBRQK") {
            pieceType = PieceType.fromSymbol(token[0]) ?: return null
            token = token.substring(1)
        } else {
            pieceType = PieceType.PAWN
        }

        // Remove capture markers ('x' or ':').
        token = token.replace("x", "").replace(":", "")
        if (token.length < 2) return null

        // Destination square is the last 2 characters.
        val destStr = token.substring(token.length - 2)
        val toSq = Square.indexFromName(destStr)
        if (toSq == Square.NONE) return null

        // Optional disambiguation prefix (file, rank, or both).
        val disambig = token.substring(0, token.length - 2)
        var fromFile: Int? = null
        var fromRank: Int? = null
        when (disambig.length) {
            0 -> Unit
            1 -> {
                val ch = disambig[0]
                if (ch in 'a'..'h') {
                    fromFile = ch - 'a'
                } else if (ch in '1'..'8') {
                    fromRank = ch - '1'
                } else {
                    return null
                }
            }
            2 -> {
                val fCh = disambig[0]
                val rCh = disambig[1]
                if (fCh in 'a'..'h' && rCh in '1'..'8') {
                    fromFile = fCh - 'a'
                    fromRank = rCh - '1'
                } else {
                    return null
                }
            }
            else -> return null
        }

        var match: Move? = null
        for (move in legalMoves) {
            if (move.piece.type != pieceType) continue
            if (move.to != toSq) continue
            if (move.promotionType != promoType) continue
            if (fromFile != null && Square.fileOf(move.from) != fromFile) continue
            if (fromRank != null && Square.rankOf(move.from) != fromRank) continue
            if (match != null) {
                // Ambiguous SAN token.
                return null
            }
            match = move
        }
        return match
    }

    /**
     * Parses a SAN move token, throwing [IllegalArgumentException] if invalid or ambiguous.
     */
    fun parseSanOrThrow(position: Position, san: String): Move =
        parseSan(position, san)
            ?: throw IllegalArgumentException("Illegal or ambiguous SAN move '$san' in FEN '${position.toFen()}'")

    private fun parsePromotionChar(ch: Char): PieceType? = when (ch.uppercaseChar()) {
        'N' -> PieceType.KNIGHT
        'B' -> PieceType.BISHOP
        'R' -> PieceType.ROOK
        'Q' -> PieceType.QUEEN
        else -> null
    }
}
