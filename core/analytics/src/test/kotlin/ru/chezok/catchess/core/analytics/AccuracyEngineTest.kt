package ru.chezok.catchess.core.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.chezok.catchess.core.chess.Color

class AccuracyEngineTest {

    @Test
    fun `moveAccuracy matches reference table from doc 04`() {
        val expected = listOf(
            0.00 to 100.00,
            0.25 to 98.88,
            0.50 to 97.78,
            1.00 to 95.60,
            2.00 to 91.40,
            2.50 to 89.36,
            5.00 to 79.82,
            10.00 to 63.58,
            15.00 to 50.52,
            20.00 to 40.02,
            25.00 to 31.57,
            30.00 to 24.78,
            40.00 to 14.91,
            50.00 to 8.53,
            60.00 to 4.40,
            75.00 to 0.77,
            80.01 to 0.00,
            95.00 to 0.00
        )
        for ((delta, acc) in expected) {
            assertEquals(
                "delta=$delta",
                acc,
                AccuracyEngine.moveAccuracyFromDelta(delta),
                0.02
            )
        }
    }

    @Test
    fun `moveAccuracy clamps negative delta to 100`() {
        assertEquals(100.0, AccuracyEngine.moveAccuracy(50.0, 55.0), 0.01)
    }

    @Test
    fun `gameAccuracy handles zero non-book moves safely`() {
        val bookOnly = listOf(
            MoveAccuracyPoint(0, Color.WHITE, GamePhase.OPENING, 50.0, 50.0, 50.0, classification = MoveClassification.BOOK),
            MoveAccuracyPoint(2, Color.WHITE, GamePhase.OPENING, 51.0, 51.0, 51.0, classification = MoveClassification.BOOK)
        )
        assertNull(AccuracyEngine.gameAccuracyOrNull(bookOnly))
        assertEquals(0.0, AccuracyEngine.gameAccuracy(bookOnly), 1e-6)
    }

    @Test
    fun `single non-book move equals its moveAccuracy`() {
        val single = listOf(
            MoveAccuracyPoint(
                plyIndex = 0,
                mover = Color.WHITE,
                phase = GamePhase.MIDDLEGAME,
                winPctBefore = 60.0,
                winPctAfter = 56.3,
                winPctAfterWhite = 56.3,
                moveAccuracy = 85.0,
                classification = MoveClassification.GOOD
            )
        )
        assertEquals(85.0, AccuracyEngine.gameAccuracy(single), 1e-6)
    }

    @Test
    fun `20 perfect moves plus 1 catastrophic blunder uses EPS_ACC floor`() {
        val moves = mutableListOf<MoveAccuracyPoint>()
        for (i in 0 until 20) {
            moves.add(
                MoveAccuracyPoint(
                    plyIndex = i,
                    mover = Color.WHITE,
                    phase = GamePhase.MIDDLEGAME,
                    winPctBefore = 50.0,
                    winPctAfter = 50.0,
                    winPctAfterWhite = 50.0,
                    moveAccuracy = 100.0,
                    classification = MoveClassification.BEST
                )
            )
        }
        moves.add(
            MoveAccuracyPoint(
                plyIndex = 20,
                mover = Color.WHITE,
                phase = GamePhase.ENDGAME,
                winPctBefore = 95.0,
                winPctAfter = 10.0,
                winPctAfterWhite = 10.0,
                moveAccuracy = 0.0,
                classification = MoveClassification.BLUNDER
            )
        )

        val summary = AccuracyEngine.summarizeGame(moves)
        assertEquals(17.50, summary.harmonicMean ?: -1.0, 0.05)
        // 20 flat moves have weight 0.5 each (total 10.0), while the blunder spike is clamped to 12.0.
        assertEquals(45.45, summary.volatilityWeightedMean ?: -1.0, 0.05)
        assertEquals(31.48, summary.overallAccuracy ?: -1.0, 0.05)
        assertEquals(20, summary.maxBestMoveStreak)
        assertEquals(20, summary.classificationCounts[MoveClassification.BEST])
        assertEquals(1, summary.classificationCounts[MoveClassification.BLUNDER])
        assertEquals(0, summary.classificationCounts[MoveClassification.BOOK])
    }

