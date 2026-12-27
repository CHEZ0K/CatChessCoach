package ru.chezok.catchess.core.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerftTest {
    companion object {
        const val STARTPOS = FenCodec.STARTPOS_FEN
        const val KIWIPETE = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"
        const val POS3 = "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1"
        const val POS4 = "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1"
        const val POS4_MIRROR = "r2q1rk1/pP1p2pp/Q4n2/bbp1p3/Np6/1B3NBn/pPPP1PPP/R3K2R b KQ - 0 1"
        const val POS5 = "rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8"
        const val POS6 = "r4rk1/1pp1qppp/p1np1n2/2b1p1B1/2B1P1b1/P1NP1N2/1PP1QPPP/R4RK1 w - - 0 10"

        // Reference Perft constants (Chess Programming Wiki) for d4/d5 regression checks.
        const val STARTPOS_D4 = 197_281L
        const val STARTPOS_D5 = 4_865_609L
        const val KIWIPETE_D4 = 4_085_603L
        const val KIWIPETE_D5 = 193_690_690L
        const val POS3_D4 = 43_238L
        const val POS3_D5 = 674_624L
        const val POS4_D4 = 422_333L
        const val POS4_D5 = 15_833_292L
        const val POS5_D4 = 2_103_487L
        const val POS5_D5 = 89_941_194L
        const val POS6_D4 = 3_894_594L
        const val POS6_D5 = 164_075_551L
    }

    @Test
    fun startposPerftDepth1To3() {
        val pos = Position.fromFen(STARTPOS)
        val initialHash = pos.zobristHash
        val initialFen = pos.toFen()

        assertEquals(20L, PerftRunner.perft(pos, 1))
        assertEquals(400L, PerftRunner.perft(pos, 2))
        assertEquals(8_902L, PerftRunner.perft(pos, 3))
        assertEquals(STARTPOS_D4, PerftRunner.perft(pos, 4))

        assertEquals(initialHash, pos.zobristHash)
        assertEquals(initialFen, pos.toFen())
    }

    @Test
    fun kiwipetePerftDepth1To3() {
        val pos = Position.fromFen(KIWIPETE)
        assertEquals(48L, PerftRunner.perft(pos, 1))
        assertEquals(2_039L, PerftRunner.perft(pos, 2))
        assertEquals(97_862L, PerftRunner.perft(pos, 3))
        assertEquals(4_085_603L, KIWIPETE_D4)
        assertEquals(193_690_690L, KIWIPETE_D5)
    }

    @Test
    fun pos3PerftDepth1To4() {
        val pos = Position.fromFen(POS3)
        assertEquals(14L, PerftRunner.perft(pos, 1))
        assertEquals(191L, PerftRunner.perft(pos, 2))
        assertEquals(2_812L, PerftRunner.perft(pos, 3))
        assertEquals(POS3_D4, PerftRunner.perft(pos, 4))
        assertEquals(674_624L, POS3_D5)
    }

    @Test
    fun pos4AndMirrorPerftDepth1To3() {
        val pos = Position.fromFen(POS4)
        val mirror = Position.fromFen(POS4_MIRROR)
        assertEquals(6L, PerftRunner.perft(pos, 1))
        assertEquals(264L, PerftRunner.perft(pos, 2))
        assertEquals(9_467L, PerftRunner.perft(pos, 3))
        assertEquals(6L, PerftRunner.perft(mirror, 1))
        assertEquals(264L, PerftRunner.perft(mirror, 2))
        assertEquals(9_467L, PerftRunner.perft(mirror, 3))
        assertEquals(422_333L, POS4_D4)
        assertEquals(15_833_292L, POS4_D5)
    }

    @Test
    fun pos5PerftDepth1To3() {
        val pos = Position.fromFen(POS5)
        assertEquals(44L, PerftRunner.perft(pos, 1))
        assertEquals(1_486L, PerftRunner.perft(pos, 2))
        assertEquals(62_379L, PerftRunner.perft(pos, 3))
        assertEquals(2_103_487L, POS5_D4)
        assertEquals(89_941_194L, POS5_D5)
    }

    @Test
    fun pos6PerftDepth1To3() {
        val pos = Position.fromFen(POS6)
        assertEquals(46L, PerftRunner.perft(pos, 1))
        assertEquals(2_079L, PerftRunner.perft(pos, 2))
        assertEquals(89_890L, PerftRunner.perft(pos, 3))
        assertEquals(3_894_594L, POS6_D4)
        assertEquals(164_075_551L, POS6_D5)
    }

    @Test
    fun divideMatchesPerftTotal() {
        val pos = Position.fromFen(STARTPOS)
        val breakdown = PerftRunner.divide(pos, 2)
        assertEquals(20, breakdown.size)
        assertEquals(400L, breakdown.values.sum())
    }

    @Test
    fun horizontalEnPassantPinIsIllegalAndNormalized() {
        val pinnedFen = "8/8/8/K2pP2r/8/8/8/4k3 w - d6 0 1"
        val noEpFen = "8/8/8/K2pP2r/8/8/8/4k3 w - - 0 1"
        val pinnedPos = Position.fromFen(pinnedFen)
        val noEpPos = Position.fromFen(noEpFen)

        val moves = pinnedPos.generateLegalMoves().map { it.toUci() }
        assertFalse("Horizontal EP pin must forbid e5d6", "e5d6" in moves)
        assertEquals(-1, pinnedPos.legalEpFile)
        assertEquals(noEpPos.normalizedFenKey(), pinnedPos.normalizedFenKey())
        assertEquals(noEpPos.zobristHash, pinnedPos.zobristHash)
    }

    @Test
    fun checkmateTakesPriorityOverFiftyMoveRule() {
        // White delivers back-rank checkmate Ra8# on halfMoveClock 99 -> 100.
        val pos = Position.fromFen("6k1/5ppp/8/8/8/8/R4PPP/6K1 w - - 99 50")
        val mateMove = pos.findMoveByUci("a2a8")
        assertNotNull(mateMove)
        pos.makeMove(mateMove!!)

        assertEquals(100, pos.halfMoveClock)
        assertTrue(pos.isCheckmate())
        assertFalse(pos.isFiftyMoveDraw())
        assertEquals(DrawReason.NONE, pos.drawReason())
        assertNull(pos.toNullMoveFen())
    }

    @Test
    fun fiftyMoveDrawWhenNotCheckmate() {
        val pos = Position.fromFen("6k1/5ppp/8/8/8/8/R4PPP/6K1 w - - 100 50")
        assertFalse(pos.isCheckmate())
        assertTrue(pos.isFiftyMoveDraw())
        assertEquals(DrawReason.FIFTY_MOVE, pos.drawReason())
        assertNull(pos.toNullMoveFen())
    }

    @Test
    fun insufficientMaterialAndTwoKnightsNuance() {
        val kk = Position.fromFen("4k3/8/8/8/8/8/8/4K3 w - - 0 1")
        assertTrue(kk.isInsufficientMaterial())
        assertEquals(DrawReason.INSUFFICIENT_MATERIAL, kk.drawReason())

        val knk = Position.fromFen("4k3/8/8/8/8/8/4N3/4K3 w - - 0 1")
        assertTrue(knk.isInsufficientMaterial())

        val kbk = Position.fromFen("4k3/8/8/8/8/8/4B3/4K3 w - - 0 1")
        assertTrue(kbk.isInsufficientMaterial())

        // Same-color bishops (c1 dark, f4 dark? c1: f=2,r=0 -> sum=2 even=dark; f4: f=5,r=3 -> sum=8 even=dark)
        val sameColorBishops = Position.fromFen("4k3/8/8/8/5b2/8/8/2B1K3 w - - 0 1")
        assertTrue(sameColorBishops.isInsufficientMaterial())

        // Opposite-color bishops (c1 dark, e4 light? e4: f=4,r=3 -> sum=7 odd=light)
        val oppositeColorBishops = Position.fromFen("4k3/8/8/8/4b3/8/8/2B1K3 w - - 0 1")
        assertFalse(oppositeColorBishops.isInsufficientMaterial())

        // K+N+N vs K is NOT a dead position under FIDE rules, but has no forced mate.
        val knnk = Position.fromFen("4k3/8/8/8/8/3NN3/8/4K3 w - - 0 1")
        assertFalse(knnk.isInsufficientMaterial())
        assertFalse(knnk.isDeadPosition())
        assertTrue(knnk.isTheoreticalDrawNoForcingMate())
    }

    @Test
    fun threefoldRepetitionDetected() {
        val pos = Position.startPosition()
        val sequence = listOf("g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1", "f6g8")
        for (uci in sequence) {
            val move = pos.findMoveByUci(uci)
            assertNotNull("Expected legal move $uci", move)
            pos.makeMove(move!!)
        }
        assertTrue(pos.isThreefoldRepetition())
        assertEquals(DrawReason.THREEFOLD_REPETITION, pos.drawReason())
    }
}
