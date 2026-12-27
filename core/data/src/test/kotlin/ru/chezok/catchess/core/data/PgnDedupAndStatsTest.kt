package ru.chezok.catchess.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.chess.GamePhase
import ru.chezok.catchess.core.data.db.GameEntity
import ru.chezok.catchess.core.data.db.GameMoveEntity
import ru.chezok.catchess.core.data.db.MoveAnalysisEntity
import ru.chezok.catchess.core.data.db.UserStatsDailyEntity
import ru.chezok.catchess.core.data.repository.BucketKey
import ru.chezok.catchess.core.data.repository.CoachCacheKey
import ru.chezok.catchess.core.data.repository.EvalPointTuple
import ru.chezok.catchess.core.data.repository.FtsQuerySanitizer
import ru.chezok.catchess.core.data.repository.GameMoveWithAnalysis
import ru.chezok.catchess.core.data.repository.GameResult
import ru.chezok.catchess.core.data.repository.GameSource
import ru.chezok.catchess.core.data.repository.JournalStatsAggregator
import ru.chezok.catchess.core.data.repository.MoveDiagnosticTuple
import ru.chezok.catchess.core.data.repository.OpeningStat
import ru.chezok.catchess.core.data.repository.PgnDedupHasher
import ru.chezok.catchess.core.data.repository.PgnExportOptions
import ru.chezok.catchess.core.data.repository.PgnIoService
import ru.chezok.catchess.core.data.repository.PlayerColor
import ru.chezok.catchess.core.data.repository.StatsBucketPeriod
import java.time.ZoneOffset

class PgnDedupAndStatsTest {

    @Test
    fun dedupHash_isCaseAndWhitespaceInvariant() {
        val hashA = PgnDedupHasher.computeDedupHash(
            white = "  Magnus   Carlsen ",
            black = "Ian Nepomniachtchi",
            date = "2026.05.10",
            round = "?",
            result = "1-0",
            initialFen = FenCodec.STARTPOS_FEN,
            mainlineMovesUci = listOf("e2e4", "e7e5", "g1f3", "b8c6")
        )
        val hashB = PgnDedupHasher.computeDedupHash(
            white = "magnus carlsen",
            black = "IAN NEPOMNIACHTCHI",
            date = "2026.05.10",
            round = "-",
            result = "1-0",
            initialFen = FenCodec.STARTPOS_FEN,
            mainlineMovesUci = listOf("E2E4", "e7e5", "g1f3", "b8c6")
        )
        assertEquals(64, hashA.length)
        assertEquals(hashA, hashB)
    }

    @Test
    fun dedupHash_changesWhenMoveOrResultDiffers() {
        val base = PgnDedupHasher.computeDedupHash(
            white = "Alice",
            black = "Bob",
            date = "2026.01.01",
            round = "1",
            result = "1-0",
            initialFen = FenCodec.STARTPOS_FEN,
            mainlineMovesUci = listOf("e2e4", "e7e5")
        )
        val differentMove = PgnDedupHasher.computeDedupHash(
            white = "Alice",
            black = "Bob",
            date = "2026.01.01",
            round = "1",
            result = "1-0",
            initialFen = FenCodec.STARTPOS_FEN,
            mainlineMovesUci = listOf("d2d4", "d7d5")
        )
        val differentResult = PgnDedupHasher.computeDedupHash(
            white = "Alice",
            black = "Bob",
            date = "2026.01.01",
            round = "1",
            result = "0-1",
            initialFen = FenCodec.STARTPOS_FEN,
            mainlineMovesUci = listOf("e2e4", "e7e5")
        )
        assertNotEquals(base, differentMove)
        assertNotEquals(base, differentResult)
    }

    @Test
    fun ftsQuerySanitizer_stripsSpecialCharsAndAddsPrefix() {
        assertNull(FtsQuerySanitizer.sanitize("   "))
        assertNull(FtsQuerySanitizer.sanitize("\"*^()-+:"))
        assertEquals("\"Carlsen\"* \"najdorf\"*", FtsQuerySanitizer.sanitize("Carlsen: (najdorf*!)"))
    }

