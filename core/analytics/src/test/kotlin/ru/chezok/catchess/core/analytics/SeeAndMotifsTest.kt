package ru.chezok.catchess.core.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.chezok.catchess.core.chess.Color
import ru.chezok.catchess.core.chess.PieceType

class SeeAndMotifsTest {

    private val see = StaticExchangeEvaluator()
    private val detector = TacticalMotifDetector(see)

    @Test
    fun `doc 04 SEE scenario 1 - Qd1+Rd2 X-ray battery makes Bxd5 equal +90 cp`() {
        // White: Kg1, Qd1, Rd2, Bb3. Black: Kg8, Nd5, pe6, Rd8.
        val board = AnalyticsBoard.fromFen("3r2k1/8/4p3/3n4/8/1B6/3R4/3Q2K1 w - - 0 1")
        val value = see.evaluateBoard(
            board = board,
            from = BitboardGeometry.parseSquare("b3"),
            to = BitboardGeometry.parseSquare("d5")
        )
        assertEquals(90, value)
    }

    @Test
    fun `doc 04 SEE scenario 2 - double X-ray with Bf7 behind e6 makes Bxd5 equal -10 cp`() {
        // White: Kg1, Qd1, Rd2, Bb3. Black: Kg8, Bf7, Nd5, pe6, Rd8.
        val board = AnalyticsBoard.fromFen("3r2k1/5b2/4p3/3n4/8/1B6/3R4/3Q2K1 w - - 0 1")
        val value = see.evaluateBoard(
            board = board,
            from = BitboardGeometry.parseSquare("b3"),
            to = BitboardGeometry.parseSquare("d5")
        )
        assertEquals(-10, value)
    }

    @Test
    fun `SEE respects en passant capture`() {
        // White pawn e5 captures Black pawn d5 en passant onto d6 (undefended).
        val board = AnalyticsBoard.fromFen("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1")
        val value = see.evaluateBoard(
            board = board,
            from = BitboardGeometry.parseSquare("e5"),
            to = BitboardGeometry.parseSquare("d6"),
            isEnPassant = true
        )
        assertEquals(100, value)
    }

    @Test
    fun `SEE includes pawn promotion bonus on capture`() {
        // White pawn g7 captures Black rook h8 and promotes to queen (500 + 800 = 1300).
        val board = AnalyticsBoard.fromFen("6kr/6P1/8/8/8/8/8/4K3 w - - 0 1")
        // Note: Kg8 defends h8, so Kxg8? No, g8 is adjacent to h8, so Kxh8 wins the queen (900).
        // 1300 - 900 = +400 cp!
        val value = see.evaluateBoard(
            board = board,
            from = BitboardGeometry.parseSquare("g7"),
            to = BitboardGeometry.parseSquare("h8"),
            promotion = PieceType.QUEEN
        )
        assertEquals(400, value)
    }

    @Test
    fun `SEE filters absolutely pinned defender`() {
        // Black rook on d6 pins Black knight on d5? No, Black king on e8, White bishop on b5 pins Nd7?
        // Simpler: White rook on e1, Black knight on e5, Black king on e8.
        // Black knight cannot recapture on d5 because it is absolutely pinned to Ke8!
        val board = AnalyticsBoard.fromFen("4k3/8/8/3rn3/8/3R4/8/4R1K1 w - - 0 1")
        val value = see.evaluateBoard(
            board = board,
            from = BitboardGeometry.parseSquare("d3"),
            to = BitboardGeometry.parseSquare("d5")
        )
        assertEquals(500, value)
    }

    @Test
    fun `SEE prevents king from capturing into check`() {
        // White Qd3 captures Rd7 defended by White Rd1; Black Ke8 CANNOT capture Qxd7 into check.
        val board = AnalyticsBoard.fromFen("4k3/3r4/8/8/8/3Q4/8/3RK3 w - - 0 1")
        val value = see.evaluateBoard(
            board = board,
            from = BitboardGeometry.parseSquare("d3"),
            to = BitboardGeometry.parseSquare("d7")
        )
        assertEquals(500, value)
    }

    @Test
    fun `SEE evaluates undefended queen recapture against pawn`() {
        val board = AnalyticsBoard.fromFen("4k3/8/4p3/3p4/2Q5/8/8/4K3 w - - 0 1")
        val value = see.evaluateBoard(
            board = board,
            from = BitboardGeometry.parseSquare("c4"),
            to = BitboardGeometry.parseSquare("d5")
        )
        assertEquals(-800, value)
    }

    @Test
    fun `doc 04 example 1 - Bxh7+ gives SEE -230 cp`() {
        val board = AnalyticsBoard.fromFen("r1bq1rk1/ppp2ppp/2n1p3/3pP3/8/3B1N2/PPP2PPP/R1BQ1RK1 w - - 0 10")
        val value = see.evaluateBoard(
            board = board,
            from = BitboardGeometry.parseSquare("d3"),
            to = BitboardGeometry.parseSquare("h7")
        )
        assertEquals(-230, value)
    }

