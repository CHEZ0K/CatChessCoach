package ru.chezok.catchess.core.analytics

import ru.chezok.catchess.core.chess.Color
import ru.chezok.catchess.core.chess.Move
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.chess.Position

/**
 * Deterministic tactical and positional motif detector producing verified facts for
 * UI square highlights and zero-hallucination AI coach context (doc 04 section 5).
 */
class TacticalMotifDetector(
    private val see: StaticExchangeEvaluator = StaticExchangeEvaluator()
) {

    /**
     * Detects all tactical and positional motifs present for [move] transitioning
     * from [positionBefore] to [positionAfter].
     */
    fun detect(
        positionBefore: Position,
        positionAfter: Position,
        move: Move,
        evalAfterWhite: ScoreValue? = null,
        classification: MoveClassification? = null,
        seeMoveCp: Int = see.evaluate(positionBefore, move),
        threatMoveUci: String? = null,
        threatScoreMover: ScoreValue? = null,
        phase: GamePhase = GamePhase.MIDDLEGAME
    ): List<DetectedMotif> {
        val before = AnalyticsBoard.fromPosition(positionBefore)
        val after = AnalyticsBoard.fromPosition(positionAfter)
        return detectOnBoards(
            before = before,
            after = after,
            from = move.from,
            to = move.to,
            isCapture = move.isCapture,
            isEnPassant = move.isEnPassant,
            promotion = move.promotionType,
            evalAfterWhite = evalAfterWhite,
            classification = classification,
            seeMoveCp = seeMoveCp,
            threatMoveUci = threatMoveUci,
            threatScoreMover = threatScoreMover,
            phase = phase
        )
    }

    /**
     * Convenience helper returning just the deduplicated [TacticalMotif] enum types.
     */
    fun detectTypes(
        positionBefore: Position,
        positionAfter: Position,
        move: Move,
        evalAfterWhite: ScoreValue? = null,
        classification: MoveClassification? = null,
        seeMoveCp: Int = see.evaluate(positionBefore, move),
        threatMoveUci: String? = null,
        threatScoreMover: ScoreValue? = null,
        phase: GamePhase = GamePhase.MIDDLEGAME
    ): List<TacticalMotif> = detect(
        positionBefore = positionBefore,
        positionAfter = positionAfter,
        move = move,
        evalAfterWhite = evalAfterWhite,
        classification = classification,
        seeMoveCp = seeMoveCp,
        threatMoveUci = threatMoveUci,
        threatScoreMover = threatScoreMover,
        phase = phase
    ).map { it.motif }.distinct()

    internal fun detectOnBoards(
        before: AnalyticsBoard,
        after: AnalyticsBoard,
        from: Int,
        to: Int,
        isCapture: Boolean = false,
        isEnPassant: Boolean = false,
        promotion: PieceType? = null,
        evalAfterWhite: ScoreValue? = null,
        classification: MoveClassification? = null,
        seeMoveCp: Int = see.evaluateBoard(before, from, to, isEnPassant, promotion),
        threatMoveUci: String? = null,
        threatScoreMover: ScoreValue? = null,
        phase: GamePhase = GamePhase.MIDDLEGAME
    ): List<DetectedMotif> {
        val mover = before.pieceColorAt(from) ?: return emptyList()
        val opp = mover.opposite()
        val movedType = after.pieceTypeAt(to) ?: return emptyList()
        val motifs = mutableListOf<DetectedMotif>()

        // 1. Discovered check & discovered attack
        val discovered = detectDiscovered(before, after, from, to, mover, opp)
        motifs.addAll(discovered)

        // 2. Fork & double attack
        val forkTargets = findValuableTargetsAttackedBy(after, to, mover, movedType, opp)
        if (forkTargets.size >= 2) {
            val hasKing = forkTargets.any { after.pieceTypeAt(it) == PieceType.KING }
            if (movedType == PieceType.KNIGHT) {
                motifs.add(
                    DetectedMotif(
                        motif = TacticalMotif.FORK,
                        attackerSquare = to,
                        targetSquares = forkTargets,
                        involvedSquares = listOf(to) + forkTargets,
                        isRoyalFork = hasKing
                    )
                )
            } else {
                motifs.add(
                    DetectedMotif(
                        motif = TacticalMotif.DOUBLE_ATTACK,
                        attackerSquare = to,
                        targetSquares = forkTargets,
                        involvedSquares = listOf(to) + forkTargets,
                        isRoyalFork = hasKing
                    )
                )
            }
        } else if (forkTargets.size == 1 && discovered.any { it.motif == TacticalMotif.DISCOVERED_ATTACK || it.motif == TacticalMotif.DISCOVERED_CHECK }) {
            val discTargets = discovered.flatMap { it.targetSquares }.distinct()
            val combined = (forkTargets + discTargets).distinct()
            if (combined.size >= 2) {
                motifs.add(
                    DetectedMotif(
                        motif = TacticalMotif.DOUBLE_ATTACK,
                        attackerSquare = to,
                        targetSquares = combined,
                        involvedSquares = listOf(to) + combined
                    )
                )
            }
        }

        // 3. Absolute pin, relative pin, and skewer created by this move
        motifs.addAll(detectPinsAndSkewers(before, after, mover, opp))

        // 4. Hanging pieces (opponent pieces left hanging OR mover piece left hanging after the move)
        for (sq in 0 until 64) {
            val (owner, type) = after.pieceAt(sq) ?: continue
            if (type == PieceType.KING) continue
            if (see.isHangingOnBoard(after, sq)) {
                val valCp = StaticExchangeEvaluator.pieceValue(type)
                // Report non-pawn hanging pieces, or pawns newly exposed by this move
                if (type != PieceType.PAWN || owner == opp || sq == to || !see.isHangingOnBoard(before, sq)) {
                    motifs.add(
                        DetectedMotif(
                            motif = TacticalMotif.HANGING_PIECE,
                            targetSquares = listOf(sq),
                            involvedSquares = listOf(sq),
                            valueCp = valCp
                        )
                    )
                }
            }
        }

        // 5. Mate threat
        val mateIn = when {
            threatScoreMover != null && threatScoreMover.isWinningMate() -> threatScoreMover.mate
            evalAfterWhite != null -> {
                val moverEval = evalAfterWhite.forSide(mover)
                if (moverEval.isWinningMate()) moverEval.mate else null
            }
            else -> null
        }
        if (mateIn != null && mateIn in 1..5 && threatMoveUci != null) {
            motifs.add(
                DetectedMotif(
                    motif = TacticalMotif.MATE_THREAT,
                    mateIn = mateIn,
                    threatMoveUci = threatMoveUci
                )
            )
        }

        // 6. Overloaded defender (opponent side)
        motifs.addAll(detectOverloadedDefenders(after, opp))

        // 7. Passed pawn created or advanced by mover
        if (movedType == PieceType.PAWN && isPassedPawn(after, to, mover)) {
            val wasPassed = before.pieceTypeAt(from) == PieceType.PAWN && isPassedPawn(before, from, mover)
            val protectedByPawn = (BitboardGeometry.PAWN_ATTACKS[mover.opposite().code][to] and
                after.pieces(mover, PieceType.PAWN)) != 0L
            motifs.add(
                DetectedMotif(
                    motif = TacticalMotif.PASSED_PAWN,
                    attackerSquare = to,
                    targetSquares = listOf(to),
                    involvedSquares = listOf(to),
                    createdByMove = !wasPassed,
                    isProtected = protectedByPawn
                )
            )
        }

        // 8. Sacrifice
        val quietExposed = if (!isCapture) {
            see.evaluateQuietExposedOnBoard(before, from, to, promotion)
        } else {
            0
        }
        val isSac = (seeMoveCp < StaticExchangeEvaluator.SACRIFICE_CAPTURE_THRESHOLD) ||
            (!isCapture && quietExposed <= StaticExchangeEvaluator.SACRIFICE_QUIET_THRESHOLD)
        if (isSac && !(isCapture && seeMoveCp >= 0)) {
            val isSound = when (classification) {
                MoveClassification.BRILLIANT, MoveClassification.GREAT, MoveClassification.BEST -> true
                MoveClassification.MISTAKE, MoveClassification.BLUNDER -> false
                else -> null
            }
            motifs.add(
                DetectedMotif(
                    motif = TacticalMotif.SACRIFICE,
                    attackerSquare = to,
                    involvedSquares = listOf(from, to),
                    valueCp = if (seeMoveCp < StaticExchangeEvaluator.SACRIFICE_CAPTURE_THRESHOLD) seeMoveCp else quietExposed,
                    isSound = isSound
                )
            )
        }

        // 9. Center control loss (OPENING / MIDDLEGAME)
        if (phase != GamePhase.ENDGAME) {
            val balanceBefore = centerControlBalance(before, mover)
            val balanceAfter = centerControlBalance(after, mover)
            if (balanceAfter - balanceBefore <= -2) {
                motifs.add(
                    DetectedMotif(
                        motif = TacticalMotif.CENTER_LOSS,
                        involvedSquares = BitboardGeometry.CENTER_SQUARES.toList(),
                        valueCp = balanceAfter - balanceBefore
                    )
                )
            }
        }

        // 10. Back rank weakness (check either side's king)
        for (color in arrayOf(opp, mover)) {
            val kingSq = after.kingSquare(color)
            if (kingSq != -1 && hasBackRankWeakness(after, kingSq, color)) {
                motifs.add(
                    DetectedMotif(
                        motif = TacticalMotif.BACK_RANK_WEAKNESS,
                        targetSquares = listOf(kingSq),
                        involvedSquares = listOf(kingSq)
                    )
                )
            }
        }

        return motifs
    }

    private fun findValuableTargetsAttackedBy(
        board: AnalyticsBoard,
        attackerSq: Int,
        mover: Color,
        attackerType: PieceType,
        opp: Color
    ): List<Int> {
        val attacks = BitboardGeometry.attacksFrom(attackerSq, attackerType, mover, board.occupancyAll)
        val oppOcc = board.occupancy(opp)
        var candidates = attacks and oppOcc
        val attackerVal = StaticExchangeEvaluator.pieceValue(attackerType)
        val targets = mutableListOf<Int>()

        while (candidates != 0L) {
            val sq = java.lang.Long.numberOfTrailingZeros(candidates)
            candidates = candidates and (candidates - 1L)
            val targetType = board.pieceTypeAt(sq) ?: continue
            val targetVal = StaticExchangeEvaluator.pieceValue(targetType)
            val defenders = BitboardGeometry.attackersTo(board, sq, opp)
            val isUndefended = defenders == 0L
            // Exclude defended pawns
            if (targetType == PieceType.PAWN && !isUndefended) continue
            if (targetType == PieceType.KING || targetVal > attackerVal || isUndefended) {
                targets.add(sq)
            }
        }
        return targets
    }

    private fun detectDiscovered(
        before: AnalyticsBoard,
        after: AnalyticsBoard,
        from: Int,
        to: Int,
        mover: Color,
        opp: Color
    ): List<DetectedMotif> {
        val results = mutableListOf<DetectedMotif>()
        val oppKingSq = after.kingSquare(opp)
        val sliders = before.pieces(mover, PieceType.BISHOP) or
            before.pieces(mover, PieceType.ROOK) or
            before.pieces(mover, PieceType.QUEEN)

        var sliderBB = sliders
        while (sliderBB != 0L) {
            val sSq = java.lang.Long.numberOfTrailingZeros(sliderBB)
            sliderBB = sliderBB and (sliderBB - 1L)
            if (sSq == from || sSq == to) continue
            val line = BitboardGeometry.LINE_BB[sSq][from]
            if (line == 0L) continue
            // Piece leaving 'from' must NOT stay on the same line to count as clearing the ray
            if ((line and (1L shl to)) != 0L) continue
            if ((BitboardGeometry.BETWEEN_BB[sSq][from] and before.occupancyAll) != 0L) continue

            val sType = before.pieceTypeAt(sSq) ?: continue
            val isOrtho = (sSq ushr 3 == from ushr 3) || ((sSq and 7) == (from and 7))
            val compatible = when (sType) {
                PieceType.QUEEN -> true
                PieceType.ROOK -> isOrtho
                PieceType.BISHOP -> !isOrtho
                else -> false
            }
            if (!compatible) continue

            val dr = (from ushr 3).compareTo(sSq ushr 3)
            val df = (from and 7).compareTo(sSq and 7)
            val revealedSq = BitboardGeometry.firstBlockerOnRay(from, dr, df, after.occupancyAll)
            if (revealedSq == -1) continue
            val (targetColor, targetType) = after.pieceAt(revealedSq) ?: continue
            if (targetColor != opp) continue

            if (revealedSq == oppKingSq) {
                results.add(
                    DetectedMotif(
                        motif = TacticalMotif.DISCOVERED_CHECK,
                        attackerSquare = sSq,
                        targetSquares = listOf(oppKingSq),
                        involvedSquares = listOf(sSq, from, oppKingSq)
                    )
                )
            } else {
                val sVal = StaticExchangeEvaluator.pieceValue(sType)
                val tVal = StaticExchangeEvaluator.pieceValue(targetType)
                val undefended = BitboardGeometry.attackersTo(after, revealedSq, opp) == 0L
                if (tVal >= sVal || (targetType != PieceType.PAWN && undefended)) {
                    results.add(
                        DetectedMotif(
                            motif = TacticalMotif.DISCOVERED_ATTACK,
                            attackerSquare = sSq,
                            targetSquares = listOf(revealedSq),
                            involvedSquares = listOf(sSq, from, revealedSq),
                            valueCp = tVal
                        )
                    )
                }
            }
        }
        return results
    }

    private fun detectPinsAndSkewers(
        before: AnalyticsBoard,
        after: AnalyticsBoard,
        mover: Color,
        opp: Color
    ): List<DetectedMotif> {
        val beforeSet = findPinsAndSkewersOnBoard(before, mover, opp)
        val afterSet = findPinsAndSkewersOnBoard(after, mover, opp)
        return afterSet.filter { it !in beforeSet }
    }

    private fun findPinsAndSkewersOnBoard(
        board: AnalyticsBoard,
        mover: Color,
        opp: Color
    ): List<DetectedMotif> {
        val results = mutableListOf<DetectedMotif>()
        val sliders = board.pieces(mover, PieceType.BISHOP) or
            board.pieces(mover, PieceType.ROOK) or
            board.pieces(mover, PieceType.QUEEN)
        val orthoDirs = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        val diagDirs = arrayOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)

        var bb = sliders
        while (bb != 0L) {
            val sSq = java.lang.Long.numberOfTrailingZeros(bb)
            bb = bb and (bb - 1L)
            val sType = board.pieceTypeAt(sSq) ?: continue
            val dirs = when (sType) {
                PieceType.ROOK -> orthoDirs
                PieceType.BISHOP -> diagDirs
                PieceType.QUEEN -> orthoDirs + diagDirs
                else -> continue
            }
            for ((dr, df) in dirs) {
                val firstSq = BitboardGeometry.firstBlockerOnRay(sSq, dr, df, board.occupancyAll)
                if (firstSq == -1) continue
                val (c1, t1) = board.pieceAt(firstSq) ?: continue
                if (c1 != opp) continue

                val secondSq = BitboardGeometry.firstBlockerOnRay(firstSq, dr, df, board.occupancyAll)
                if (secondSq == -1) continue
                val (c2, t2) = board.pieceAt(secondSq) ?: continue
                if (c2 != opp) continue

                val v1 = StaticExchangeEvaluator.pieceValue(t1)
                val v2 = StaticExchangeEvaluator.pieceValue(t2)

                when {
                    t2 == PieceType.KING -> results.add(
                        DetectedMotif(
                            motif = TacticalMotif.ABSOLUTE_PIN,
                            attackerSquare = sSq,
                            targetSquares = listOf(firstSq, secondSq),
                            involvedSquares = listOf(sSq, firstSq, secondSq)
                        )
                    )
                    t1 == PieceType.KING && t2 != PieceType.PAWN -> results.add(
                        DetectedMotif(
                            motif = TacticalMotif.SKEWER,
                            attackerSquare = sSq,
                            targetSquares = listOf(firstSq, secondSq),
                            involvedSquares = listOf(sSq, firstSq, secondSq),
                            valueCp = v2
                        )
                    )
                    v1 > v2 && t2 != PieceType.PAWN -> results.add(
                        DetectedMotif(
                            motif = TacticalMotif.SKEWER,
                            attackerSquare = sSq,
                            targetSquares = listOf(firstSq, secondSq),
                            involvedSquares = listOf(sSq, firstSq, secondSq),
                            valueCp = v2
                        )
                    )
                    v2 > v1 && t1 != PieceType.KING -> results.add(
                        DetectedMotif(
                            motif = TacticalMotif.RELATIVE_PIN,
                            attackerSquare = sSq,
                            targetSquares = listOf(firstSq, secondSq),
                            involvedSquares = listOf(sSq, firstSq, secondSq),
                            valueCp = v2
                        )
                    )
                }
            }
        }
        return results
    }

    private fun detectOverloadedDefenders(board: AnalyticsBoard, side: Color): List<DetectedMotif> {
        val opp = side.opposite()
        val defenderToTargets = mutableMapOf<Int, MutableList<Int>>()

        for (sq in 0 until 64) {
            val (owner, type) = board.pieceAt(sq) ?: continue
            if (owner != side || type == PieceType.KING) continue
            val attackers = BitboardGeometry.attackersTo(board, sq, opp)
            if (attackers == 0L) continue
            val defenders = BitboardGeometry.attackersTo(board, sq, side)
            if (java.lang.Long.bitCount(defenders) != 1) continue
            val defSq = java.lang.Long.numberOfTrailingZeros(defenders)
            if (defSq == sq) continue
            if (board.pieceTypeAt(defSq) == PieceType.KING) continue

            val withoutDefender = board.withoutSquare(defSq)
            if (see.bestCaptureSeeOnSquare(withoutDefender, sq, opp) >= StaticExchangeEvaluator.VAL_PAWN) {
                defenderToTargets.getOrPut(defSq) { mutableListOf() }.add(sq)
            }
        }

        return defenderToTargets.entries
            .filter { it.value.size >= 2 }
            .map { (defSq, targets) ->
                DetectedMotif(
                    motif = TacticalMotif.OVERLOADED_DEFENDER,
                    attackerSquare = defSq,
                    targetSquares = targets,
                    involvedSquares = listOf(defSq) + targets
                )
            }
    }

    private fun isPassedPawn(board: AnalyticsBoard, pawnSq: Int, color: Color): Boolean {
        val file = pawnSq and 7
        val rank = pawnSq ushr 3
        var oppPawns = board.pieces(color.opposite(), PieceType.PAWN)
        while (oppPawns != 0L) {
            val sq = java.lang.Long.numberOfTrailingZeros(oppPawns)
            oppPawns = oppPawns and (oppPawns - 1L)
            val f = sq and 7
            val r = sq ushr 3
            val fileClose = kotlin.math.abs(f - file) <= 1
            val isAhead = if (color == Color.WHITE) r > rank else r < rank
            if (fileClose && isAhead) return false
        }
        return true
    }

    private fun centerControlBalance(board: AnalyticsBoard, side: Color): Int {
        val opp = side.opposite()
        var score = 0
        for (sq in BitboardGeometry.CENTER_SQUARES) {
            val sideAtk = java.lang.Long.bitCount(BitboardGeometry.attackersTo(board, sq, side))
            val oppAtk = java.lang.Long.bitCount(BitboardGeometry.attackersTo(board, sq, opp))
            if (sideAtk > oppAtk) score++
            else if (oppAtk > sideAtk) score--
        }
        return score
    }

    private fun hasBackRankWeakness(board: AnalyticsBoard, kingSq: Int, color: Color): Boolean {
        val homeRank = if (color == Color.WHITE) 0 else 7
        if ((kingSq ushr 3) != homeRank) return false
        val opp = color.opposite()
        val oppMajor = board.pieces(opp, PieceType.ROOK) or board.pieces(opp, PieceType.QUEEN)
        if (oppMajor == 0L) return false

        val escapeRank = if (color == Color.WHITE) 1 else 6
        val kingFile = kingSq and 7
        var checked = 0
        var blocked = 0
        for (df in -1..1) {
            val nf = kingFile + df
            if (nf !in 0..7) continue
            checked++
            val escSq = escapeRank * 8 + nf
            val ownOccupied = (board.occupancy(color) and (1L shl escSq)) != 0L
            val attackedByOpp = BitboardGeometry.attackersTo(board, escSq, opp) != 0L
            if (ownOccupied || attackedByOpp) blocked++
        }
        return checked > 0 && blocked == checked
    }
}
