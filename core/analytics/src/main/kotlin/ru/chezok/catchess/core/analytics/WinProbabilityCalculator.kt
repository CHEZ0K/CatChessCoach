package ru.chezok.catchess.core.analytics

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Converts engine evaluations (CP, Mate, Syzygy Tablebase, WDL) into expected Win%
 * and non-linear Eval Bar fill fractions.
 */
object WinProbabilityCalculator {

    const val K_LICHESS = 0.00368208
    const val K_EVAL_BAR = 0.0025
    private const val CP_CLAMP_LIMIT = 20_000

    // Stockfish 17 win_rate_params polynomial coefficients (src/uci.cpp)
    private val SF17_AS = doubleArrayOf(-37.45051876, 121.19101539, -132.78783573, 420.70576692)
    private val SF17_BS = doubleArrayOf(90.26261072, -137.26549898, 71.10130540, 51.35259597)

    /**
     * Converts Stockfish per-mille WDL triple into Win% in [0.0, 100.0].
     * Formula: 100.0 * (w + 0.5 * d) / 1000.0.
     */
    fun fromWdl(wdl: WdlStats): Double {
        val norm = wdl.normalized()
        return (100.0 * (norm.win + 0.5 * norm.draw) / 1000.0).coerceIn(0.0, 100.0)
    }

    /**
     * Converts centipawns into human-calibrated Win% in [0.0, 100.0] using Lichess logistic curve.
     * Formula: 100.0 / (1.0 + exp(-0.00368208 * cp)).
     */
    fun fromCpLichess(cp: Int): Double {
        if (cp <= -CP_CLAMP_LIMIT) return 0.0
        if (cp >= CP_CLAMP_LIMIT) return 100.0
        return (100.0 / (1.0 + exp(-K_LICHESS * cp))).coerceIn(0.0, 100.0)
    }

    /**
     * Converts a typed [ScoreValue] (already in the desired perspective) to Win% in [0.0, 100.0].
     *
     * - MATE: >0 -> 100.0, <0 -> 0.0, 0 -> 0.0 (checkmated side to move unless caller specifies otherwise).
     * - TABLEBASE: TB_WIN -> 99.0, CURSED_WIN -> 55.0, DRAW -> 50.0, BLESSED_LOSS -> 45.0, TB_LOSS -> 1.0.
     * - CP: uses [wdl] if provided, otherwise falls back to [fromCpLichess].
     */
    fun fromScore(score: ScoreValue, wdl: WdlStats? = null): Double = when (score.type) {
        ScoreType.MATE -> {
            val m = score.mate ?: 0
            if (m > 0) 100.0 else 0.0
        }
        ScoreType.TABLEBASE -> when (score.tbOutcome ?: TablebaseOutcome.DRAW) {
            TablebaseOutcome.TB_WIN -> 99.0
            TablebaseOutcome.CURSED_WIN -> 55.0
            TablebaseOutcome.DRAW -> 50.0
            TablebaseOutcome.BLESSED_LOSS -> 45.0
            TablebaseOutcome.TB_LOSS -> 1.0
        }
        ScoreType.CP -> if (wdl != null) {
            fromWdl(wdl)
        } else {
            fromCpLichess(score.cp ?: 0)
        }
    }

    /**
     * Strict source-consistent conversion preventing mixing WDL and Lichess curves inside a single game.
     */
    fun fromScoreWithSource(
        score: ScoreValue,
        wdl: WdlStats?,
        source: WinRateSource,
        materialCount: Int = 58
    ): Double = when (score.type) {
        ScoreType.MATE -> fromScore(score)
        ScoreType.TABLEBASE -> fromScore(score)
        ScoreType.CP -> when (source) {
            WinRateSource.STOCKFISH_WDL -> {
                val effectiveWdl = wdl ?: stockfish17WdlFromCp(score.cp ?: 0, materialCount)
                fromWdl(effectiveWdl)
            }
            WinRateSource.LICHESS_CP -> fromCpLichess(score.cp ?: 0)
        }
    }

    /**
     * Reconstructs Stockfish 17 WDL model from normalized UCI centipawns and total board material
     * (P + 3N + 3B + 5R + 9Q, clamped to [17, 78]).
     */
    fun stockfish17WdlFromCp(cp: Int, materialCount: Int): WdlStats {
        val m = materialCount.coerceIn(17, 78) / 58.0
        val a = (((SF17_AS[0] * m + SF17_AS[1]) * m + SF17_AS[2]) * m) + SF17_AS[3]
        val b = (((SF17_BS[0] * m + SF17_BS[1]) * m + SF17_BS[2]) * m) + SF17_BS[3]
        val wArg = (a * (1.0 - cp / 100.0) / b).coerceIn(-700.0, 700.0)
        val lArg = (a * (1.0 + cp / 100.0) / b).coerceIn(-700.0, 700.0)
        val w = floor(0.5 + 1000.0 / (1.0 + exp(wArg))).roundToInt().coerceIn(0, 1000)
        val l = floor(0.5 + 1000.0 / (1.0 + exp(lArg))).roundToInt().coerceIn(0, 1000)
        val d = (1000 - w - l).coerceIn(0, 1000)
        return WdlStats(win = w, draw = d, loss = l)
    }

    /**
     * Computes non-linear Eval Bar fill fraction for White in [0.0f, 1.0f] from a WHITE_POV score.
     * Reserves [0.00, 0.02) and (0.98, 1.00] margins so forced mates are visually distinct from CP advantages.
     *
     * Formula for CP: 0.02 + 0.96 / (1.0 + exp(-0.0025 * cpWhite)).
     */
    fun evalBarFractionWhite(whiteScore: ScoreValue): Float = when (whiteScore.type) {
        ScoreType.MATE -> {
            val m = whiteScore.mate ?: 0
            when {
                m > 0 -> 1.0f
                m < 0 -> 0.0f
                else -> 0.5f
            }
        }
        ScoreType.TABLEBASE -> when (whiteScore.tbOutcome ?: TablebaseOutcome.DRAW) {
            TablebaseOutcome.TB_WIN -> 0.985f
            TablebaseOutcome.CURSED_WIN -> 0.560f
            TablebaseOutcome.DRAW -> 0.500f
            TablebaseOutcome.BLESSED_LOSS -> 0.440f
            TablebaseOutcome.TB_LOSS -> 0.015f
        }
        ScoreType.CP -> {
            val cpWhite = whiteScore.cp ?: 0
            if (cpWhite <= -CP_CLAMP_LIMIT) {
                0.02f
            } else if (cpWhite >= CP_CLAMP_LIMIT) {
                0.98f
            } else {
                val raw = 1.0 / (1.0 + exp(-K_EVAL_BAR * cpWhite))
                (0.02 + 0.96 * raw).toFloat().coerceIn(0.02f, 0.98f)
            }
        }
    }
}