    @Test
    fun coachCacheKey_changesOnPromptRevision() {
        val k1 = CoachCacheKey(
            positionHash = 0x1234L,
            moveUci = "e2e4",
            classification = MoveClassification.BEST,
            coachProfileId = "cat_coach_default",
            promptVersion = 1,
            promptRevision = 1,
            locale = "ru",
            groundingDigest = "abc"
        ).toStorageKey()
        val k2 = CoachCacheKey(
            positionHash = 0x1234L,
            moveUci = "e2e4",
            classification = MoveClassification.BEST,
            coachProfileId = "cat_coach_default",
            promptVersion = 1,
            promptRevision = 2,
            locale = "ru",
            groundingDigest = "abc"
        ).toStorageKey()
        assertEquals(64, k1.length)
        assertNotEquals(k1, k2)
    }

    @Test
    fun accuracyTrend_usesWeightedMeanAcrossDays() {
        val day1 = dailyRow(
            date = "2026-03-02",
            played = 1,
            reviewed = 1,
            wins = 1,
            accSum = 100.0,
            accCount = 1,
            eloSum = 2000L,
            eloCount = 1
        )
        val day2 = dailyRow(
            date = "2026-03-03",
            played = 9,
            reviewed = 9,
            wins = 5,
            draws = 2,
            losses = 2,
            accSum = 540.0, // average 60.0 across 9 games
            accCount = 9,
            eloSum = 12600L, // average 1400 across 9 games
            eloCount = 9
        )

        val weekly = JournalStatsAggregator.aggregateAccuracyTrend(listOf(day1, day2), StatsBucketPeriod.WEEK)
        assertEquals(1, weekly.size)
        val point = weekly.first()
        assertEquals("2026-W10", point.periodKey)
        assertEquals(10, point.gamesPlayed)
        // Weighted mean = (100 + 540) / 10 = 64.0 (not simple mean 80.0)
        assertEquals(64.0, point.avgAccuracy!!, 1e-6)
        assertEquals(1460, point.avgEstElo)

        val wdl = JournalStatsAggregator.aggregateWdl(listOf(day1, day2))
        assertEquals(10, wdl.total)
        assertEquals(6, wdl.wins)
        assertEquals(2, wdl.draws)
        assertEquals(2, wdl.losses)
    }

    @Test
    fun rankOpenings_ordersBestAndWorstAndHandlesFallback() {
        val reviewedOpenings = listOf(
            OpeningStat("B90", "Sicilian Najdorf", 10, 7, 1, 2, 88.5, 8),
            OpeningStat("C65", "Ruy Lopez Berlin", 8, 4, 3, 1, 82.0, 6),
            OpeningStat("D30", "Queen's Gambit Declined", 6, 3, 1, 2, 75.0, 5),
            OpeningStat("A40", "Modern Defense", 5, 1, 1, 3, 61.0, 4),
            OpeningStat("B01", "Scandinavian", 4, 1, 0, 3, 55.5, 4)
        )
        val (best, worst, fallback) = JournalStatsAggregator.rankOpenings(reviewedOpenings, limit = 3)
        assertFalse(fallback)
        assertEquals(listOf("B90", "C65", "D30"), best.map { it.ecoCode })
        assertEquals(listOf("B01", "A40", "D30"), worst.map { it.ecoCode })

        val unreviewedOpenings = listOf(
            OpeningStat("C50", "Italian", 5, 4, 1, 0, null, 0),
            OpeningStat("E60", "King's Indian", 4, 1, 0, 3, null, 0)
        )
        val (bestFb, worstFb, usedFallback) = JournalStatsAggregator.rankOpenings(unreviewedOpenings, limit = 5)
        assertTrue(usedFallback)
        assertEquals("C50", bestFb.first().ecoCode)
        assertEquals("E60", worstFb.first().ecoCode)
    }

