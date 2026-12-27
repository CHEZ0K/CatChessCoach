package ru.chezok.catchess.core.analytics

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Computes per-move accuracy, Lichess-style hybrid game accuracy (volatility-weighted mean +
 * harmonic mean with EPS_ACC floor), phase breakdowns, and heuristic performance Elo.
 */
object AccuracyEngine {

    const val EPS_ACC = 1.0
    const val MIN_VOLATILITY_WEIGHT = 0.5
    const val MAX_VOLATILITY_WEIGHT = 12.0
    const val MIN_MOVES_FOR_ELO = 10

    private const val ACC_A = 103.1668
    private const val ACC_K = 0.04354
    private const val ACC_C = 3.1669

    private val BEST_STREAK_CATEGORIES = setOf(
        MoveClassification.BRILLIANT,
        MoveClassification.GREAT,
        MoveClassification.BEST
    )

    /**
     * Per-move accuracy in [0.0, 100.0] using the Lichess exponential decay curve.
     * Formula: clamp(103.1668 * exp(-0.04354 * delta) - 3.1669, 0.0, 100.0).
     */
    fun moveAccuracy(winPctBefore: Double, winPctAfter: Double): Double {
        val delta = max(0.0, winPctBefore - winPctAfter)
        return moveAccuracyFromDelta(delta)
    }

    /**
     * Direct computation from a non-negative expected-point loss [deltaWinPct].
     */
    fun moveAccuracyFromDelta(deltaWinPct: Double): Double {
        val clampedDelta = max(0.0, deltaWinPct)
        val raw = ACC_A * exp(-ACC_K * clampedDelta) - ACC_C
        return raw.coerceIn(0.0, 100.0)
    }

    /**
     * Computes hybrid game accuracy for [points]:
     * average of volatility-weighted mean and harmonic mean (with EPS_ACC = 1.0 floor).
     * Excludes BOOK moves, and optionally forced/trivial positions.
     *
     * Returns 0.0 if no moves remain after filtering.
     */
    fun gameAccuracy(
        points: List<MoveAccuracyPoint>,
        excludeForcedMoves: Boolean = true,
        excludeTrivialPositions: Boolean = false
    ): Double = computeAggregate(
        points = points,
        winPctWhiteSeries = points.map { it.winPctAfterWhite },
        excludeForcedMoves = excludeForcedMoves,
        excludeTrivialPositions = excludeTrivialPositions
    ).overall ?: 0.0

    /**
     * Computes hybrid game accuracy returning null when zero countable moves remain.
     */
    fun gameAccuracyOrNull(
        points: List<MoveAccuracyPoint>,
        winPctWhiteSeries: List<Double> = points.map { it.winPctAfterWhite },
        excludeForcedMoves: Boolean = true,
        excludeTrivialPositions: Boolean = false
    ): Double? = computeAggregate(
        points = points,
        winPctWhiteSeries = winPctWhiteSeries,
        excludeForcedMoves = excludeForcedMoves,
        excludeTrivialPositions = excludeTrivialPositions
    ).overall

    /**
     * Estimates heuristic game performance Elo from accuracy in [0.0, 100.0].
     * Rounded to steps of 50 and clamped to [400, 3200].
     */
    fun estimatedGameElo(accuracy: Double, avgOpponentElo: Int? = null): Int {
        val acc = accuracy.coerceIn(0.0, 100.0)
        val baseElo = 400.0 + 2800.0 / (1.0 + exp(-0.09 * (acc - 75.0)))
        val adjusted = if (avgOpponentElo != null) {
            // Mild relative anchor toward opponent level when provided
            0.75 * baseElo + 0.25 * avgOpponentElo.toDouble()
        } else {
            baseElo
        }
        val rounded = (adjusted / 50.0).roundToInt() * 50
        return rounded.coerceIn(400, 3200)
    }

