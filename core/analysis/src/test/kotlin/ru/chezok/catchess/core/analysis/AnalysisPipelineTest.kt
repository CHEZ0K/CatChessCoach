package ru.chezok.catchess.core.analysis

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.chess.GameNode
import ru.chezok.catchess.core.chess.Move
import ru.chezok.catchess.core.chess.Piece
import ru.chezok.catchess.core.chess.Position
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class AnalysisPipelineTest {

    private data class EngineCall(
        val fen: String,
        val movesFromStart: List<String>,
        val depth: Int,
        val moveTimeMs: Long,
        val multiPv: Int,
        val keepHash: Boolean
    )

    private class RecordingMockEngine(
        private val evalProvider: suspend (EngineCall) -> EngineEvaluationSnapshot = { call ->
            defaultSnapshot(call.fen, call.depth, call.multiPv, cpWhite = 0)
        }
    ) : EngineAnalysisPort {
        val calls = CopyOnWriteArrayList<EngineCall>()
        val stopCount = AtomicInteger(0)

        override suspend fun evaluate(
            fen: String,
            movesFromStart: List<String>,
            depth: Int,
            moveTimeMs: Long,
            multiPv: Int,
            keepHash: Boolean
        ): EngineEvaluationSnapshot {
            val call = EngineCall(fen, movesFromStart, depth, moveTimeMs, multiPv, keepHash)
            calls.add(call)
            return evalProvider(call)
        }

        override suspend fun stopCurrent() {
            stopCount.incrementAndGet()
        }
    }

    private fun buildGameTree(uciMoves: List<String>, startFen: String = FenCodec.STARTPOS_FEN): GameNode {
        val root = GameNode(ply = 0, fen = startFen)
        var current = root
        var pos = FenCodec.decode(startFen)
        for (uci in uciMoves) {
            val parsedMove = pos.findMoveByUci(uci)
                ?: parseUciSimple(pos, uci)
            val nextPos = pos.copy()
            nextPos.makeMove(parsedMove)
            current = current.findOrAddChild(
                move = parsedMove,
                san = uci,
                nextFen = FenCodec.encode(nextPos)
            )
            pos = nextPos
        }
        return root
    }

    private fun parseUciSimple(position: Position, uci: String): Move {
        val fromFile = uci[0] - 'a'
        val fromRank = uci[1] - '1'
        val toFile = uci[2] - 'a'
        val toRank = uci[3] - '1'
        val from = (fromRank shl 3) or fromFile
        val to = (toRank shl 3) or toFile
        val moving = position.pieceAt(from)
        val captured = position.pieceAt(to)
        val isCapture = captured != Piece.NONE
        val flags = if (isCapture) Move.FLAG_CAPTURE else Move.FLAG_NORMAL
        return Move.pack(
            from = from,
            to = to,
            piece = moving,
            captured = if (isCapture) captured else Move.NO_PIECE,
            flags = flags
        )
    }

    @Test
    fun backwardPassAndKeepHashArePreserved() = runTest {
        val root = buildGameTree(listOf("e2e4", "e7e5", "g1f3", "b8c6"))
        val mainlineFens = root.mainlineNodes().map { it.fen }

        val mockEngine = RecordingMockEngine()
        val pipeline = AnalysisPipeline(
            engine = mockEngine,
            openingBook = null
        )

        val config = AnalysisConfig(
            pass1Depth = 10,
            pass1MultiPv = 2,
            pass2Depth = 14,
            pass2MultiPv = 3,
            enableThreatArrow = false,
            skipBookMoves = false,
            useMemoryCache = false,
            usePersistentCache = false
        )

        val result = pipeline.analyzeGame(root, config)

        assertEquals(4, result.evaluations.size)
        val pass1Calls = mockEngine.calls.filter { it.depth == 10 }
        assertEquals(mainlineFens.reversed(), pass1Calls.map { it.fen })
        assertTrue(mockEngine.calls.all { it.keepHash })
        assertTrue(pass1Calls.all { it.multiPv == 2 })
        assertEquals(ReviewStage.COMPLETED, pipeline.progress.value.phase)
    }

    @Test
    fun skipsInternalBookMovesButAnalyzesExitBookPosition() = runTest {
        val root = buildGameTree(listOf("e2e4", "e7e5", "g1f3", "b8c6"))
        val mainline = root.mainlineNodes()
        val bookPlies = setOf(1, 2) // 1. e4 e5 are book; ply 2 is exitBookPly

        val book = object : OpeningBookPort {
            override fun isBookPosition(fen: String, uciMovesSoFar: List<String>): OpeningMatch? {
                if (uciMovesSoFar.size in bookPlies) {
                    return OpeningMatch(
                        ecoCode = "C20",
                        name = "King's Pawn Game",
                        matchedPly = uciMovesSoFar.size
                    )
                }
                return null
            }
        }

        val mockEngine = RecordingMockEngine()
        val pipeline = AnalysisPipeline(
            engine = mockEngine,
            openingBook = book
        )

        val config = AnalysisConfig(
            pass1Depth = 10,
            enableThreatArrow = false,
            skipBookMoves = true,
            useMemoryCache = false,
            usePersistentCache = false
        )

        val result = pipeline.analyzeGame(root, config)

        val evaluatedFens = mockEngine.calls.filter { it.depth == 10 }.map { it.fen }
        // Must skip ply 0 and ply 1, and MUST evaluate ply 4, ply 3, and exit ply 2.
        assertEquals(
            listOf(
                mainline[4].fen,
                mainline[3].fen,
                mainline[2].fen
            ),
            evaluatedFens
        )
        assertEquals(4, result.evaluations.size)
        assertTrue(result.evaluations[0].classification.name == "BOOK")
        assertTrue(result.evaluations[1].classification.name == "BOOK")
    }

    @Test
    fun pass2DeepensCriticalPositionsOnLargeDelta() = runTest {
        val root = buildGameTree(listOf("e2e4", "e7e5", "g1f3"))
        val mainline = root.mainlineNodes()
        val fenBeforeBlunder = mainline[1].fen
        val fenAfterBlunder = mainline[2].fen

        val mockEngine = RecordingMockEngine { call ->
            when (call.fen) {
                fenBeforeBlunder -> defaultSnapshot(call.fen, call.depth, call.multiPv, cpWhite = 10)
                fenAfterBlunder -> defaultSnapshot(call.fen, call.depth, call.multiPv, cpWhite = 450)
                else -> defaultSnapshot(call.fen, call.depth, call.multiPv, cpWhite = 10)
            }
        }

        val pipeline = AnalysisPipeline(engine = mockEngine)
        val config = AnalysisConfig(
            pass1Depth = 10,
            pass1MultiPv = 2,
            pass2Depth = 16,
            pass2MultiPv = 3,
            criticalDeltaThreshold = 8.0,
            maxCriticalPositions = 10,
            enableThreatArrow = false,
            skipBookMoves = false,
            useMemoryCache = false,
            usePersistentCache = false
        )

        val result = pipeline.analyzeGame(root, config)

        val pass2Calls = mockEngine.calls.filter { it.depth == 16 && it.multiPv == 3 }
        assertTrue(pass2Calls.any { it.fen == fenBeforeBlunder })
        assertTrue(result.deepenedCount >= 1)
        assertTrue(result.evaluations.first { it.ply == 2 }.wasDeepened)
    }

    @Test
    fun threatArrowResetsHalfMoveClockAt99() {
        val fen99 = "8/8/8/4k3/8/4K3/4R3/8 w - - 99 60"
        val nullFen99 = AnalysisPipeline.toNullMoveFen(fen99)
        assertEquals("8/8/8/4k3/8/4K3/4R3/8 b - - 0 60", nullFen99)

        val fen100 = "8/8/8/4k3/8/4K3/4R3/8 b - - 100 60"
        val nullFen100 = AnalysisPipeline.toNullMoveFen(fen100)
        assertEquals("8/8/8/4k3/8/4K3/4R3/8 w - - 0 61", nullFen100)

        val fenNormal = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1"
        val nullFenNormal = AnalysisPipeline.toNullMoveFen(fenNormal)
        assertEquals("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 1 2", nullFenNormal)
    }

    @Test
    fun threatArrowInPipelineResetsClockAndBuildsCheckWithoutNullMove() = runTest {
        val fen99 = "4k3/8/8/8/8/8/R7/4K3 w - - 99 50"
        val root99 = buildGameTree(listOf("a2a3"), startFen = fen99)

        val mockEngine = RecordingMockEngine { call ->
            if (call.depth == 8) {
                defaultSnapshot(call.fen, call.depth, call.multiPv, cpWhite = -100, bestMove = "e8d7")
            } else {
                defaultSnapshot(call.fen, call.depth, call.multiPv, cpWhite = 500)
            }
        }
        val pipeline = AnalysisPipeline(engine = mockEngine)
        val config = AnalysisConfig(
            pass1Depth = 10,
            pass2Depth = 14,
            threatDepth = 8,
            enableThreatArrow = true,
            skipBookMoves = false,
            useMemoryCache = false,
            usePersistentCache = false
        )

        val result = pipeline.analyzeGame(root99, config)
        val threatCalls = mockEngine.calls.filter { it.depth == 8 }
        assertTrue(threatCalls.isNotEmpty())
        // Every null-move threat call for a 99/100 clock position must have halfMoveClock == 0.
        assertTrue(threatCalls.all { it.fen.split(" ")[4] == "0" })
        assertNotNull(result.evaluations.first().threat)
        assertFalse(result.evaluations.first().threat!!.isCheckOnBoard)

        // Check position: white king in check from black rook on e8 -> no null-move call for that position.
        val checkFen = "4r2k/8/8/8/8/8/8/4K3 w - - 0 1"
        val checkRoot = buildGameTree(listOf("e1d1"), startFen = checkFen)
        val checkEngine = RecordingMockEngine()
        val checkPipeline = AnalysisPipeline(engine = checkEngine)
        val checkResult = checkPipeline.analyzeGame(checkRoot, config.copy(maxCriticalPositions = 0))
        // Ply 0 (white king in check) must NOT trigger a null-move threat search.
        val checkNullCalls = checkEngine.calls.filter { it.depth == 8 && it.fen.startsWith("4r2k/8/8/8/8/8/8/4K3") }
        assertTrue(checkNullCalls.isEmpty())
        assertNotNull(checkResult)
    }

    @Test
    fun pauseResumeAndCancelControlPipelineLifecycle() = runTest {
        val root = buildGameTree(listOf("e2e4", "e7e5", "g1f3", "b8c6"))
        val firstCallStarted = CompletableDeferred<Unit>()

        val mockEngine = RecordingMockEngine { call ->
            if (!firstCallStarted.isCompleted) {
                firstCallStarted.complete(Unit)
            }
            delay(10)
            defaultSnapshot(call.fen, call.depth, call.multiPv, cpWhite = 0)
        }

        val pipeline = AnalysisPipeline(engine = mockEngine)
        val config = AnalysisConfig(
            pass1Depth = 10,
            enableThreatArrow = false,
            skipBookMoves = false,
            maxCriticalPositions = 0,
            useMemoryCache = false,
            usePersistentCache = false
        )

        val job = async { pipeline.analyzeGame(root, config) }
        firstCallStarted.await()

        pipeline.pause()
        assertTrue(pipeline.progress.value.isPaused)
        assertTrue(mockEngine.stopCount.get() >= 1)

        val callsWhilePaused = mockEngine.calls.size
        delay(30)
        assertEquals(callsWhilePaused, mockEngine.calls.size)

        pipeline.resume()
        assertFalse(pipeline.progress.value.isPaused)
        val completed = job.await()
        assertEquals(4, completed.evaluations.size)
        assertEquals(ReviewStage.COMPLETED, pipeline.progress.value.phase)

        // Cancel test
        val cancelEngine = RecordingMockEngine { call ->
            delay(5)
            defaultSnapshot(call.fen, call.depth, call.multiPv, cpWhite = 0)
        }
        val cancelPipeline = AnalysisPipeline(engine = cancelEngine)
        val cancelJob = async {
            runCatching { cancelPipeline.analyzeGame(root, config) }
        }
        delay(1)
        cancelPipeline.cancel()
        val cancelOutcome = cancelJob.await()
        assertTrue(cancelOutcome.isFailure)
        assertEquals(ReviewStage.CANCELLED, cancelPipeline.progress.value.phase)
        assertTrue(cancelEngine.stopCount.get() >= 1)
    }

    @Test
    fun lruMemoryCacheEvictsOldestAndDominatesRequests() = runTest {
        val cache = LruEvalMemoryCache(maxEntries = 2)
        val k1 = AnalysisCacheKey("fen1", 0, "sf17", 12, 2)
        val k2 = AnalysisCacheKey("fen2", 0, "sf17", 12, 2)
        val k3 = AnalysisCacheKey("fen3", 0, "sf17", 14, 3)

        cache.put(k1, defaultSnapshot("fen1", 12, 2, 10))
        cache.put(k2, defaultSnapshot("fen2", 12, 2, 20))
        // Touch k1 so k2 becomes least recently used.
        assertNotNull(cache.get(k1))
        cache.put(k3, defaultSnapshot("fen3", 14, 3, 30))

        assertEquals(2, cache.size())
        assertNull(cache.get(k2))
        assertNotNull(cache.get(k1))
        // Dominating lookup: fen3 stored at depth 14 / multiPv 3 satisfies depth 10 / multiPv 2.
        val dominating = cache.findDominating("fen3", 0, "sf17", minDepth = 10, minMultiPv = 2)
        assertNotNull(dominating)
        assertEquals(14, dominating!!.depth)
        // Does not match higher requirement or wrong bucket.
        assertNull(cache.findDominating("fen3", 0, "sf17", minDepth = 16, minMultiPv = 2))
        assertNull(cache.findDominating("fen3", 1, "sf17", minDepth = 10, minMultiPv = 2))
    }

    @Test
    fun pipelineReusesL1CacheAcrossRuns() = runTest {
        val root = buildGameTree(listOf("e2e4", "e7e5"))
        val sharedCache = LruEvalMemoryCache(maxEntries = 64)
        val mockEngine = RecordingMockEngine()
        val pipeline = AnalysisPipeline(engine = mockEngine, memoryCache = sharedCache)
        val config = AnalysisConfig(
            pass1Depth = 10,
            maxCriticalPositions = 0,
            enableThreatArrow = false,
            skipBookMoves = false,
            useMemoryCache = true,
            usePersistentCache = false
        )

        val firstRun = pipeline.analyzeGame(root, config)
        val callsAfterFirst = mockEngine.calls.size
        assertEquals(0, firstRun.cacheHits)
        assertEquals(3, callsAfterFirst)

        val secondRun = pipeline.analyzeGame(root, config)
        assertEquals(callsAfterFirst, mockEngine.calls.size)
        assertEquals(3, secondRun.cacheHits)
    }

    @Test
    fun sandboxPreemptsAndUsesKeepHash() = runTest {
        val mockEngine = RecordingMockEngine()
        val pipeline = AnalysisPipeline(engine = mockEngine)
        val snap = pipeline.analyzeSandboxPosition(
            fen = FenCodec.STARTPOS_FEN,
            depth = 15,
            multiPv = 3
        )
        assertEquals(15, snap.depth)
        assertEquals(3, snap.multiPv)
        assertEquals(1, mockEngine.stopCount.get())
        assertTrue(mockEngine.calls.single().keepHash)
    }

    companion object {
        private fun defaultSnapshot(
            fen: String,
            depth: Int,
            multiPv: Int,
            cpWhite: Int,
            bestMove: String = "e2e4"
        ): EngineEvaluationSnapshot {
            val lines = (1..multiPv).map { rank ->
                PvLine(
                    rank = rank,
                    scoreWhite = ScoreValue.fromCp(cpWhite - (rank - 1) * 30),
                    wdlMover = null,
                    movesUci = listOf(bestMove),
                    depth = depth,
                    nodes = 1000L * depth,
                    tbHits = 0L
                )
            }
            return EngineEvaluationSnapshot(
                normalizedFenKey = fen.split(" ").take(4).joinToString(" "),
                depth = depth,
                multiPv = multiPv,
                lines = lines,
                tbHits = 0L,
                nodes = 1000L * depth
            )
        }
    }
}
