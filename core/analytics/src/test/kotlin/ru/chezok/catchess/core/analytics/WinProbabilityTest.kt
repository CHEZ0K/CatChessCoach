package ru.chezok.catchess.core.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.chezok.catchess.core.chess.Color

class WinProbabilityTest {

    @Test
    fun `fromWdl matches formula and symmetry invariant`() {
        val wdl = WdlStats(win = 690, draw = 230, loss = 80)
        assertEquals(0.805, wdl.expectedPoints(), 1e-6)
        assertEquals(80.50, WinProbabilityCalculator.fromWdl(wdl), 1e-6)

        val flipped = wdl.negate()
        assertEquals(100.0, WinProbabilityCalculator.fromWdl(wdl) + WinProbabilityCalculator.fromWdl(flipped), 1e-6)
    }

    @Test
    fun `fromWdl normalizes rounding drift of plus or minus 1`() {
        val wdl = WdlStats(win = 500, draw = 499, loss = 0)
        assertEquals(1000, wdl.normalized().let { it.win + it.draw + it.loss })
        assertEquals(75.0, WinProbabilityCalculator.fromWdl(wdl), 1e-6)
    }

    @Test
    fun `fromCpLichess matches reference table from doc 04`() {
        val expected = listOf(
            -1000 to 2.455,
            -500 to 13.693,
            -300 to 24.887,
            -150 to 36.533,
            -100 to 40.897,
            -50 to 45.410,
            0 to 50.000,
            50 to 54.590,
            100 to 59.103,
            150 to 63.467,
            300 to 75.113,
            500 to 86.307,
            1000 to 97.545
        )
        for ((cp, winPct) in expected) {
            assertEquals(
                "cp=$cp mismatch",
                winPct,
                WinProbabilityCalculator.fromCpLichess(cp),
                0.01
            )
        }
    }

    @Test
    fun `fromCpLichess handles extreme values without overflow`() {
        assertEquals(0.0, WinProbabilityCalculator.fromCpLichess(-25000), 1e-9)
        assertEquals(100.0, WinProbabilityCalculator.fromCpLichess(25000), 1e-9)
        assertEquals(0.0, WinProbabilityCalculator.fromCpLichess(Int.MIN_VALUE), 1e-9)
        assertEquals(100.0, WinProbabilityCalculator.fromCpLichess(Int.MAX_VALUE), 1e-9)
    }

    @Test
    fun `fromScore handles Mate, Tablebase, and CP`() {
        assertEquals(100.0, WinProbabilityCalculator.fromScore(ScoreValue.fromMate(3)), 1e-6)
        assertEquals(0.0, WinProbabilityCalculator.fromScore(ScoreValue.fromMate(-3)), 1e-6)
        assertEquals(0.0, WinProbabilityCalculator.fromScore(ScoreValue.fromMate(0)), 1e-6)

        assertEquals(99.0, WinProbabilityCalculator.fromScore(ScoreValue.fromTablebase(TablebaseOutcome.TB_WIN)), 1e-6)
        assertEquals(55.0, WinProbabilityCalculator.fromScore(ScoreValue.fromTablebase(TablebaseOutcome.CURSED_WIN)), 1e-6)
        assertEquals(50.0, WinProbabilityCalculator.fromScore(ScoreValue.fromTablebase(TablebaseOutcome.DRAW)), 1e-6)
        assertEquals(45.0, WinProbabilityCalculator.fromScore(ScoreValue.fromTablebase(TablebaseOutcome.BLESSED_LOSS)), 1e-6)
        assertEquals(1.0, WinProbabilityCalculator.fromScore(ScoreValue.fromTablebase(TablebaseOutcome.TB_LOSS)), 1e-6)

        val cp = ScoreValue.fromCp(100)
        val wdl = WdlStats(win = 500, draw = 500, loss = 0)
        assertEquals(75.0, WinProbabilityCalculator.fromScore(cp, wdl), 1e-6)
        assertEquals(59.103, WinProbabilityCalculator.fromScore(cp, null), 0.01)
    }

    @Test
    fun `evalBarFractionWhite matches reference table and reserves mate margins`() {
        val expected = listOf(
            -1200 to 0.0655f,
            -800 to 0.1344f,
            -500 to 0.2338f,
            -300 to 0.3280f,
            -150 to 0.4110f,
            -50 to 0.4700f,
            0 to 0.5000f,
            50 to 0.5300f,
            150 to 0.5890f,
            300 to 0.6720f,
            500 to 0.7662f,
            800 to 0.8656f,
            1200 to 0.9345f
        )
        for ((cp, bar) in expected) {
            assertEquals(
                "evalBar cp=$cp",
                bar,
                WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromCp(cp)),
                0.001f
            )
        }

        assertEquals(1.0f, WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromMate(5)), 1e-6f)
        assertEquals(0.0f, WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromMate(-5)), 1e-6f)
        assertEquals(0.985f, WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromTablebase(TablebaseOutcome.TB_WIN)), 1e-6f)
        assertEquals(0.015f, WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromTablebase(TablebaseOutcome.TB_LOSS)), 1e-6f)

        // Non-mate CP values never hit absolute 0.0 or 1.0
        assertTrue(WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromCp(50_000)) <= 0.98f)
        assertTrue(WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromCp(-50_000)) >= 0.02f)

        // Strict monotonicity
        val prev = WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromCp(300))
        val next = WinProbabilityCalculator.evalBarFractionWhite(ScoreValue.fromCp(800))
        assertTrue(next > prev)
    }

    @Test
    fun `stockfish17WdlFromCp matches anchor values`() {
        val wdl0 = WinProbabilityCalculator.stockfish17WdlFromCp(0, 58)
        assertEquals(7, wdl0.win)
        assertEquals(986, wdl0.draw)
        assertEquals(7, wdl0.loss)

        val wdl100 = WinProbabilityCalculator.stockfish17WdlFromCp(100, 58)
        assertEquals(500, wdl100.win)
        assertEquals(500, wdl100.draw)
        assertEquals(0, wdl100.loss)
    }

    @Test
    fun `scoreValue perspective conversion works for both sides`() {
        val whiteScore = ScoreValue.fromCp(480)
        assertEquals(480, whiteScore.forSide(Color.WHITE).cp)
        assertEquals(-480, whiteScore.forSide(Color.BLACK).cp)

        val mateWhite = ScoreValue.fromMate(2)
        assertEquals(2, mateWhite.forSide(Color.WHITE).mate)
        assertEquals(-2, mateWhite.forSide(Color.BLACK).mate)
    }
}