    /**
     * Produces a complete summary (overall, volatility/harmonic components, phase breakdowns,
     * counts of all 10 categories, average deltaWinPct, and maximum streak of best moves).
     */
    fun summarizeGame(
        moves: List<MoveAccuracyPoint>,
        allWinPctWhiteSeries: List<Double>? = null,
        avgOpponentElo: Int? = null,
        excludeForcedMoves: Boolean = true,
        excludeTrivialPositions: Boolean = false
    ): GameAccuracySummary {
        val series = allWinPctWhiteSeries ?: moves.sortedBy { it.plyIndex }.map { it.winPctAfterWhite }
        val aggregate = computeAggregate(
            points = moves,
            winPctWhiteSeries = series,
            excludeForcedMoves = excludeForcedMoves,
            excludeTrivialPositions = excludeTrivialPositions
        )

        val counts = LinkedHashMap<MoveClassification, Int>(MoveClassification.entries.size)
        for (category in MoveClassification.entries) {
            counts[category] = 0
        }
        for (m in moves) {
            counts[m.classification] = (counts[m.classification] ?: 0) + 1
        }

        val byPhase = LinkedHashMap<GamePhase, PhaseAccuracy>(GamePhase.entries.size)
        for (phase in GamePhase.entries) {
            val phaseMoves = moves.filter { it.phase == phase }
            val phaseAgg = computeAggregate(
                points = phaseMoves,
                winPctWhiteSeries = series,
                excludeForcedMoves = excludeForcedMoves,
                excludeTrivialPositions = excludeTrivialPositions
            )
            byPhase[phase] = PhaseAccuracy(
                phase = phase,
                moveCount = phaseAgg.counted,
                accuracy = phaseAgg.overall
            )
        }

        val avgDelta = if (aggregate.counted > 0) {
            aggregate.countedPoints.sumOf { it.deltaWinPct } / aggregate.counted
        } else {
            null
        }

        val maxStreak = computeMaxBestStreak(moves)
        val elo = if (aggregate.overall != null && aggregate.counted >= MIN_MOVES_FOR_ELO) {
            estimatedGameElo(aggregate.overall, avgOpponentElo)
        } else {
            null
        }

        return GameAccuracySummary(
            overallAccuracy = aggregate.overall,
            volatilityWeightedMean = aggregate.volatilityMean,
            harmonicMean = aggregate.harmonicMean,
            estimatedGameElo = elo,
            countedMoves = aggregate.counted,
            avgDeltaWinPct = avgDelta,
            maxBestMoveStreak = maxStreak,
            byPhase = byPhase,
            classificationCounts = counts
        )
    }

    /**
     * Computes sliding-window population standard deviation clamped to [0.5, 12.0].
     */
    fun volatilityWeights(
        winPctWhiteSeries: List<Double>,
        totalPlies: Int = winPctWhiteSeries.size
    ): DoubleArray {
        val size = winPctWhiteSeries.size
        if (size == 0) return DoubleArray(0)
        val windowSize = (totalPlies / 10).coerceIn(2, 8)
        val weights = DoubleArray(size)
        for (i in 0 until size) {
            val start = max(0, i - windowSize + 1)
            val len = i - start + 1
            var sum = 0.0
            for (j in start..i) sum += winPctWhiteSeries[j]
            val mean = sum / len
            var sqSum = 0.0
            for (j in start..i) {
                val diff = winPctWhiteSeries[j] - mean
                sqSum += diff * diff
            }
            val sigma = sqrt(sqSum / len)
            weights[i] = sigma.coerceIn(MIN_VOLATILITY_WEIGHT, MAX_VOLATILITY_WEIGHT)
        }
        return weights
    }

    private data class AggregateResult(
        val overall: Double?,
        val volatilityMean: Double?,
        val harmonicMean: Double?,
        val counted: Int,
        val countedPoints: List<MoveAccuracyPoint>
    )

    private fun computeAggregate(
        points: List<MoveAccuracyPoint>,
        winPctWhiteSeries: List<Double>,
        excludeForcedMoves: Boolean,
        excludeTrivialPositions: Boolean
    ): AggregateResult {
        val counted = points.filter { point ->
            point.classification != MoveClassification.BOOK &&
                (!excludeForcedMoves || !point.isForced) &&
                (!excludeTrivialPositions || !point.isTrivialPosition)
        }
        if (counted.isEmpty()) {
            return AggregateResult(null, null, null, 0, emptyList())
        }

        val totalPlies = max(winPctWhiteSeries.size, (points.maxOfOrNull { it.plyIndex } ?: 0) + 1)
        val weights = volatilityWeights(winPctWhiteSeries, totalPlies)

        var weightedSum = 0.0
        var weightTotal = 0.0
        var invSum = 0.0

        for ((idx, point) in counted.withIndex()) {
            val acc = point.moveAccuracy.coerceIn(0.0, 100.0)
            val w = when {
                point.plyIndex in weights.indices -> weights[point.plyIndex]
                idx in weights.indices -> weights[idx]
                else -> MIN_VOLATILITY_WEIGHT
            }
            weightedSum += acc * w
            weightTotal += w
            invSum += 1.0 / max(acc, EPS_ACC)
        }

        val volMean = if (weightTotal > 0.0) weightedSum / weightTotal else 0.0
        val harmMean = counted.size.toDouble() / invSum
        val hybrid = ((volMean + harmMean) / 2.0).coerceIn(0.0, 100.0)

        return AggregateResult(
            overall = hybrid,
            volatilityMean = volMean,
            harmonicMean = harmMean,
            counted = counted.size,
            countedPoints = counted
        )
    }

    private fun computeMaxBestStreak(moves: List<MoveAccuracyPoint>): Int {
        var best = 0
        var current = 0
        for (m in moves.sortedBy { it.plyIndex }) {
            if (m.classification in BEST_STREAK_CATEGORIES) {
                current++
                if (current > best) best = current
            } else if (m.classification != MoveClassification.BOOK) {
                current = 0
            }
        }
        return best
    }
}