    @Test
    fun motifsAndBestStreak_handleBookMovesAndCustomFen() {
        val key = BucketKey("2026-03-10", GameSource.PLAYED, PlayerColor.WHITE)
        val game = GameEntity(
            id = 42L,
            gameUuid = "uuid-42",
            dedupHash = "h42",
            source = GameSource.PLAYED,
            whiteName = "Player",
            blackName = "Bot",
            whiteElo = 1500,
            blackElo = 1600,
            playerColor = PlayerColor.WHITE,
            result = GameResult.WHITE_WIN,
            termination = "CHECKMATE",
            timeControl = "600+0",
            ecoCode = "C50",
            openingName = "Italian",
            startedAt = 1_773_100_800_000L,
            endedAt = 1_773_101_400_000L,
            plyCount = 6,
            isReviewed = true,
            whiteAccuracy = 84.5,
            blackAccuracy = 72.0,
            initialFen = FenCodec.STARTPOS_FEN,
            updatedAt = 1_773_101_400_000L
        )
        val diagnostics = listOf(
            MoveDiagnosticTuple(42L, 1, FenCodec.STARTPOS_FEN, PlayerColor.WHITE, MoveClassification.BOOK, "[]"),
            MoveDiagnosticTuple(42L, 2, FenCodec.STARTPOS_FEN, PlayerColor.WHITE, MoveClassification.BLUNDER, """["should_ignore_black"]"""),
            MoveDiagnosticTuple(42L, 3, FenCodec.STARTPOS_FEN, PlayerColor.WHITE, MoveClassification.BLUNDER, """["FORK","HANGING_PIECE"]"""),
            MoveDiagnosticTuple(42L, 5, FenCodec.STARTPOS_FEN, PlayerColor.WHITE, MoveClassification.MISTAKE, """["FORK"]""")
        )

        val bucket = JournalStatsAggregator.buildDailyBucketEntity(key, listOf(game), diagnostics, updatedAt = 999L)
        assertEquals(3, bucket.totalMoves)
        assertEquals(1, bucket.bookCount)
        assertEquals(1, bucket.mistakeCount)
        assertEquals(1, bucket.blunderCount)

        val motifs = JournalStatsAggregator.aggregateMotifsFromDailyRows(listOf(bucket))
        assertEquals(2, motifs.size)
        assertEquals("FORK", motifs[0].motifCode)
        assertEquals(2, motifs[0].count)
        assertEquals("HANGING_PIECE", motifs[1].motifCode)
        assertEquals(1, motifs[1].count)

        val moveChain = listOf(
            moveWithAnalysis(1L, 1, "e4", MoveClassification.BEST, 99.0, 0.2),
            moveWithAnalysis(2L, 3, "Nf3", MoveClassification.BOOK, 95.0, 0.0),
            moveWithAnalysis(3L, 5, "Bc4", MoveClassification.GREAT, 98.0, 0.5),
            moveWithAnalysis(4L, 7, "O-O", MoveClassification.BRILLIANT, 97.0, 1.0)
        )
        val report = JournalStatsAggregator.buildGameSummaryReport(
            game = game,
            mainLine = moveChain,
            evalGraph = emptyList()
        )
        // Book move neither increments nor breaks best streak: BEST -> BOOK -> GREAT -> BRILLIANT = 3
        assertEquals(3, report.white.maxBestStreak)
    }

    @Test
    fun evalGraphNormalization_respectsWdlCpMateAndTb() {
        val yWdl = JournalStatsAggregator.normalizeEvalY(ScoreType.CP, 100, wdlWin = 600, wdlDraw = 300, wdlLoss = 100)
        assertEquals(0.5f, yWdl, 1e-4f)

        val yCpZero = JournalStatsAggregator.normalizeEvalY(ScoreType.CP, 0)
        assertEquals(0.0f, yCpZero, 1e-4f)

        val yMate1 = JournalStatsAggregator.normalizeEvalY(ScoreType.MATE, 1)
        val yMate10 = JournalStatsAggregator.normalizeEvalY(ScoreType.MATE, 10)
        assertEquals(1.0f, yMate1, 1e-4f)
        assertTrue(yMate10 in 0.96f..0.999f)

        val yTbWin = JournalStatsAggregator.normalizeEvalY(ScoreType.TABLEBASE, 19_950)
        assertEquals(0.96f, yTbWin, 1e-4f)

        val points = JournalStatsAggregator.buildEvalGraphPoints(
            listOf(
                EvalPointTuple(1L, 1, "e4", GamePhase.OPENING, ScoreType.CP, 30, null, null, null, 0.2, MoveClassification.BEST),
                EvalPointTuple(2L, 2, "f6", GamePhase.OPENING, ScoreType.CP, 320, null, null, null, 25.0, MoveClassification.BLUNDER)
            )
        )
        assertEquals(3, points.size)
        assertFalse(points[1].showMarker)
        assertTrue(points[2].showMarker)
    }

