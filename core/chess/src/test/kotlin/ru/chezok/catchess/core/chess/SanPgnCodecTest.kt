package ru.chezok.catchess.core.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SanPgnCodecTest {
    @Test
    fun sanDisambiguationByFileRankAndBoth() {
        // File disambiguation: two knights on b1 and f3 can both reach d2.
        val filePos = Position.fromFen("4k3/8/8/8/8/5N2/8/1N2K3 w - - 0 1")
        val nb1d2 = filePos.findMoveByUci("b1d2")!!
        val nf3d2 = filePos.findMoveByUci("f3d2")!!
        assertEquals("Nbd2", SanCodec.toSan(filePos, nb1d2))
        assertEquals("Nfd2", SanCodec.toSan(filePos, nf3d2))
        assertEquals(nb1d2.raw, SanCodec.parseSan(filePos, "Nbd2")!!.raw)
        assertEquals(nf3d2.raw, SanCodec.parseSan(filePos, "Nfd2")!!.raw)
        assertNull(SanCodec.parseSan(filePos, "Nd2"))

        // Rank disambiguation: two rooks on a1 and a5 can both reach a3.
        val rankPos = Position.fromFen("4k3/8/8/R7/8/8/8/R3K3 w - - 0 1")
        val ra1a3 = rankPos.findMoveByUci("a1a3")!!
        val ra5a3 = rankPos.findMoveByUci("a5a3")!!
        assertEquals("R1a3", SanCodec.toSan(rankPos, ra1a3))
        assertEquals("R5a3", SanCodec.toSan(rankPos, ra5a3))
        assertEquals(ra1a3.raw, SanCodec.parseSan(rankPos, "R1a3")!!.raw)
        assertEquals(ra5a3.raw, SanCodec.parseSan(rankPos, "R5a3")!!.raw)

        // Both file and rank disambiguation: three queens on a1, a5, e1 all reaching e5.
        val bothPos = Position.fromFen("6k1/8/8/Q7/8/8/8/Q3Q2K w - - 0 1")
        val qa1e5 = bothPos.findMoveByUci("a1e5")!!
        assertEquals("Qa1e5", SanCodec.toSan(bothPos, qa1e5))
        assertEquals(qa1e5.raw, SanCodec.parseSan(bothPos, "Qa1e5")!!.raw)
    }

    @Test
    fun sanCastlingWithLetterOAndDigitZero() {
        val pos = Position.fromFen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        val oo = pos.findMoveByUci("e1g1")!!
        val ooo = pos.findMoveByUci("e1c1")!!
        assertEquals("O-O", SanCodec.toSan(pos, oo))
        assertEquals("O-O-O", SanCodec.toSan(pos, ooo))
        assertEquals(oo.raw, SanCodec.parseSan(pos, "0-0")!!.raw)
        assertEquals(ooo.raw, SanCodec.parseSan(pos, "0-0-0")!!.raw)
    }

    @Test
    fun sanRoundTripWithCheckAndMateAndPromotion() {
        val promoPos = Position.fromFen("7k/4P3/8/8/8/8/8/4K3 w - - 0 1")
        val qPromo = promoPos.findMoveByUci("e7e8q")!!
        val nPromo = promoPos.findMoveByUci("e7e8n")!!
        assertEquals("e8=Q+", SanCodec.toSan(promoPos, qPromo))
        assertEquals("e8=N", SanCodec.toSan(promoPos, nPromo))
        assertEquals(qPromo.raw, SanCodec.parseSan(promoPos, "e8=Q+")!!.raw)
        assertEquals(nPromo.raw, SanCodec.parseSan(promoPos, "e8=N")!!.raw)

        val matePos = Position.fromFen("6k1/5ppp/8/8/8/8/R4PPP/6K1 w - - 0 1")
        val mateMove = matePos.findMoveByUci("a2a8")!!
        assertEquals("Ra8#", SanCodec.toSan(matePos, mateMove))
        assertEquals(mateMove.raw, SanCodec.parseSan(matePos, "Ra8#")!!.raw)
    }

    @Test
    fun pgnParsesNestedVariationsEvalClockAndComments() {
        val pgn = """
            [Event "CatChessCoach Test"]
            [Site "https://lichess.org/abcdef"]
            [Date "2026.12.27"]
            [Round "1"]
            [White "Alice"]
            [Black "Bob"]
            [Result "1-0"]

            1. e4 { [%eval 0.28] [%clk 0:03:00] King's pawn } 1... e5 { [%eval 0.30] [%clk 0:02:59] }
            (1... c5 { [%eval 0.35] Sicilian Defense } 2. Nf3 (2. Nc3 { Closed }) 2... d6)
            2. Nf3 Nc6 3. Bb5! $14 { [%eval 0.42] Ruy Lopez [%cal Gf3e5] } 1-0
        """.trimIndent()

        val game = PgnParser.parseSingle(pgn)
        assertTrue("Unexpected warnings: ${game.warnings}", game.warnings.isEmpty())
        assertEquals("CatChessCoach Test", game.headers["Event"])
        assertEquals(GameTermination.WHITE_WINS, game.termination)
        assertEquals(listOf("e4", "e5", "Nf3", "Nc6", "Bb5"), game.mainlineSans())

        val e4Node = game.root.mainlineChild!!
        assertEquals(28, e4Node.evalAnnotation?.cp)
        assertEquals(180.0, e4Node.clockSeconds!!, 0.001)
        assertEquals("0.28", e4Node.embeddedAnnotations["eval"])

        // Variation branching after 1. e4 (sibling of 1... e5).
        assertEquals(1, e4Node.variations.size)
        val sicilian = e4Node.variations[0]
        assertEquals("c5", sicilian.san)
        assertEquals(35, sicilian.evalAnnotation?.cp)

        // Nested variation 2. Nc3 branching after 1... c5 (sibling of 2. Nf3).
        val nf3Var = sicilian.mainlineChild!!
        assertEquals("Nf3", nf3Var.san)
        assertEquals(1, sicilian.variations.size)
        assertEquals("Nc3", sicilian.variations[0].san)

        // Symbolic NAG '!' and numeric NAG '$14' preserved on Bb5.
        val bb5Node = game.mainlineNodes().last()
        assertTrue(14 in bb5Node.nags)
        assertTrue(1 in bb5Node.nags)
        assertEquals("Gf3e5", bb5Node.embeddedAnnotations["cal"])

        // Round-trip export and re-parse preserves mainline.
        val exported = PgnParser.exportPgn(game)
        val reparsed = PgnParser.parseSingle(exported)
        assertEquals(game.mainlineSans(), reparsed.mainlineSans())
        assertEquals(game.termination, reparsed.termination)
    }

    @Test
    fun pgnParsesChessComMateEvalAndSequence() {
        val multiPgn = """
            [Event "Live Chess"]
            [Site "Chess.com"]
            [Result "1-0"]

            1. f3 { [%clk 0:02:59.5] } 1... e5 2. g4?? { [%eval #-1] Blunder } 2... Qh4# 0-1

            [Event "Custom FEN"]
            [SetUp "1"]
            [FEN "6k1/5ppp/8/8/8/8/R4PPP/6K1 w - - 0 1"]
            [Result "1-0"]

            1. Ra8# 1-0
        """.trimIndent()

        val games = PgnParser.parseSequence(multiPgn).toList()
        assertEquals(2, games.size)
        assertEquals(GameTermination.BLACK_WINS, games[0].termination)
        val g2Node = games[0].mainlineNodes()[3]
        assertEquals("g4", g2Node.san)
        assertEquals(-1, g2Node.evalAnnotation?.mate)
        assertTrue(4 in g2Node.nags)

        val f3Node = games[0].mainlineNodes()[1]
        assertEquals(179.5, f3Node.clockSeconds!!, 0.001)

        assertEquals(GameTermination.WHITE_WINS, games[1].termination)
        assertEquals(listOf("Ra8#"), games[1].mainlineSans())
        assertNotNull(games[1].headers["FEN"])
    }
}
