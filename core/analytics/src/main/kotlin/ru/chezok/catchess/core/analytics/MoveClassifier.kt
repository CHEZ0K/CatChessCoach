package ru.chezok.catchess.core.analytics

import kotlin.math.max

/**
 * Deterministic 10-category decision tree move classifier implementing doc 04 section 4.1.
 *
 * Priority order (strictly top-down):
 * BOOK -> BRILLIANT -> GREAT -> BEST -> EXCELLENT -> GOOD -> MISS -> INACCURACY -> MISTAKE -> BLUNDER
 *
 * `isForced` is tracked as an orthogonal flag when `legalMoveCount == 1`.
 */
class MoveClassifier {

    companion object {
        const val BRILLIANT_SEE_CAPTURE_THRESHOLD = -50
        const val BRILLIANT_SEE_QUIET_THRESHOLD = -250
        const val BRILLIANT_MAX_DELTA = 2.5
        const val BRILLIANT_MIN_AFTER = 45.0

        const val GREAT_MIN_PV_GAP = 15.0
        const val GREAT_MAX_DELTA = 2.0

        const val BEST_MAX_DELTA = 0.5
        const val EXCELLENT_MAX_DELTA = 2.0
        const val GOOD_MAX_DELTA = 5.0

        const val MISS_MIN_BEFORE = 75.0
        const val MISS_MIN_DELTA = 15.0
        const val MISS_MIN_AFTER = 40.0

        const val INACCURACY_MAX_DELTA = 10.0
        const val MISTAKE_MAX_DELTA = 20.0

        const val TRIVIAL_BEFORE_THRESHOLD = 90.0
        const val TRIVIAL_PV2_THRESHOLD = 85.0
        const val TRIVIAL_CP_THRESHOLD = 1000
    }

    /**
     * Classifies a single half-move strictly from MOVER_POV probabilities derived from [input].
     */
    fun classify(input: ClassificationInput): ClassificationResult {
        val mover = input.mover
        val beforeMover = input.evalBeforeWhite.forSide(mover)
        val pv2Mover = input.evalPv2White?.forSide(mover)
        val afterMover = input.evalAfterWhite.forSide(mover)

        val wdlBeforeMover = input.wdlBeforeWhite?.forSide(mover)
        val wdlPv2Mover = input.wdlPv2White?.forSide(mover)
        val wdlAfterMover = input.wdlAfterWhite?.forSide(mover)

        val winPctBefore = WinProbabilityCalculator.fromScoreWithSource(
            score = beforeMover,
            wdl = wdlBeforeMover,
            source = input.winRateSource,
            materialCount = input.materialAfterMove
        )
        val winPctPv2 = pv2Mover?.let {
            WinProbabilityCalculator.fromScoreWithSource(
                score = it,
                wdl = wdlPv2Mover,
                source = input.winRateSource,
                materialCount = input.materialAfterMove
            )
        }
        val winPctAfter = WinProbabilityCalculator.fromScoreWithSource(
            score = afterMover,
            wdl = wdlAfterMover,
            source = input.winRateSource,
            materialCount = input.materialAfterMove
        )

        val deltaWinPct = max(0.0, winPctBefore - winPctAfter)
        val moveAcc = AccuracyEngine.moveAccuracyFromDelta(deltaWinPct)
        val evalBarAfter = WinProbabilityCalculator.evalBarFractionWhite(input.evalAfterWhite)
        val isForced = input.legalMoveCount == 1
        val isSameAsPv1 = input.pv1Uci != null && input.pv1Uci.equals(input.moveUci, ignoreCase = true)
        val isTrivialPos = isTrivialPosition(beforeMover, afterMover, winPctBefore, winPctPv2)

        val classification = decideCategory(
            input = input,
            beforeMover = beforeMover,
            afterMover = afterMover,
            winPctBefore = winPctBefore,
            winPctPv2 = winPctPv2,
            winPctAfter = winPctAfter,
            deltaWinPct = deltaWinPct,
            isForced = isForced,
            isSameAsPv1 = isSameAsPv1
        )

        return ClassificationResult(
            plyIndex = input.plyIndex,
            mover = mover,
            phase = input.phase,
            winPctBefore = winPctBefore,
            winPctPv2 = winPctPv2,
            winPctAfter = winPctAfter,
            deltaWinPct = deltaWinPct,
            moveAccuracy = moveAcc,
            evalBarAfterWhite = evalBarAfter,
            seeMoveCp = input.seeMoveCp,
            classification = classification,
            isForced = isForced,
            isTrivialPosition = isTrivialPos
        )
    }

