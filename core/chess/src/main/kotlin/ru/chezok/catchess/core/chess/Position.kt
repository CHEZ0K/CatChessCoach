package ru.chezok.catchess.core.chess

/**
 * Hybrid bitboard + mailbox chess position with incremental internal Zobrist hashing,
 * full FIDE move validation, and repetition history tracking.
 */
class Position private constructor(
    val mailbox: ByteArray,
    val pieceBitboards: LongArray,
    val occupancy: LongArray,
    sideToMove: Color,
    castlingRights: Int,
    enPassantSquare: Int,
    halfMoveClock: Int,
    fullMoveNumber: Int,
    private val kingSquare: IntArray,
    private var positionHistory: LongArray,
    private var historySize: Int
) {
    var sideToMove: Color = sideToMove
        private set

    var castlingRights: Int = castlingRights
        private set

    var enPassantSquare: Int = enPassantSquare
        private set

    /** File (0..7) of a strictly legal en passant capture, or -1 if none exists. */
    var legalEpFile: Int = -1
        private set

    var halfMoveClock: Int = halfMoveClock
        private set

    var fullMoveNumber: Int = fullMoveNumber
        private set

    /**
     * INTERNAL Zobrist hash (NOT compatible with Polyglot Zobrist in :core:engine).
     */
    var zobristHash: Long = 0L
        private set

    init {
        legalEpFile = if (enPassantSquare != Square.NONE && hasLegalEnPassantCapture(enPassantSquare, sideToMove.code)) {
            Square.fileOf(enPassantSquare)
        } else {
            -1
        }
        zobristHash = computeFullZobrist()
        if (historySize == 0) {
            positionHistory[0] = zobristHash
            historySize = 1
        }
    }

    /** Returns piece code (0..11) at [sq], or [Piece.NONE] (-1) if empty. */
    fun pieceAt(sq: Int): Int = mailbox[sq].toInt()

    /** Returns the [Piece] at [sq], or null if empty. */
    fun pieceOrNull(sq: Int): Piece? = Piece.fromCodeOrNull(mailbox[sq].toInt())

    /** Returns the king square (0..63) for [color], or [Square.NONE] if absent. */
    fun kingSquareOf(color: Color): Int = kingSquare[color.code]

    /** Returns bitboard of all pieces of [byColor] attacking [sq]. */
    fun attackersTo(sq: Int, byColor: Color): Long {
        val occ = occupancy[OCC_ALL]
        val c = byColor.code
        val base = c * 6
        var attackers = AttackTables.pawnAttacks(c xor 1, sq) and pieceBitboards[base + PieceType.PAWN.code]
        attackers = attackers or (AttackTables.knightAttacks(sq) and pieceBitboards[base + PieceType.KNIGHT.code])
        attackers = attackers or (AttackTables.kingAttacks(sq) and pieceBitboards[base + PieceType.KING.code])
        val bq = pieceBitboards[base + PieceType.BISHOP.code] or pieceBitboards[base + PieceType.QUEEN.code]
        attackers = attackers or (AttackTables.bishopAttacks(sq, occ) and bq)
        val rq = pieceBitboards[base + PieceType.ROOK.code] or pieceBitboards[base + PieceType.QUEEN.code]
        attackers = attackers or (AttackTables.rookAttacks(sq, occ) and rq)
        return attackers
    }

    /** Returns true if [sq] is attacked by any piece of [byColor]. */
    fun isSquareAttacked(sq: Int, byColor: Color): Boolean =
        isSquareAttacked(sq, byColor.code, occupancy[OCC_ALL])

    private fun isSquareAttacked(sq: Int, byColorCode: Int, occ: Long): Boolean {
        val base = byColorCode * 6
        if ((AttackTables.pawnAttacks(byColorCode xor 1, sq) and pieceBitboards[base + PieceType.PAWN.code]) != 0L) {
            return true
        }
        if ((AttackTables.knightAttacks(sq) and pieceBitboards[base + PieceType.KNIGHT.code]) != 0L) {
            return true
        }
        if ((AttackTables.kingAttacks(sq) and pieceBitboards[base + PieceType.KING.code]) != 0L) {
            return true
        }
        val bq = pieceBitboards[base + PieceType.BISHOP.code] or pieceBitboards[base + PieceType.QUEEN.code]
        if ((AttackTables.bishopAttacks(sq, occ) and bq) != 0L) {
            return true
        }
        val rq = pieceBitboards[base + PieceType.ROOK.code] or pieceBitboards[base + PieceType.QUEEN.code]
        if ((AttackTables.rookAttacks(sq, occ) and rq) != 0L) {
            return true
        }
        return false
    }

    /** Returns true if [color]'s king is currently in check. */
    fun isInCheck(color: Color = sideToMove): Boolean {
        val kSq = kingSquare[color.code]
        if (kSq == Square.NONE) return false
        return isSquareAttacked(kSq, color.code xor 1, occupancy[OCC_ALL])
    }

    /** Returns bitboard of opponent pieces currently giving check to [color]'s king. */
    fun checkers(color: Color = sideToMove): Long {
        val kSq = kingSquare[color.code]
        if (kSq == Square.NONE) return 0L
        return attackersTo(kSq, color.opposite())
    }

    /** Generates all legal moves for the side to move. */
    fun generateLegalMoves(): List<Move> {
        val buf = IntArray(MAX_MOVES_PER_POSITION)
        val count = generateLegalMoves(buf, 0)
        val result = ArrayList<Move>(count)
        for (i in 0 until count) {
            result.add(Move(buf[i]))
        }
        return result
    }

    /**
     * Generates all legal moves into [outBuffer] starting at [offset].
     * Returns the number of generated legal moves. Performs zero heap allocations.
     */
    fun generateLegalMoves(outBuffer: IntArray, offset: Int = 0): Int {
        val us = sideToMove.code
        val them = us xor 1
        val kingSq = kingSquare[us]
        if (kingSq == Square.NONE) return 0

        val usBase = us * 6
        val themBase = them * 6
        val usOcc = occupancy[us]
        val themOcc = occupancy[them]
        val allOcc = occupancy[OCC_ALL]

        val checkersBB = attackersTo(kingSq, Color.fromCode(them))
        val numCheckers = checkersBB.countOneBits()

        var count = offset

        // 1. King moves (always legal if destination is not attacked with king removed).
        val kingPiece = usBase + PieceType.KING.code
        val occWithoutKing = allOcc xor (1L shl kingSq)
        var kingMoves = AttackTables.kingAttacks(kingSq) and usOcc.inv()
        while (kingMoves != 0L) {
            val to = kingMoves.countTrailingZeroBits()
            kingMoves = kingMoves and (kingMoves - 1L)
            if (!isSquareAttacked(to, them, occWithoutKing)) {
                val cap = mailbox[to].toInt()
                val flags = if (cap != Piece.NONE) Move.FLAG_CAPTURE else Move.FLAG_NORMAL
                val capEnc = if (cap != Piece.NONE) cap else Move.NO_PIECE
                outBuffer[count++] = Move.pack(kingSq, to, kingPiece, capEnc, Move.NO_PROMO, flags).raw
            }
        }

        // Double check: only king moves are legal.
        if (numCheckers >= 2) {
            return count - offset
        }

        // Castling (only when not in check).
        if (numCheckers == 0) {
            if (us == Color.WHITE.code) {
                if ((castlingRights and CASTLE_WK) != 0 &&
                    (allOcc and WHITE_OO_EMPTY_MASK) == 0L &&
                    !isSquareAttacked(5, them, allOcc) &&
                    !isSquareAttacked(6, them, allOcc)
                ) {
                    outBuffer[count++] = Move.pack(
                        Square.E1, Square.G1, kingPiece, Move.NO_PIECE, Move.NO_PROMO, Move.FLAG_CASTLE_KING
                    ).raw
                }
                if ((castlingRights and CASTLE_WQ) != 0 &&
                    (allOcc and WHITE_OOO_EMPTY_MASK) == 0L &&
                    !isSquareAttacked(3, them, allOcc) &&
                    !isSquareAttacked(2, them, allOcc)
                ) {
                    outBuffer[count++] = Move.pack(
                        Square.E1, Square.C1, kingPiece, Move.NO_PIECE, Move.NO_PROMO, Move.FLAG_CASTLE_QUEEN
                    ).raw
                }
            } else {
                if ((castlingRights and CASTLE_BK) != 0 &&
                    (allOcc and BLACK_OO_EMPTY_MASK) == 0L &&
                    !isSquareAttacked(61, them, allOcc) &&
                    !isSquareAttacked(62, them, allOcc)
                ) {
                    outBuffer[count++] = Move.pack(
                        Square.E8, Square.G8, kingPiece, Move.NO_PIECE, Move.NO_PROMO, Move.FLAG_CASTLE_KING
                    ).raw
                }
                if ((castlingRights and CASTLE_BQ) != 0 &&
                    (allOcc and BLACK_OOO_EMPTY_MASK) == 0L &&
                    !isSquareAttacked(59, them, allOcc) &&
                    !isSquareAttacked(58, them, allOcc)
                ) {
                    outBuffer[count++] = Move.pack(
                        Square.E8, Square.C8, kingPiece, Move.NO_PIECE, Move.NO_PROMO, Move.FLAG_CASTLE_QUEEN
                    ).raw
                }
            }
        }

        // Compute target mask (capture checker or block slider check).
        val targetMask = if (numCheckers == 1) {
            val checkerSq = checkersBB.countTrailingZeroBits()
            checkersBB or AttackTables.betweenBB[kingSq][checkerSq]
        } else {
            -1L
        }

        // Compute absolute pins for side to move.
        val enemyRQ = pieceBitboards[themBase + PieceType.ROOK.code] or
            pieceBitboards[themBase + PieceType.QUEEN.code]
        val enemyBQ = pieceBitboards[themBase + PieceType.BISHOP.code] or
            pieceBitboards[themBase + PieceType.QUEEN.code]
        var pinned = 0L
        var pinners = (AttackTables.rookAttacks(kingSq, themOcc) and enemyRQ) or
            (AttackTables.bishopAttacks(kingSq, themOcc) and enemyBQ)
        while (pinners != 0L) {
            val pinnerSq = pinners.countTrailingZeroBits()
            pinners = pinners and (pinners - 1L)
            val blockers = AttackTables.betweenBB[kingSq][pinnerSq] and usOcc
            if (blockers.countOneBits() == 1) {
                pinned = pinned or blockers
            }
        }

        val allowedDest = usOcc.inv() and targetMask

        // 2. Pawns
        val pawnPiece = usBase + PieceType.PAWN.code
        var pawns = pieceBitboards[pawnPiece]
        val isWhite = us == Color.WHITE.code
        val promoRank = if (isWhite) 6 else 1
        val startRank = if (isWhite) 1 else 6
        val pushDelta = if (isWhite) 8 else -8
        while (pawns != 0L) {
            val from = pawns.countTrailingZeroBits()
            pawns = pawns and (pawns - 1L)
            val fromBit = 1L shl from
            val pinMask = if ((pinned and fromBit) != 0L) AttackTables.lineBB[kingSq][from] else -1L
            val r = from ushr 3

            // Single push
            val oneStep = from + pushDelta
            if (mailbox[oneStep].toInt() == Piece.NONE) {
                val oneBit = 1L shl oneStep
                if ((oneBit and targetMask and pinMask) != 0L) {
                    if (r == promoRank) {
                        count = emitPromotions(outBuffer, count, from, oneStep, pawnPiece, Move.NO_PIECE, Move.FLAG_NORMAL)
                    } else {
                        outBuffer[count++] = Move.pack(from, oneStep, pawnPiece).raw
                    }
                }
                // Double push
                if (r == startRank) {
                    val twoStep = oneStep + pushDelta
                    if (mailbox[twoStep].toInt() == Piece.NONE && ((1L shl twoStep) and targetMask and pinMask) != 0L) {
                        outBuffer[count++] = Move.pack(
                            from, twoStep, pawnPiece, Move.NO_PIECE, Move.NO_PROMO, Move.FLAG_DOUBLE_PUSH
                        ).raw
                    }
                }
            }

            // Captures
            var caps = AttackTables.pawnAttacks(us, from) and themOcc and targetMask and pinMask
            while (caps != 0L) {
                val to = caps.countTrailingZeroBits()
                caps = caps and (caps - 1L)
                val cap = mailbox[to].toInt()
                if (r == promoRank) {
                    count = emitPromotions(outBuffer, count, from, to, pawnPiece, cap, Move.FLAG_CAPTURE)
                } else {
                    outBuffer[count++] = Move.pack(from, to, pawnPiece, cap, Move.NO_PROMO, Move.FLAG_CAPTURE).raw
                }
            }
        }

        // En passant (checked with full occupancy-after test for horizontal/diagonal pins).
        val epSq = enPassantSquare
        if (epSq != Square.NONE) {
            val capturedSq = if (isWhite) epSq - 8 else epSq + 8
            val epSatisfiesCheck = numCheckers == 0 ||
                ((1L shl capturedSq) and checkersBB) != 0L ||
                ((1L shl epSq) and targetMask) != 0L
            if (epSatisfiesCheck) {
                val epCandidates = AttackTables.pawnAttacks(them, epSq) and pieceBitboards[pawnPiece]
                var cand = epCandidates
                while (cand != 0L) {
                    val from = cand.countTrailingZeroBits()
                    cand = cand and (cand - 1L)
                    if (isEnPassantLegal(from, epSq, us)) {
                        val capturedPawn = Piece.codeOf(them, PieceType.PAWN.code)
                        outBuffer[count++] = Move.pack(
                            from, epSq, pawnPiece, capturedPawn, Move.NO_PROMO, Move.FLAG_EP
                        ).raw
                    }
                }
            }
        }

        // 3. Knights (pinned knight can never move)
        val knightPiece = usBase + PieceType.KNIGHT.code
        var knights = pieceBitboards[knightPiece] and pinned.inv()
        while (knights != 0L) {
            val from = knights.countTrailingZeroBits()
            knights = knights and (knights - 1L)
            var attacks = AttackTables.knightAttacks(from) and allowedDest
            while (attacks != 0L) {
                val to = attacks.countTrailingZeroBits()
                attacks = attacks and (attacks - 1L)
                val cap = mailbox[to].toInt()
                val flags = if (cap != Piece.NONE) Move.FLAG_CAPTURE else Move.FLAG_NORMAL
                val capEnc = if (cap != Piece.NONE) cap else Move.NO_PIECE
                outBuffer[count++] = Move.pack(from, to, knightPiece, capEnc, Move.NO_PROMO, flags).raw
            }
        }

        // 4. Bishops
        val bishopPiece = usBase + PieceType.BISHOP.code
        var bishops = pieceBitboards[bishopPiece]
        while (bishops != 0L) {
            val from = bishops.countTrailingZeroBits()
            bishops = bishops and (bishops - 1L)
            val pinMask = if ((pinned and (1L shl from)) != 0L) AttackTables.lineBB[kingSq][from] else -1L
            var attacks = AttackTables.bishopAttacks(from, allOcc) and allowedDest and pinMask
            while (attacks != 0L) {
                val to = attacks.countTrailingZeroBits()
                attacks = attacks and (attacks - 1L)
                val cap = mailbox[to].toInt()
                val flags = if (cap != Piece.NONE) Move.FLAG_CAPTURE else Move.FLAG_NORMAL
                val capEnc = if (cap != Piece.NONE) cap else Move.NO_PIECE
                outBuffer[count++] = Move.pack(from, to, bishopPiece, capEnc, Move.NO_PROMO, flags).raw
            }
        }

        // 5. Rooks
        val rookPiece = usBase + PieceType.ROOK.code
        var rooks = pieceBitboards[rookPiece]
        while (rooks != 0L) {
            val from = rooks.countTrailingZeroBits()
            rooks = rooks and (rooks - 1L)
            val pinMask = if ((pinned and (1L shl from)) != 0L) AttackTables.lineBB[kingSq][from] else -1L
            var attacks = AttackTables.rookAttacks(from, allOcc) and allowedDest and pinMask
            while (attacks != 0L) {
                val to = attacks.countTrailingZeroBits()
                attacks = attacks and (attacks - 1L)
                val cap = mailbox[to].toInt()
                val flags = if (cap != Piece.NONE) Move.FLAG_CAPTURE else Move.FLAG_NORMAL
                val capEnc = if (cap != Piece.NONE) cap else Move.NO_PIECE
                outBuffer[count++] = Move.pack(from, to, rookPiece, capEnc, Move.NO_PROMO, flags).raw
            }
        }

        // 6. Queens
        val queenPiece = usBase + PieceType.QUEEN.code
        var queens = pieceBitboards[queenPiece]
        while (queens != 0L) {
            val from = queens.countTrailingZeroBits()
            queens = queens and (queens - 1L)
            val pinMask = if ((pinned and (1L shl from)) != 0L) AttackTables.lineBB[kingSq][from] else -1L
            var attacks = AttackTables.queenAttacks(from, allOcc) and allowedDest and pinMask
            while (attacks != 0L) {
                val to = attacks.countTrailingZeroBits()
                attacks = attacks and (attacks - 1L)
                val cap = mailbox[to].toInt()
                val flags = if (cap != Piece.NONE) Move.FLAG_CAPTURE else Move.FLAG_NORMAL
                val capEnc = if (cap != Piece.NONE) cap else Move.NO_PIECE
                outBuffer[count++] = Move.pack(from, to, queenPiece, capEnc, Move.NO_PROMO, flags).raw
            }
        }

        return count - offset
    }

    private fun emitPromotions(
        outBuffer: IntArray,
        startCount: Int,
        from: Int,
        to: Int,
        pawnPiece: Int,
        captured: Int,
        flags: Int
    ): Int {
        var c = startCount
        outBuffer[c++] = Move.pack(from, to, pawnPiece, captured, PieceType.QUEEN.code, flags).raw
        outBuffer[c++] = Move.pack(from, to, pawnPiece, captured, PieceType.ROOK.code, flags).raw
        outBuffer[c++] = Move.pack(from, to, pawnPiece, captured, PieceType.BISHOP.code, flags).raw
        outBuffer[c++] = Move.pack(from, to, pawnPiece, captured, PieceType.KNIGHT.code, flags).raw
        return c
    }

    /**
     * Checks full legality of an en passant capture from [from] to [to] by color [us],
     * including the horizontal double-vacated-rank pin (e.g. 8/8/8/K2pP2r/8/8/8/4k3 w - d6 0 1).
     */
    internal fun isEnPassantLegal(from: Int, to: Int, us: Int): Boolean {
        val them = us xor 1
        val kingSq = kingSquare[us]
        if (kingSq == Square.NONE) return false
        val capturedSq = if (us == Color.WHITE.code) to - 8 else to + 8
        val occAfter = (occupancy[OCC_ALL] xor (1L shl from) xor (1L shl capturedSq)) or (1L shl to)
        val themBase = them * 6
        val enemyRQ = pieceBitboards[themBase + PieceType.ROOK.code] or
            pieceBitboards[themBase + PieceType.QUEEN.code]
        if ((AttackTables.rookAttacks(kingSq, occAfter) and enemyRQ) != 0L) return false
        val enemyBQ = pieceBitboards[themBase + PieceType.BISHOP.code] or
            pieceBitboards[themBase + PieceType.QUEEN.code]
        if ((AttackTables.bishopAttacks(kingSq, occAfter) and enemyBQ) != 0L) return false
        val enemyPawns = pieceBitboards[themBase + PieceType.PAWN.code] and (1L shl capturedSq).inv()
        if ((AttackTables.pawnAttacks(us, kingSq) and enemyPawns) != 0L) return false
        if ((AttackTables.knightAttacks(kingSq) and pieceBitboards[themBase + PieceType.KNIGHT.code]) != 0L) return false
        if ((AttackTables.kingAttacks(kingSq) and pieceBitboards[themBase + PieceType.KING.code]) != 0L) return false
        return true
    }

    private fun hasLegalEnPassantCapture(epSq: Int, us: Int): Boolean {
        val them = us xor 1
        val pawnPiece = us * 6 + PieceType.PAWN.code
        var candidates = AttackTables.pawnAttacks(them, epSq) and pieceBitboards[pawnPiece]
        while (candidates != 0L) {
            val from = candidates.countTrailingZeroBits()
            candidates = candidates and (candidates - 1L)
            if (isEnPassantLegal(from, epSq, us)) return true
        }
        return false
    }

    /** Applies [move] and returns an [UndoState] snapshot for reversing it. */
    fun makeMove(move: Move): UndoState {
        val undo = UndoState()
        makeMove(move, undo)
        return undo
    }

    /** Applies [move] writing irreversible state into [undo] (zero allocations). */
    fun makeMove(move: Move, undo: UndoState) {
        val us = sideToMove.code
        val them = us xor 1
        val from = move.from
        val to = move.to
        val pieceCode = move.pieceCode
        val flags = move.flags
        val capturedCode = if (flags == Move.FLAG_EP) {
            Piece.codeOf(them, PieceType.PAWN.code)
        } else if (flags == Move.FLAG_CAPTURE) {
            mailbox[to].toInt()
        } else {
            Piece.NONE
        }

        undo.castlingRights = castlingRights
        undo.enPassantSquare = enPassantSquare
        undo.legalEpFile = legalEpFile
        undo.halfMoveClock = halfMoveClock
        undo.fullMoveNumber = fullMoveNumber
        undo.capturedPiece = capturedCode
        undo.zobristHash = zobristHash

        var hash = zobristHash

        // Clear previous legal EP file and castling rights from hash.
        if (legalEpFile != -1) {
            hash = hash xor Zobrist.epKey(legalEpFile)
        }
        hash = hash xor Zobrist.castleKey(castlingRights)

        // Remove moving piece from origin.
        removePiece(pieceCode, from, us)
        hash = hash xor Zobrist.pieceKey(pieceCode, from)

        // Handle capture.
        if (flags == Move.FLAG_EP) {
            val capturedSq = if (us == Color.WHITE.code) to - 8 else to + 8
            removePiece(capturedCode, capturedSq, them)
            hash = hash xor Zobrist.pieceKey(capturedCode, capturedSq)
        } else if (flags == Move.FLAG_CAPTURE && capturedCode != Piece.NONE) {
            removePiece(capturedCode, to, them)
            hash = hash xor Zobrist.pieceKey(capturedCode, to)
        }

        // Place moved or promoted piece on destination.
        val placedPiece = if (move.isPromotion) Piece.codeOf(us, move.promoCode) else pieceCode
        putPiece(placedPiece, to, us)
        hash = hash xor Zobrist.pieceKey(placedPiece, to)

        // Handle rook movement during castling.
        if (flags == Move.FLAG_CASTLE_KING) {
            val rookCode = Piece.codeOf(us, PieceType.ROOK.code)
            val rookFrom = if (us == Color.WHITE.code) Square.H1 else Square.H8
            val rookTo = if (us == Color.WHITE.code) 5 else 61
            removePiece(rookCode, rookFrom, us)
            putPiece(rookCode, rookTo, us)
            hash = hash xor Zobrist.pieceKey(rookCode, rookFrom) xor Zobrist.pieceKey(rookCode, rookTo)
        } else if (flags == Move.FLAG_CASTLE_QUEEN) {
            val rookCode = Piece.codeOf(us, PieceType.ROOK.code)
            val rookFrom = if (us == Color.WHITE.code) Square.A1 else Square.A8
            val rookTo = if (us == Color.WHITE.code) 3 else 59
            removePiece(rookCode, rookFrom, us)
            putPiece(rookCode, rookTo, us)
            hash = hash xor Zobrist.pieceKey(rookCode, rookFrom) xor Zobrist.pieceKey(rookCode, rookTo)
        }

        // Update castling rights and hash.
        castlingRights = castlingRights and CASTLING_UPDATE_MASK[from] and CASTLING_UPDATE_MASK[to]
        hash = hash xor Zobrist.castleKey(castlingRights)

        // Update clocks.
        val isPawnMove = (pieceCode % 6) == PieceType.PAWN.code
        halfMoveClock = if (isPawnMove || capturedCode != Piece.NONE) 0 else halfMoveClock + 1
        if (us == Color.BLACK.code) {
            fullMoveNumber++
        }

        // Flip side to move.
        sideToMove = Color.fromCode(them)
        hash = hash xor Zobrist.sideKey

        // Update en passant square and strictly legal EP file.
        if (flags == Move.FLAG_DOUBLE_PUSH) {
            val newEp = if (us == Color.WHITE.code) to - 8 else to + 8
            enPassantSquare = newEp
            legalEpFile = if (hasLegalEnPassantCapture(newEp, them)) {
                val f = Square.fileOf(newEp)
                hash = hash xor Zobrist.epKey(f)
                f
            } else {
                -1
            }
        } else {
            enPassantSquare = Square.NONE
            legalEpFile = -1
        }

        zobristHash = hash
        pushHistory(hash)
    }

    /** Reverses [move] using the [undo] snapshot returned by [makeMove]. */
    fun unmakeMove(move: Move, undo: UndoState) {
        historySize--

        val them = sideToMove.code
        val us = them xor 1
        sideToMove = Color.fromCode(us)

        val from = move.from
        val to = move.to
        val pieceCode = move.pieceCode
        val flags = move.flags

        // Handle rook restoration during castling.
        if (flags == Move.FLAG_CASTLE_KING) {
            val rookCode = Piece.codeOf(us, PieceType.ROOK.code)
            val rookFrom = if (us == Color.WHITE.code) Square.H1 else Square.H8
            val rookTo = if (us == Color.WHITE.code) 5 else 61
            removePiece(rookCode, rookTo, us)
            putPiece(rookCode, rookFrom, us)
        } else if (flags == Move.FLAG_CASTLE_QUEEN) {
            val rookCode = Piece.codeOf(us, PieceType.ROOK.code)
            val rookFrom = if (us == Color.WHITE.code) Square.A1 else Square.A8
            val rookTo = if (us == Color.WHITE.code) 3 else 59
            removePiece(rookCode, rookTo, us)
            putPiece(rookCode, rookFrom, us)
        }

        // Remove moved/promoted piece from destination and restore original on origin.
        val placedPiece = if (move.isPromotion) Piece.codeOf(us, move.promoCode) else pieceCode
        removePiece(placedPiece, to, us)
        putPiece(pieceCode, from, us)

        // Restore captured piece.
        val capturedCode = undo.capturedPiece
        if (flags == Move.FLAG_EP) {
            val capturedSq = if (us == Color.WHITE.code) to - 8 else to + 8
            putPiece(capturedCode, capturedSq, them)
        } else if (flags == Move.FLAG_CAPTURE && capturedCode != Piece.NONE) {
            putPiece(capturedCode, to, them)
        }

        castlingRights = undo.castlingRights
        enPassantSquare = undo.enPassantSquare
        legalEpFile = undo.legalEpFile
        halfMoveClock = undo.halfMoveClock
        fullMoveNumber = undo.fullMoveNumber
        zobristHash = undo.zobristHash
    }

    private fun putPiece(pieceCode: Int, sq: Int, colorCode: Int) {
        val bit = 1L shl sq
        mailbox[sq] = pieceCode.toByte()
        pieceBitboards[pieceCode] = pieceBitboards[pieceCode] or bit
        occupancy[colorCode] = occupancy[colorCode] or bit
        occupancy[OCC_ALL] = occupancy[OCC_ALL] or bit
        if (pieceCode == Piece.WHITE_KING.code || pieceCode == Piece.BLACK_KING.code) {
            kingSquare[colorCode] = sq
        }
    }

    private fun removePiece(pieceCode: Int, sq: Int, colorCode: Int) {
        val invBit = (1L shl sq).inv()
        mailbox[sq] = Piece.NONE.toByte()
        pieceBitboards[pieceCode] = pieceBitboards[pieceCode] and invBit
        occupancy[colorCode] = occupancy[colorCode] and invBit
        occupancy[OCC_ALL] = occupancy[OCC_ALL] and invBit
    }

    private fun pushHistory(hash: Long) {
        if (historySize >= positionHistory.size) {
            positionHistory = positionHistory.copyOf(positionHistory.size * 2)
        }
        positionHistory[historySize++] = hash
    }

    private fun computeFullZobrist(): Long {
        var h = 0L
        for (sq in 0 until Square.COUNT) {
            val p = mailbox[sq].toInt()
            if (p != Piece.NONE) {
                h = h xor Zobrist.pieceKey(p, sq)
            }
        }
        h = h xor Zobrist.castleKey(castlingRights)
        if (legalEpFile != -1) {
            h = h xor Zobrist.epKey(legalEpFile)
        }
        if (sideToMove == Color.BLACK) {
            h = h xor Zobrist.sideKey
        }
        return h
    }

    /** Returns a deep copy of this position including repetition history. */
    fun copy(): Position {
        val historyCopy = positionHistory.copyOf(maxOf(historySize, 16))
        val cloned = Position(
            mailbox = mailbox.copyOf(),
            pieceBitboards = pieceBitboards.copyOf(),
            occupancy = occupancy.copyOf(),
            sideToMove = sideToMove,
            castlingRights = castlingRights,
            enPassantSquare = enPassantSquare,
            halfMoveClock = halfMoveClock,
            fullMoveNumber = fullMoveNumber,
            kingSquare = kingSquare.copyOf(),
            positionHistory = historyCopy,
            historySize = historySize
        )
        return cloned
    }

    /** Returns the sum of standard piece material values for [color] (excluding king). */
    fun materialCount(color: Color): Int {
        val base = color.code * 6
        return pieceBitboards[base + PieceType.PAWN.code].countOneBits() * PieceType.PAWN.materialValue +
            pieceBitboards[base + PieceType.KNIGHT.code].countOneBits() * PieceType.KNIGHT.materialValue +
            pieceBitboards[base + PieceType.BISHOP.code].countOneBits() * PieceType.BISHOP.materialValue +
            pieceBitboards[base + PieceType.ROOK.code].countOneBits() * PieceType.ROOK.materialValue +
            pieceBitboards[base + PieceType.QUEEN.code].countOneBits() * PieceType.QUEEN.materialValue
    }

    /** Returns material balance (White minus Black) in pawn units. */
    fun materialBalance(): Int = materialCount(Color.WHITE) - materialCount(Color.BLACK)

    private fun hasAnyLegalMove(): Boolean {
        val buf = IntArray(MAX_MOVES_PER_POSITION)
        return generateLegalMoves(buf, 0) > 0
    }

    /** Returns true if the side to move is checkmated. */
    fun isCheckmate(): Boolean = isInCheck(sideToMove) && !hasAnyLegalMove()

    /** Returns true if the side to move is stalemated. */
    fun isStalemate(): Boolean = !isInCheck(sideToMove) && !hasAnyLegalMove()

    /**
     * Returns true if the 50-move draw rule applies (halfMoveClock >= 100).
     * Checkmate takes strict priority over the 50-move rule.
     */
    fun isFiftyMoveDraw(): Boolean = halfMoveClock >= 100 && !isCheckmate()

    /**
     * Returns true if the 75-move automatic draw rule applies (halfMoveClock >= 150).
     * Checkmate takes strict priority.
     */
    fun isSeventyFiveMoveDraw(): Boolean = halfMoveClock >= 150 && !isCheckmate()

    /** Counts how many times the current position has occurred since the last irreversible move. */
    fun repetitionCount(): Int {
        val currentHash = zobristHash
        val limit = maxOf(0, historySize - 1 - halfMoveClock)
        var count = 0
        var idx = historySize - 1
        while (idx >= limit) {
            if (positionHistory[idx] == currentHash) {
                count++
            }
            idx -= 2
        }
        return count
    }

    /** Returns true if the current position has occurred at least 3 times. */
    fun isThreefoldRepetition(): Boolean = repetitionCount() >= 3

    /** Returns true if the current position has occurred at least 5 times. */
    fun isFivefoldRepetition(): Boolean = repetitionCount() >= 5

    /**
     * Strict FIDE dead-position insufficient material check (Articles 6.9 / 9.6):
     * - K vs K
     * - K+N vs K
     * - K+B vs K
     * - K+B* vs K+B* where all bishops occupy squares of the same color.
     *
     * Note: K+N+N vs K is NOT a dead position under FIDE rules because a cooperative
     * checkmate exists. Use [isTheoreticalDrawNoForcingMate] to detect non-forcing endings.
     */
    fun isInsufficientMaterial(): Boolean {
        if (pieceBitboards[Piece.WHITE_PAWN.code] != 0L || pieceBitboards[Piece.BLACK_PAWN.code] != 0L) return false
        if (pieceBitboards[Piece.WHITE_ROOK.code] != 0L || pieceBitboards[Piece.BLACK_ROOK.code] != 0L) return false
        if (pieceBitboards[Piece.WHITE_QUEEN.code] != 0L || pieceBitboards[Piece.BLACK_QUEEN.code] != 0L) return false

        val wn = pieceBitboards[Piece.WHITE_KNIGHT.code].countOneBits()
        val wb = pieceBitboards[Piece.WHITE_BISHOP.code].countOneBits()
        val bn = pieceBitboards[Piece.BLACK_KNIGHT.code].countOneBits()
        val bb = pieceBitboards[Piece.BLACK_BISHOP.code].countOneBits()
        val total = wn + wb + bn + bb

        if (total <= 1) return true
        if (wn == 0 && bn == 0) {
            val allBishops = pieceBitboards[Piece.WHITE_BISHOP.code] or pieceBitboards[Piece.BLACK_BISHOP.code]
            return (allBishops and AttackTables.lightSquares) == 0L ||
                (allBishops and AttackTables.darkSquares) == 0L
        }
        return false
    }

    /** Alias for strict FIDE dead-position check. */
    fun isDeadPosition(): Boolean = isInsufficientMaterial()

    /**
     * Heuristic check for positions with no forced checkmate (includes K+N+N vs K).
     */
    fun isTheoreticalDrawNoForcingMate(): Boolean {
        if (isInsufficientMaterial()) return true
        if (pieceBitboards[Piece.WHITE_PAWN.code] != 0L || pieceBitboards[Piece.BLACK_PAWN.code] != 0L) return false
        if (pieceBitboards[Piece.WHITE_ROOK.code] != 0L || pieceBitboards[Piece.BLACK_ROOK.code] != 0L) return false
        if (pieceBitboards[Piece.WHITE_QUEEN.code] != 0L || pieceBitboards[Piece.BLACK_QUEEN.code] != 0L) return false

        val wn = pieceBitboards[Piece.WHITE_KNIGHT.code].countOneBits()
        val wb = pieceBitboards[Piece.WHITE_BISHOP.code].countOneBits()
        val bn = pieceBitboards[Piece.BLACK_KNIGHT.code].countOneBits()
        val bb = pieceBitboards[Piece.BLACK_BISHOP.code].countOneBits()

        // K+N+N vs K cannot force checkmate.
        if ((wn == 2 && wb == 0 && bn == 0 && bb == 0) ||
            (bn == 2 && bb == 0 && wn == 0 && wb == 0)
        ) {
            return true
        }
        return false
    }

    /**
     * Returns the applicable [DrawReason] with checkmate taking strict priority.
     */
    fun drawReason(): DrawReason {
        if (isCheckmate()) return DrawReason.NONE
        if (isStalemate()) return DrawReason.STALEMATE
        if (halfMoveClock >= 150) return DrawReason.SEVENTY_FIVE_MOVE
        if (isFivefoldRepetition()) return DrawReason.FIVEFOLD_REPETITION
        if (isInsufficientMaterial()) return DrawReason.INSUFFICIENT_MATERIAL
        if (halfMoveClock >= 100) return DrawReason.FIFTY_MOVE
        if (isThreefoldRepetition()) return DrawReason.THREEFOLD_REPETITION
        return DrawReason.NONE
    }

    /**
     * Detects game phase based on remaining non-pawn material (max 24 points) and move number.
     */
    fun detectPhase(): GamePhase {
        val knights = pieceBitboards[Piece.WHITE_KNIGHT.code].countOneBits() +
            pieceBitboards[Piece.BLACK_KNIGHT.code].countOneBits()
        val bishops = pieceBitboards[Piece.WHITE_BISHOP.code].countOneBits() +
            pieceBitboards[Piece.BLACK_BISHOP.code].countOneBits()
        val rooks = pieceBitboards[Piece.WHITE_ROOK.code].countOneBits() +
            pieceBitboards[Piece.BLACK_ROOK.code].countOneBits()
        val queens = pieceBitboards[Piece.WHITE_QUEEN.code].countOneBits() +
            pieceBitboards[Piece.BLACK_QUEEN.code].countOneBits()
        val phasePoints = knights + bishops + rooks * 2 + queens * 4

        return when {
            phasePoints <= 8 || (queens == 0 && phasePoints <= 12) -> GamePhase.ENDGAME
            phasePoints >= 20 && fullMoveNumber <= 12 -> GamePhase.OPENING
            else -> GamePhase.MIDDLEGAME
        }
    }

    /** Serializes this position into a full 6-field FEN string. */
    fun toFen(): String = FenCodec.encode(this)

    /** Returns the canonical first 4 FEN fields (with legal EP normalization) for cache keys. */
    fun normalizedFenKey(): String = FenCodec.normalizeKey(this)

    /**
     * Constructs a safe null-move FEN (same board, flipped side, ep='-', halfMoveClock+1)
     * for threat detection. Returns null if the side to move (or opponent) is in check
     * or if [halfMoveClock] >= 99 (to avoid triggering a false 50-move draw).
     */
    fun toNullMoveFen(): String? {
        if (halfMoveClock >= 99) return null
        if (isInCheck(sideToMove) || isInCheck(sideToMove.opposite())) return null

        val nextSide = sideToMove.opposite()
        val nextFullMove = if (sideToMove == Color.BLACK) fullMoveNumber + 1 else fullMoveNumber
        val parts = FenCodec.encode(this).split(' ')
        if (parts.size != 6) return null
        val nullFen = "${parts[0]} ${nextSide.fenChar} ${parts[2]} - ${halfMoveClock + 1} $nextFullMove"
        return if (FenCodec.decodeOrNull(nullFen) != null) nullFen else null
    }

    /** Finds a legal move matching the given UCI string (e.g. "e2e4", "a7a8q"), or null. */
    fun findMoveByUci(uci: String): Move? {
        val clean = uci.trim().lowercase()
        if (clean.length !in 4..5 || clean == "0000") return null
        val from = Square.indexFromName(clean.substring(0, 2))
        val to = Square.indexFromName(clean.substring(2, 4))
        if (from == Square.NONE || to == Square.NONE) return null
        val promoType = if (clean.length == 5) {
            when (clean[4]) {
                'n' -> PieceType.KNIGHT
                'b' -> PieceType.BISHOP
                'r' -> PieceType.ROOK
                'q' -> PieceType.QUEEN
                else -> return null
            }
        } else {
            null
        }

        val buf = IntArray(MAX_MOVES_PER_POSITION)
        val count = generateLegalMoves(buf, 0)
        for (i in 0 until count) {
            val move = Move(buf[i])
            if (move.from == from && move.to == to && move.promotionType == promoType) {
                return move
            }
        }
        return null
    }

    /** Finds a legal move matching the given SAN string (e.g. "Nf3", "O-O", "exd5+"), or null. */
    fun findMoveBySan(san: String): Move? = SanCodec.parseSan(this, san)

    override fun toString(): String = toFen()

    companion object {
        const val OCC_WHITE: Int = 0
        const val OCC_BLACK: Int = 1
        const val OCC_ALL: Int = 2

        const val CASTLE_WK: Int = 1 shl 0
        const val CASTLE_WQ: Int = 1 shl 1
        const val CASTLE_BK: Int = 1 shl 2
        const val CASTLE_BQ: Int = 1 shl 3
        const val CASTLE_ALL: Int = 0b1111

        const val MAX_MOVES_PER_POSITION: Int = 256
        private const val INITIAL_HISTORY_CAPACITY: Int = 512

        // Empty-square masks required for castling.
        private const val WHITE_OO_EMPTY_MASK: Long = (1L shl 5) or (1L shl 6) // f1, g1
        private const val WHITE_OOO_EMPTY_MASK: Long = (1L shl 1) or (1L shl 2) or (1L shl 3) // b1, c1, d1
        private const val BLACK_OO_EMPTY_MASK: Long = (1L shl 61) or (1L shl 62) // f8, g8
        private const val BLACK_OOO_EMPTY_MASK: Long = (1L shl 57) or (1L shl 58) or (1L shl 59) // b8, c8, d8

        private val CASTLING_UPDATE_MASK: IntArray = IntArray(Square.COUNT) { CASTLE_ALL }.apply {
            this[Square.A1] = CASTLE_ALL xor CASTLE_WQ
            this[Square.E1] = CASTLE_ALL xor (CASTLE_WK or CASTLE_WQ)
            this[Square.H1] = CASTLE_ALL xor CASTLE_WK
            this[Square.A8] = CASTLE_ALL xor CASTLE_BQ
            this[Square.E8] = CASTLE_ALL xor (CASTLE_BK or CASTLE_BQ)
            this[Square.H8] = CASTLE_ALL xor CASTLE_BK
        }

        /** Creates a position from the standard chess starting position. */
        fun startPosition(): Position = FenCodec.decode(FenCodec.STARTPOS_FEN)

        /** Parses a strict 6-field FEN string into a [Position]. */
        fun fromFen(fen: String): Position = FenCodec.decode(fen)

        internal fun fromParsed(
            mailbox: ByteArray,
            sideToMove: Color,
            castlingRights: Int,
            enPassantSquare: Int,
            halfMoveClock: Int,
            fullMoveNumber: Int
        ): Position {
            val pieceBB = LongArray(Piece.COUNT)
            val occ = LongArray(3)
            val kings = IntArray(2) { Square.NONE }

            for (sq in 0 until Square.COUNT) {
                val p = mailbox[sq].toInt()
                if (p == Piece.NONE) continue
                val bit = 1L shl sq
                val colorCode = if (p < 6) Color.WHITE.code else Color.BLACK.code
                pieceBB[p] = pieceBB[p] or bit
                occ[colorCode] = occ[colorCode] or bit
                occ[OCC_ALL] = occ[OCC_ALL] or bit
                if (p == Piece.WHITE_KING.code) kings[Color.WHITE.code] = sq
                if (p == Piece.BLACK_KING.code) kings[Color.BLACK.code] = sq
            }

            return Position(
                mailbox = mailbox,
                pieceBitboards = pieceBB,
                occupancy = occ,
                sideToMove = sideToMove,
                castlingRights = castlingRights,
                enPassantSquare = enPassantSquare,
                halfMoveClock = halfMoveClock,
                fullMoveNumber = fullMoveNumber,
                kingSquare = kings,
                positionHistory = LongArray(INITIAL_HISTORY_CAPACITY),
                historySize = 0
            )
        }
    }
}