    @Test
    fun `estimatedGameElo matches doc 04 reference curve`() {
        assertEquals(650, AccuracyEngine.estimatedGameElo(50.0))
        assertEquals(1000, AccuracyEngine.estimatedGameElo(60.0))
        assertEquals(1500, AccuracyEngine.estimatedGameElo(70.0))
        assertEquals(1800, AccuracyEngine.estimatedGameElo(75.0))
        assertEquals(2100, AccuracyEngine.estimatedGameElo(80.0))
        assertEquals(2400, AccuracyEngine.estimatedGameElo(85.0))
        assertEquals(2600, AccuracyEngine.estimatedGameElo(90.0))
        assertEquals(2800, AccuracyEngine.estimatedGameElo(95.0))
        assertEquals(2900, AccuracyEngine.estimatedGameElo(98.0))
    }

    @Test
    fun `summarizeGame breaks down accuracy by phase and counts all 10 categories`() {
        val moves = listOf(
            MoveAccuracyPoint(0, Color.WHITE, GamePhase.OPENING, 50.0, 50.0, 50.0, classification = MoveClassification.BOOK),
            MoveAccuracyPoint(2, Color.WHITE, GamePhase.OPENING, 52.0, 52.0, 52.0, classification = MoveClassification.BEST),
            MoveAccuracyPoint(4, Color.WHITE, GamePhase.MIDDLEGAME, 55.0, 54.0, 54.0, classification = MoveClassification.EXCELLENT),
            MoveAccuracyPoint(6, Color.WHITE, GamePhase.MIDDLEGAME, 60.0, 52.0, 52.0, classification = MoveClassification.INACCURACY),
            MoveAccuracyPoint(8, Color.WHITE, GamePhase.ENDGAME, 70.0, 70.0, 70.0, classification = MoveClassification.GREAT)
        )
        val summary = AccuracyEngine.summarizeGame(moves)
        assertEquals(MoveClassification.entries.size, summary.classificationCounts.size)
        assertEquals(4, summary.countedMoves)
        assertEquals(1, summary.byPhase[GamePhase.OPENING]?.moveCount)
        assertEquals(2, summary.byPhase[GamePhase.MIDDLEGAME]?.moveCount)
        assertEquals(1, summary.byPhase[GamePhase.ENDGAME]?.moveCount)
        assertEquals(100.0, summary.byPhase[GamePhase.OPENING]?.accuracy ?: -1.0, 0.05)
        assertEquals(100.0, summary.byPhase[GamePhase.ENDGAME]?.accuracy ?: -1.0, 0.05)
        // Fewer than 10 counted moves -> null Elo
        assertNull(summary.estimatedGameElo)
    }

    @Test
    fun `canonical WCAG palette matches doc 10 SSoT`() {
        assertEquals("#D5A47D", MoveClassification.BOOK.badgeHex)
        assertEquals("BK", MoveClassification.BOOK.symbol)
        assertEquals("#121210", MoveClassification.BOOK.glyphHex)

        assertEquals("#26C2A3", MoveClassification.BRILLIANT.badgeHex)
        assertEquals("!!", MoveClassification.BRILLIANT.symbol)
        assertEquals("$3", MoveClassification.BRILLIANT.nag)

        assertEquals("#74A9D8", MoveClassification.GREAT.badgeHex)
        assertEquals("!", MoveClassification.GREAT.symbol)
        assertEquals("$1", MoveClassification.GREAT.nag)

        assertEquals("#81B64C", MoveClassification.BEST.badgeHex)
        assertEquals("★", MoveClassification.BEST.symbol)

        assertEquals("#9BC25B", MoveClassification.EXCELLENT.badgeHex)
        assertEquals("EX", MoveClassification.EXCELLENT.symbol)

        assertEquals("#8DA870", MoveClassification.GOOD.badgeHex)
        assertEquals("GD", MoveClassification.GOOD.symbol)

        assertEquals("#FF8066", MoveClassification.MISS.badgeHex)
        assertEquals("×", MoveClassification.MISS.symbol)

        assertEquals("#F7C631", MoveClassification.INACCURACY.badgeHex)
        assertEquals("?!", MoveClassification.INACCURACY.symbol)
        assertEquals("$6", MoveClassification.INACCURACY.nag)

        assertEquals("#FFA459", MoveClassification.MISTAKE.badgeHex)
        assertEquals("?", MoveClassification.MISTAKE.symbol)
        assertEquals("$2", MoveClassification.MISTAKE.nag)

        assertEquals("#FF6E5E", MoveClassification.BLUNDER.badgeHex)
        assertEquals("??", MoveClassification.BLUNDER.symbol)
        assertEquals("$4", MoveClassification.BLUNDER.nag)
    }
}