    @Test
    fun `detects knight royal fork and hanging pawn in doc 04 example 4`() {
        // After 11... Nb4?? White plays 12. Nxc7+ forking Ke8 and Ra8.
        val before = AnalyticsBoard.fromFen("r3k2r/ppp2ppp/5q2/1Nb5/1n2P3/2NP1N2/PPP2PPP/R1BQ1RK1 w kq - 3 12")
        val from = BitboardGeometry.parseSquare("b5")
        val to = BitboardGeometry.parseSquare("c7")
        val after = before.withMoveApplied(from, to, isEnPassant = false, promotion = null)

        assertTrue(see.isHangingOnBoard(before, to))

        val motifs = detector.detectOnBoards(before, after, from, to, isCapture = true)
        val fork = motifs.firstOrNull { it.motif == TacticalMotif.FORK }
        assertTrue("Expected FORK motif, got: $motifs", fork != null)
        assertTrue("Expected royal fork", fork?.isRoyalFork == true)
        assertTrue(fork!!.targetSquares.contains(BitboardGeometry.parseSquare("e8")))
        assertTrue(fork.targetSquares.contains(BitboardGeometry.parseSquare("a8")))
    }

    @Test
    fun `detects absolute pin and discovered check`() {
        // White Bb5 pins Nc6 to Ke8 (newly created by move a4 -> b5)
        val beforePin = AnalyticsBoard.fromFen("r3k3/8/2n5/8/B7/8/8/4K3 w - - 0 1")
        val pFrom = BitboardGeometry.parseSquare("a4")
        val pTo = BitboardGeometry.parseSquare("b5")
        val afterPin = beforePin.withMoveApplied(pFrom, pTo, false, null)
        val pinMotifs = detector.detectOnBoards(beforePin, afterPin, pFrom, pTo)
        assertTrue(pinMotifs.any { it.motif == TacticalMotif.ABSOLUTE_PIN })

        // Discovered check: White Ra1 behind Nd1? No, Re1 behind Ne5, Black Ke8. Move Ne5-f7+.
        val beforeDisc = AnalyticsBoard.fromFen("4k3/8/8/4N3/8/8/8/4R1K1 w - - 0 1")
        val dFrom = BitboardGeometry.parseSquare("e5")
        val dTo = BitboardGeometry.parseSquare("f7")
        val afterDisc = beforeDisc.withMoveApplied(dFrom, dTo, false, null)
        val discMotifs = detector.detectOnBoards(beforeDisc, afterDisc, dFrom, dTo)
        assertTrue(discMotifs.any { it.motif == TacticalMotif.DISCOVERED_CHECK })
    }

    @Test
    fun `detects skewer, passed pawn, and back rank weakness`() {
        // Skewer: White Rd1 -> Rd8 checks Black Ke8 with Black Qh8 behind on rank 8 (d8 -> e8 -> h8)
        val beforeSkewer = AnalyticsBoard.fromFen("4k2q/8/8/8/8/8/8/3R2K1 w - - 0 1")
        val sFrom = BitboardGeometry.parseSquare("d1")
        val sTo = BitboardGeometry.parseSquare("d8")
        val afterSkewer = beforeSkewer.withMoveApplied(sFrom, sTo, false, null)
        val skewerMotifs = detector.detectOnBoards(beforeSkewer, afterSkewer, sFrom, sTo)
        assertTrue(
            "Expected SKEWER motif, got: $skewerMotifs",
            skewerMotifs.any { it.motif == TacticalMotif.SKEWER }
        )

        // Passed pawn + back rank weakness
        val beforePawn = AnalyticsBoard.fromFen("6k1/5ppp/8/3P4/8/8/8/3R2K1 w - - 0 1")
        val ppFrom = BitboardGeometry.parseSquare("d5")
        val ppTo = BitboardGeometry.parseSquare("d6")
        val afterPawn = beforePawn.withMoveApplied(ppFrom, ppTo, false, null)
        val pawnMotifs = detector.detectOnBoards(beforePawn, afterPawn, ppFrom, ppTo)
        assertTrue(pawnMotifs.any { it.motif == TacticalMotif.PASSED_PAWN })
        assertTrue(pawnMotifs.any { it.motif == TacticalMotif.BACK_RANK_WEAKNESS })
    }

    @Test
    fun `isHangingOnBoard returns false for defended pieces`() {
        val board = AnalyticsBoard.fromFen("4k3/8/4p3/3p4/8/3R4/8/4K3 w - - 0 1")
        assertFalse(see.isHangingOnBoard(board, BitboardGeometry.parseSquare("d5")))
    }

    @Test
    fun `all 14 tactical motif enum values exist`() {
        assertEquals(14, TacticalMotif.entries.size)
    }

    @Test
    fun `Color helper from core chess matches expected polarity`() {
        assertEquals(Color.BLACK, Color.WHITE.opposite())
        assertEquals(Color.WHITE, Color.BLACK.opposite())
    }
}