    private fun decideCategory(
        input: ClassificationInput,
        beforeMover: ScoreValue,
        afterMover: ScoreValue,
        winPctBefore: Double,
        winPctPv2: Double?,
        winPctAfter: Double,
        deltaWinPct: Double,
        isForced: Boolean,
        isSameAsPv1: Boolean
    ): MoveClassification {
        // 1. BOOK
        if (input.isInBook) {
            return MoveClassification.BOOK
        }

        val isTrivialWinning = winPctBefore >= TRIVIAL_BEFORE_THRESHOLD &&
            (winPctPv2 ?: 0.0) >= TRIVIAL_PV2_THRESHOLD

        // 2. BRILLIANT (!!)
        if (isRealSacrifice(input) &&
            !isTrivialWinning &&
            (deltaWinPct <= BRILLIANT_MAX_DELTA || isSameAsPv1) &&
            winPctAfter >= BRILLIANT_MIN_AFTER
        ) {
            return MoveClassification.BRILLIANT
        }

        // 3. GREAT (!)
        if (input.multiPvCount >= 2 &&
            winPctPv2 != null &&
            !isForced &&
            deltaWinPct <= GREAT_MAX_DELTA &&
            (winPctBefore - winPctPv2 >= GREAT_MIN_PV_GAP ||
                isOnlyWinOrSaveTransition(winPctBefore, winPctPv2, winPctAfter))
        ) {
            return MoveClassification.GREAT
        }

        val keepsShortest = keepsShortestMate(beforeMover, afterMover)
        val slowerMate = isSlowerMate(beforeMover, afterMover)

        // 4. BEST (★)
        if ((isSameAsPv1 && keepsShortest) || (deltaWinPct <= BEST_MAX_DELTA && !slowerMate)) {
            return MoveClassification.BEST
        }

        // 5. EXCELLENT
        if (deltaWinPct <= EXCELLENT_MAX_DELTA) {
            return MoveClassification.EXCELLENT
        }

        // 6. GOOD
        if (deltaWinPct <= GOOD_MAX_DELTA) {
            return MoveClassification.GOOD
        }

        // 7. MISS (×) — missed win/chance without losing the game
        val hadWinningPosition = winPctBefore >= MISS_MIN_BEFORE || beforeMover.isWinningMate()
        val opponentJustErred = input.oppPrevClassification == MoveClassification.MISTAKE ||
            input.oppPrevClassification == MoveClassification.BLUNDER
        if (hadWinningPosition &&
            (opponentJustErred || beforeMover.isWinningMate()) &&
            deltaWinPct >= MISS_MIN_DELTA &&
            winPctAfter >= MISS_MIN_AFTER &&
            !afterMover.isLosingMate()
        ) {
            return MoveClassification.MISS
        }

        // Blunder check for allowing a forced mate against mover
        if (afterMover.isLosingMate() && !beforeMover.isLosingMate()) {
            return MoveClassification.BLUNDER
        }

        // 8. INACCURACY (?!)
        if (deltaWinPct <= INACCURACY_MAX_DELTA) {
            return MoveClassification.INACCURACY
        }

        // 9. MISTAKE (?)
        if (deltaWinPct <= MISTAKE_MAX_DELTA) {
            return MoveClassification.MISTAKE
        }

        // 10. BLUNDER (??)
        return MoveClassification.BLUNDER
    }

    /**
     * Strict real-sacrifice check preventing false BRILLIANT badges on free captures or losing lines.
     */
    fun isRealSacrifice(input: ClassificationInput): Boolean {
        if (input.isCapture && input.seeMoveCp >= 0) return false
        return input.seeMoveCp < BRILLIANT_SEE_CAPTURE_THRESHOLD ||
            (!input.isCapture && input.seeQuietExposedCp <= BRILLIANT_SEE_QUIET_THRESHOLD)
    }

    private fun isOnlyWinOrSaveTransition(
        winPctBefore: Double,
        winPctPv2: Double,
        winPctAfter: Double
    ): Boolean {
        val onlyWin = winPctBefore >= 65.0 && winPctAfter >= 65.0 && winPctPv2 <= 55.0
        val onlySave = winPctBefore >= 40.0 && winPctAfter >= 40.0 && winPctPv2 <= 25.0
        return onlyWin || onlySave
    }

    private fun keepsShortestMate(beforeMover: ScoreValue, afterMover: ScoreValue): Boolean {
        if (!beforeMover.isWinningMate()) return true
        if (!afterMover.isWinningMate()) return false
        val beforeN = beforeMover.mate ?: return true
        val afterN = afterMover.mate ?: return false
        // After mover plays, remaining mate distance is at most beforeN (allowing half-move rounding).
        return afterN <= beforeN
    }

    private fun isSlowerMate(beforeMover: ScoreValue, afterMover: ScoreValue): Boolean {
        if (beforeMover.isWinningMate()) {
            if (!afterMover.isWinningMate()) return true
            val beforeN = beforeMover.mate ?: 0
            val afterN = afterMover.mate ?: Int.MAX_VALUE
            return afterN > beforeN
        }
        return false
    }

    private fun isTrivialPosition(
        beforeMover: ScoreValue,
        afterMover: ScoreValue,
        winPctBefore: Double,
        winPctPv2: Double?
    ): Boolean {
        if (winPctBefore >= TRIVIAL_BEFORE_THRESHOLD && (winPctPv2 ?: 0.0) >= TRIVIAL_PV2_THRESHOLD) {
            return true
        }
        val beforeCp = beforeMover.cp
        val afterCp = afterMover.cp
        if (beforeMover.isMate() && afterMover.isMate() &&
            beforeMover.isWinningMate() == afterMover.isWinningMate()
        ) {
            return true
        }
        if (beforeCp != null && afterCp != null &&
            kotlin.math.abs(beforeCp) > TRIVIAL_CP_THRESHOLD &&
            kotlin.math.abs(afterCp) > TRIVIAL_CP_THRESHOLD &&
            (beforeCp > 0) == (afterCp > 0)
        ) {
            return true
        }
        return false
    }
}
