package ru.chezok.catchess.core.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.chezok.catchess.core.chess.Color

class MoveClassifierTest {

    private val classifier = MoveClassifier()

    @Test
    fun `doc 04 example 1 - Bxh7+ bishop sacrifice is BRILLIANT`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 18,
                fullMoveNumber = 10,
                mover = Color.WHITE,
                moveUci = "d3h7",
                pv1Uci = "d3h7",
                evalBeforeWhite = ScoreValue.fromCp(360),
                wdlBeforeWhite = WdlStats(690, 230, 80),
                evalPv2White = ScoreValue.fromCp(30),
                wdlPv2White = WdlStats(320, 420, 260),
                evalAfterWhite = ScoreValue.fromCp(350),
                wdlAfterWhite = WdlStats(685, 230, 85),
                multiPvCount = 2,
                legalMoveCount = 30,
                isInBook = false,
                isCapture = true,
                seeMoveCp = -230,
                winRateSource = WinRateSource.STOCKFISH_WDL
            )
        )
        assertEquals(MoveClassification.BRILLIANT, result.classification)
        assertEquals(80.50, result.winPctBefore, 0.01)
        assertEquals(80.00, result.winPctAfter, 0.01)
        assertEquals(0.50, result.deltaWinPct, 0.01)
        assertEquals(97.78, result.moveAccuracy, 0.05)
        assertFalse(result.isForced)
    }

    @Test
    fun `doc 04 example 2 - only winning move without sacrifice is GREAT`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 24,
                fullMoveNumber = 13,
                mover = Color.WHITE,
                moveUci = "e4e5",
                pv1Uci = "e4e5",
                evalBeforeWhite = ScoreValue.fromCp(430),
                wdlBeforeWhite = WdlStats(760, 180, 60),
                evalPv2White = ScoreValue.fromCp(40),
                wdlPv2White = WdlStats(340, 400, 260),
                evalAfterWhite = ScoreValue.fromCp(410),
                wdlAfterWhite = WdlStats(745, 190, 65),
                multiPvCount = 2,
                legalMoveCount = 28,
                isInBook = false,
                isCapture = false,
                seeMoveCp = 0,
                winRateSource = WinRateSource.STOCKFISH_WDL
            )
        )
        assertEquals(MoveClassification.GREAT, result.classification)
        assertEquals(85.00, result.winPctBefore, 0.01)
        assertEquals(84.00, result.winPctAfter, 0.01)
        assertEquals(1.00, result.deltaWinPct, 0.01)
        assertEquals(95.60, result.moveAccuracy, 0.05)
    }

    @Test
    fun `doc 04 example 3 - missing mate in 2 into equal position is MISS not BLUNDER`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 58,
                fullMoveNumber = 30,
                mover = Color.WHITE,
                moveUci = "c3e1",
                pv1Uci = "c3c8",
                evalBeforeWhite = ScoreValue.fromMate(2),
                evalAfterWhite = ScoreValue.fromCp(35),
                multiPvCount = 2,
                legalMoveCount = 25,
                oppPrevClassification = MoveClassification.BLUNDER,
                winRateSource = WinRateSource.LICHESS_CP
            )
        )
        assertEquals(MoveClassification.MISS, result.classification)
        assertEquals(100.0, result.winPctBefore, 0.01)
        assertEquals(53.22, result.winPctAfter, 0.05)
        assertEquals(46.78, result.deltaWinPct, 0.05)
        assertEquals(10.29, result.moveAccuracy, 0.05)
    }

    @Test
    fun `doc 04 example 4 - black hanging royal fork Nxc7+ is BLUNDER`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 21,
                fullMoveNumber = 11,
                mover = Color.BLACK,
                moveUci = "a6b4",
                pv1Uci = "e8g8",
                evalBeforeWhite = ScoreValue.fromCp(20),
                evalAfterWhite = ScoreValue.fromCp(480),
                multiPvCount = 2,
                legalMoveCount = 26,
                winRateSource = WinRateSource.LICHESS_CP
            )
        )
        assertEquals(MoveClassification.BLUNDER, result.classification)
        assertEquals(48.16, result.winPctBefore, 0.05)
        assertEquals(14.59, result.winPctAfter, 0.05)
        assertEquals(33.57, result.deltaWinPct, 0.05)
        assertEquals(20.75, result.moveAccuracy, 0.05)
        assertEquals(0.7578f, result.evalBarAfterWhite, 0.002f)
    }

    @Test
    fun `forced single legal move sets isForced flag and never becomes GREAT`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 30,
                mover = Color.WHITE,
                moveUci = "g1h1",
                pv1Uci = "g1h1",
                evalBeforeWhite = ScoreValue.fromCp(200),
                evalPv2White = ScoreValue.fromCp(-200),
                evalAfterWhite = ScoreValue.fromCp(200),
                multiPvCount = 2,
                legalMoveCount = 1,
                winRateSource = WinRateSource.LICHESS_CP
            )
        )
        assertTrue(result.isForced)
        assertEquals(MoveClassification.BEST, result.classification)
    }

    @Test
    fun `book move overrides all other rules`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 4,
                mover = Color.WHITE,
                moveUci = "e2e4",
                evalBeforeWhite = ScoreValue.fromCp(30),
                evalAfterWhite = ScoreValue.fromCp(25),
                isInBook = true,
                seeMoveCp = -300,
                winRateSource = WinRateSource.LICHESS_CP
            )
        )
        assertEquals(MoveClassification.BOOK, result.classification)
    }

    @Test
    fun `trivial winning position suppresses BRILLIANT`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 40,
                mover = Color.WHITE,
                moveUci = "d3h7",
                pv1Uci = "d3h7",
                evalBeforeWhite = ScoreValue.fromCp(900),
                evalPv2White = ScoreValue.fromCp(700),
                evalAfterWhite = ScoreValue.fromCp(900),
                multiPvCount = 2,
                isCapture = true,
                seeMoveCp = -230,
                winRateSource = WinRateSource.LICHESS_CP
            )
        )
        assertTrue(result.isTrivialPosition)
        assertEquals(MoveClassification.BEST, result.classification)
    }

    @Test
    fun `inaccuracy, mistake, good, excellent thresholds work accurately`() {
        fun classifyWithCp(beforeCp: Int, afterCp: Int): MoveClassification =
            classifier.classify(
                ClassificationInput(
                    plyIndex = 10,
                    mover = Color.WHITE,
                    moveUci = "a2a3",
                    pv1Uci = "e2e4",
                    evalBeforeWhite = ScoreValue.fromCp(beforeCp),
                    evalAfterWhite = ScoreValue.fromCp(afterCp),
                    winRateSource = WinRateSource.LICHESS_CP
                )
            ).classification

        // delta ~ 0.9% -> EXCELLENT
        assertEquals(MoveClassification.EXCELLENT, classifyWithCp(0, -10))
        // delta ~ 3.6% -> GOOD
        assertEquals(MoveClassification.GOOD, classifyWithCp(0, -40))
        // delta ~ 7.3% -> INACCURACY
        assertEquals(MoveClassification.INACCURACY, classifyWithCp(0, -80))
        // delta ~ 13.5% -> MISTAKE
        assertEquals(MoveClassification.MISTAKE, classifyWithCp(0, -150))
        // delta ~ 25.1% -> BLUNDER
        assertEquals(MoveClassification.BLUNDER, classifyWithCp(0, -300))
    }

    @Test
    fun `quiet piece sacrifice with seeQuietExposed under -250 is BRILLIANT`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 28,
                mover = Color.WHITE,
                moveUci = "f3e5",
                pv1Uci = "f3e5",
                evalBeforeWhite = ScoreValue.fromCp(150),
                evalPv2White = ScoreValue.fromCp(0),
                evalAfterWhite = ScoreValue.fromCp(150),
                multiPvCount = 2,
                isCapture = false,
                seeMoveCp = 0,
                seeQuietExposedCp = -320,
                winRateSource = WinRateSource.LICHESS_CP
            )
        )
        assertEquals(MoveClassification.BRILLIANT, result.classification)
    }

    @Test
    fun `losing winning advantage into lost position is BLUNDER not MISS`() {
        val result = classifier.classify(
            ClassificationInput(
                plyIndex = 40,
                mover = Color.WHITE,
                moveUci = "d1h5",
                pv1Uci = "d1d8",
                evalBeforeWhite = ScoreValue.fromCp(400),
                evalAfterWhite = ScoreValue.fromCp(-300),
                oppPrevClassification = MoveClassification.BLUNDER,
                winRateSource = WinRateSource.LICHESS_CP
            )
        )
        assertEquals(MoveClassification.BLUNDER, result.classification)
    }
}