    @Test
    fun formatGamePgn_emitsEvalClockAndNagTags() {
        val game = GameEntity(
            id = 1L,
            gameUuid = "u1",
            dedupHash = null,
            source = GameSource.PLAYED,
            whiteName = "Alice",
            blackName = "Bob",
            whiteElo = 1600,
            blackElo = 1550,
            playerColor = PlayerColor.WHITE,
            result = GameResult.WHITE_WIN,
            termination = "CHECKMATE",
            timeControl = "300+0",
            ecoCode = "C20",
            openingName = "King's Pawn",
            startedAt = 1_767_225_600_000L, // 2026-01-01 UTC
            endedAt = 1_767_225_900_000L,
            plyCount = 2,
            isReviewed = true,
            whiteAccuracy = 92.3,
            blackAccuracy = 70.1,
            initialFen = FenCodec.STARTPOS_FEN,
            notes = "Clean win",
            updatedAt = 1_767_225_900_000L
        )
        val moves = listOf(
            moveWithAnalysis(10L, 1, "e4", MoveClassification.BEST, 99.0, 0.0, scoreCp = 45, clockMs = 295_000L),
            moveWithAnalysis(11L, 2, "g5", MoveClassification.BLUNDER, 20.0, 28.0, scoreCp = 250, clockMs = 280_500L, parentId = 10L)
        )
        val pgn = PgnIoService.formatGamePgn(
            game = game,
            movesWithAnalysis = moves,
            options = PgnExportOptions(includePrivateMetadata = true),
            zoneId = ZoneOffset.UTC
        )
        assertTrue(pgn.contains("[Date \"2026.01.01\"]"))
        assertTrue(pgn.contains("[White \"Alice\"]"))
        assertTrue(pgn.contains("[CatChessAccuracyWhite \"92.3\"]"))
        assertTrue(pgn.contains("[%eval 0.45]"))
        assertTrue(pgn.contains("[%clk 0:04:55]"))
        assertTrue(pgn.contains("[%clk 0:04:40.5]"))
        assertTrue(pgn.contains("\$4"))
        assertNotNull(pgn)
    }

    private fun dailyRow(
        date: String,
        played: Int,
        reviewed: Int,
        wins: Int = 0,
        draws: Int = 0,
        losses: Int = 0,
        accSum: Double = 0.0,
        accCount: Int = 0,
        eloSum: Long = 0L,
        eloCount: Int = 0
    ) = UserStatsDailyEntity(
        statDate = date,
        source = GameSource.PLAYED,
        playerColor = PlayerColor.WHITE,
        gamesPlayed = played,
        gamesReviewed = reviewed,
        wins = wins,
        draws = draws,
        losses = losses,
        accuracySum = accSum,
        accuracyCount = accCount,
        openingAccSum = 0.0,
        openingAccCount = 0,
        middlegameAccSum = 0.0,
        middlegameAccCount = 0,
        endgameAccSum = 0.0,
        endgameAccCount = 0,
        estEloSum = eloSum,
        estEloCount = eloCount,
        totalMoves = 0,
        brilliantCount = 0,
        greatCount = 0,
        bestCount = 0,
        excellentCount = 0,
        goodCount = 0,
        bookCount = 0,
        inaccuracyCount = 0,
        mistakeCount = 0,
        missCount = 0,
        blunderCount = 0,
        motifCountsJson = "{}",
        updatedAt = 0L
    )

    private fun moveWithAnalysis(
        id: Long,
        ply: Int,
        san: String,
        classification: MoveClassification,
        accuracy: Double,
        deltaWinPct: Double,
        scoreCp: Int = 25,
        clockMs: Long? = null,
        parentId: Long? = null
    ): GameMoveWithAnalysis = GameMoveWithAnalysis(
        move = GameMoveEntity(
            id = id,
            gameId = 1L,
            parentMoveId = parentId,
            ply = ply,
            isMainLine = true,
            branchOrder = 0,
            uci = san,
            san = san,
            fenAfter = FenCodec.STARTPOS_FEN,
            zobristHash = id,
            clockRemainingMs = clockMs,
            thinkTimeMs = null,
            ecoCode = null,
            phase = GamePhase.OPENING
        ),
        analysis = MoveAnalysisEntity(
            id = id,
            moveId = id,
            positionCacheKey = null,
            engineVersion = "sf17",
            scoreType = ScoreType.CP,
            scoreValue = scoreCp,
            wdlWin = null,
            wdlDraw = null,
            wdlLoss = null,
            winPctBefore = 50.0,
            winPctAfter = 50.0 - deltaWinPct,
            deltaWinPct = deltaWinPct,
            moveAccuracy = accuracy,
            classification = classification,
            bestMoveUci = null,
            bestMoveSan = null,
            pv1Json = null,
            pv2Json = null,
            pv3Json = null,
            threatUci = null,
            threatSan = null,
            seeValue = 0,
            isSacrifice = false,
            motifsJson = "[]",
            depth = 16,
            multiPv = 2,
            nodes = 1000L,
            analyzedAt = 0L
        )
    )
}
