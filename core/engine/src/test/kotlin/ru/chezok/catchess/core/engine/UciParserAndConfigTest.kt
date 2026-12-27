package ru.chezok.catchess.core.engine

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

class UciParserAndConfigTest {

    // --- UciParser: option ---

    @Test
    fun parseOption_supportsAllTypesAndSpacesInNames() {
        val check = UciParser.parseOption("option name UCI_ShowWDL type check default false")
        assertEquals(UciOptionSpec.Check("UCI_ShowWDL", false), check)

        val spin = UciParser.parseOption("option name Move Overhead type spin default 10 min 0 max 5000")
        assertEquals(UciOptionSpec.Spin("Move Overhead", 10, 0, 5000), spin)

        val combo = UciParser.parseOption(
            "option name Style type combo default Normal var Solid var Normal var Risky"
        )
        assertEquals(
            UciOptionSpec.Combo("Style", "Normal", listOf("Solid", "Normal", "Risky")),
            combo,
        )

        val button = UciParser.parseOption("option name Clear Hash type button")
        assertEquals(UciOptionSpec.Button("Clear Hash"), button)

        val stringOpt = UciParser.parseOption("option name Debug Log File type string default <empty>")
        assertEquals(UciOptionSpec.StringOpt("Debug Log File", ""), stringOpt)

        val evalFile = UciParser.parseOption("option name EvalFile type string default nn-1c0000000000.nnue")
        assertEquals(UciOptionSpec.StringOpt("EvalFile", "nn-1c0000000000.nnue"), evalFile)
    }

    // --- UciParser: info ---

    @Test
    fun parseInfo_fullLineWithBoundsWdlAndPv() {
        val line = "info depth 22 seldepth 31 multipv 2 score cp -42 lowerbound " +
            "wdl 120 760 120 nodes 1234567 nps 890123 hashfull 456 tbhits 12 time 1387 " +
            "pv e2e4 e7e5 g1f3 b8c6"
        val info = UciParser.parseInfo(line, generationId = 7L)
        assertNotNull(info)
        info!!
        assertEquals(7L, info.generationId)
        assertEquals(22, info.depth)
        assertEquals(31, info.selDepth)
        assertEquals(2, info.multiPv)
        assertEquals(UciScore.Cp(-42, ScoreBound.LOWER), info.score)
        assertEquals(WdlStats(120, 760, 120), info.wdl)
        assertEquals(1000, info.wdl!!.totalPermille)
        assertEquals(1234567L, info.nodes)
        assertEquals(890123L, info.nps)
        assertEquals(456, info.hashFullPermille)
        assertEquals(12L, info.tbHits)
        assertEquals(1387L, info.timeMs)
        assertEquals(listOf("e2e4", "e7e5", "g1f3", "b8c6"), info.pv)
        assertFalse(info.isProgressOnly)
    }

    @Test
    fun parseInfo_handlesMateZeroNegativeMateAndUpperbound() {
        val mateZero = UciParser.parseInfo("info depth 0 score mate 0", generationId = 1L)
        assertEquals(UciScore.Mate(0, ScoreBound.EXACT), mateZero!!.score)

        val mateNeg = UciParser.parseInfo("info depth 14 score mate -3 upperbound pv e1e2", generationId = 2L)
        assertEquals(UciScore.Mate(-3, ScoreBound.UPPER), mateNeg!!.score)
        assertEquals(listOf("e1e2"), mateNeg.pv)
    }

    @Test
    fun parseInfo_clampsLongOverflowAndHandlesTablebaseScore() {
        val line = "info depth 18 score cp 20000 nodes 99999999999999999999 " +
            "nps 18446744073709551615 tbhits 312 time 100 pv h5g5"
        val info = UciParser.parseInfo(line, generationId = 3L)!!
        assertEquals(Long.MAX_VALUE, info.nodes)
        assertEquals(Long.MAX_VALUE, info.nps)
        assertEquals(312L, info.tbHits)
        assertEquals(UciScore.Tablebase(isWin = true, rawCp = 20000, bound = ScoreBound.EXACT), info.score)

        val tbLoss = UciParser.parseInfo("info depth 10 score cp -19500 tbhits 5 pv a1a2", generationId = 3L)!!
        assertEquals(UciScore.Tablebase(isWin = false, rawCp = -19500, bound = ScoreBound.EXACT), tbLoss.score)

        val nonTbHigh = UciParser.parseInfo("info depth 10 score cp 19500 tbhits 0 pv a1a2", generationId = 3L)!!
        assertEquals(UciScore.Cp(19500, ScoreBound.EXACT), nonTbHigh.score)
    }

    @Test
    fun parseInfo_handlesProgressOnlyInfoStringUnknownTokensAndTrailingInvalidPv() {
        val progress = UciParser.parseInfo("info depth 12 currmove e2e4 currmovenumber 3", generationId = 4L)!!
        assertTrue(progress.isProgressOnly)
        assertEquals("e2e4", progress.currMove)
        assertEquals(3, progress.currMoveNumber)

        val parsedString = UciParser.parseLine("info string NNUE evaluation using nn-1c0000000000.nnue", 4L)
        assertTrue(parsedString is UciParser.ParsedLine.InfoString)
        assertEquals(
            "NNUE evaluation using nn-1c0000000000.nnue",
            (parsedString as UciParser.ParsedLine.InfoString).text,
        )

        val unknownAndTrailing = UciParser.parseInfo(
            "info depth 10 futureflag xyz score cp 15 wdl 333 334 332 pv e2e4 BADTOKEN g1f3",
            generationId = 5L,
        )!!
        assertEquals(UciScore.Cp(15), unknownAndTrailing.score)
        assertEquals(999, unknownAndTrailing.wdl!!.totalPermille)
        assertEquals(listOf("e2e4"), unknownAndTrailing.pv)
    }

    // --- UciParser: bestmove ---

    @Test
    fun parseBestMove_handlesAllEdgeCases() {
        val normal = UciParser.parseBestMove("bestmove e2e4 ponder e7e5", generationId = 10L)!!
        assertEquals("e2e4", normal.bestMove)
        assertEquals("e7e5", normal.ponderMove)
        assertFalse(normal.isNone)

        val noPonder = UciParser.parseBestMove("bestmove e7e8q", generationId = 11L)!!
        assertEquals("e7e8q", noPonder.bestMove)
        assertNull(noPonder.ponderMove)
        assertFalse(noPonder.isNone)

        val ponderNone = UciParser.parseBestMove("bestmove d2d4 ponder (none)", generationId = 12L)!!
        assertEquals("d2d4", ponderNone.bestMove)
        assertNull(ponderNone.ponderMove)

        val none = UciParser.parseBestMove("bestmove (none)", generationId = 13L)!!
        assertNull(none.bestMove)
        assertNull(none.ponderMove)
        assertTrue(none.isNone)

        val zeros = UciParser.parseBestMove("bestmove 0000", generationId = 14L)!!
        assertNull(zeros.bestMove)
        assertTrue(zeros.isNone)
    }

    @Test
    fun goParams_putsSearchMovesLastAndValidatesConstraints() {
        val cmd = GoParams(
            wtimeMs = 60_000,
            btimeMs = 60_000,
            wincMs = 1_000,
            bincMs = 1_000,
            depth = 14,
            searchMoves = listOf("e2e4", "d2d4"),
        ).toUciCommand()
        assertTrue(cmd.endsWith("searchmoves e2e4 d2d4"))
        assertFalse(cmd.contains("infinite"))

        val defaultInfinite = GoParams().toUciCommand()
        assertEquals("go infinite", defaultInfinite)

        var threw = false
        try {
            GoParams(infinite = true, moveTimeMs = 500)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    // --- CpuDetector ---

    @Test
    fun cpuDetector_parsesTokensWithoutSubstringFalsePositives() {
        val info = """
            processor   : 0
            Features    : fp asimd evtstrm crc32 asimddp_fake
            Features    : fp asimd asimddp i8mm
        """.trimIndent()
        val (dotProd, i8mm) = CpuDetector.parseProcCpuinfoFeatures(info)
        assertTrue(dotProd)
        assertTrue(i8mm)

        val negativeInfo = "Features : fp asimd asimddp2 myi8mm"
        val (negDot, negI8) = CpuDetector.parseProcCpuinfoFeatures(negativeInfo)
        assertFalse(negDot)
        assertFalse(negI8)
    }

    // --- StockfishConfigValidator: optimalThreads & computeHardHashCapMb ---

    @Test
    fun optimalThreads_handlesHeterogeneousAndThermalScaling() {
        // 1xPrime + 3xBig + 4xLittle (1+3+4 flagship)
        val flagshipFreqs = listOf(3_200_000L, 2_800_000L, 2_800_000L, 2_800_000L, 2_000_000L, 2_000_000L, 2_000_000L, 2_000_000L)
        assertEquals(1, StockfishConfigValidator.optimalThreads(8, flagshipFreqs, StockfishPreset.LIGHTNING))
        assertEquals(2, StockfishConfigValidator.optimalThreads(8, flagshipFreqs, StockfishPreset.BALANCED, isUiInteractive = true))
        assertEquals(4, StockfishConfigValidator.optimalThreads(8, flagshipFreqs, StockfishPreset.MAX_STRENGTH, isUiInteractive = false))
        assertEquals(3, StockfishConfigValidator.optimalThreads(8, flagshipFreqs, StockfishPreset.DEEP_ANALYSIS, isUiInteractive = true))

        // Thermal throttling
        assertEquals(
            1,
            StockfishConfigValidator.optimalThreads(
                8,
                flagshipFreqs,
                StockfishPreset.MAX_STRENGTH,
                isUiInteractive = false,
                thermalLevel = ThermalLevel.SEVERE,
            ),
        )
        assertEquals(
            3,
            StockfishConfigValidator.optimalThreads(
                8,
                flagshipFreqs,
                StockfishPreset.MAX_STRENGTH,
                isUiInteractive = false,
                thermalLevel = ThermalLevel.MODERATE,
            ),
        )

        // 2xA78 (2.2GHz) + 6xA55 (1.8GHz) using cpu_capacity (EAS)
        val midFreqs = listOf(2_200_000L, 2_200_000L, 1_800_000L, 1_800_000L, 1_800_000L, 1_800_000L, 1_800_000L, 1_800_000L)
        val midCaps = listOf(1024, 1024, 380, 380, 380, 380, 380, 380)
        val topo = CpuTopologyClassifier.classify(8, midFreqs, midCaps)
        assertEquals(2, topo.fastCoreCount)
        assertEquals(6, topo.littleCount)
        assertEquals(1, StockfishConfigValidator.optimalThreads(8, midFreqs, StockfishPreset.BALANCED, coreCapacities = midCaps))
        assertEquals(2, StockfishConfigValidator.optimalThreads(8, midFreqs, StockfishPreset.MAX_STRENGTH, coreCapacities = midCaps, isUiInteractive = false))
    }

    @Test
    fun computeHardHashCapMb_respectsLmkBoundsAndPowerOfTwo() {
        val dummyTopo = CpuTopologyClassifier.classify(8, List(8) { 2_000_000L })

        val lowMemoryHw = HardwareCapabilities(
            cpuTopology = dummyTopo,
            totalMemMb = 8_000L,
            availMemMb = 500L,
            lowMemThresholdMb = 200L,
            isLowMemoryNow = true,
            isLowRamDevice = false,
            thermalLevel = ThermalLevel.NOMINAL,
            isPowerSaveMode = false,
            batteryPercent = 80,
            isCharging = false,
        )
        assertEquals(16, StockfishConfigValidator.computeHardHashCapMb(lowMemoryHw, isProManual = true))

        val lowRamHw = lowMemoryHw.copy(
            totalMemMb = 2_800L,
            availMemMb = 1_100L,
            isLowMemoryNow = false,
            isLowRamDevice = true,
        )
        assertEquals(64, StockfishConfigValidator.computeHardHashCapMb(lowRamHw, isProManual = false))

        val eightGbHw = lowMemoryHw.copy(
            totalMemMb = 8_192L,
            availMemMb = 4_200L,
            lowMemThresholdMb = 300L,
            isLowMemoryNow = false,
        )
        assertEquals(512, StockfishConfigValidator.computeHardHashCapMb(eightGbHw, isProManual = false))

        val sixteenGbHw = lowMemoryHw.copy(
            totalMemMb = 16_384L,
            availMemMb = 10_000L,
            lowMemThresholdMb = 400L,
            isLowMemoryNow = false,
        )
        assertEquals(512, StockfishConfigValidator.computeHardHashCapMb(sixteenGbHw, isProManual = false))
        assertEquals(2048, StockfishConfigValidator.computeHardHashCapMb(sixteenGbHw, isProManual = true))
    }

    @Test
    fun configValidator_resolveClampsAndNeverEmitsForbiddenOptions() {
        val topo = CpuTopologyClassifier.classify(8, List(4) { 2_800_000L } + List(4) { 1_800_000L })
        val hw = HardwareCapabilities(
            cpuTopology = topo,
            totalMemMb = 4_096L,
            availMemMb = 2_200L,
            lowMemThresholdMb = 200L,
            isLowMemoryNow = false,
            isLowRamDevice = false,
            thermalLevel = ThermalLevel.MODERATE,
            isPowerSaveMode = false,
            batteryPercent = 15,
            isCharging = false,
        )
        val config = StockfishProConfig(
            preset = StockfishPreset.MAX_STRENGTH,
            hashMbOverride = 1024,
            multiPv = 3,
            ponder = true,
            syzygy = SyzygySettings(path = "/syzygy", probeLimit = 7),
        )
        val resolved = StockfishConfigValidator.resolve(
            config = config,
            hw = hw,
            isUiInteractive = true,
            isMaxStrengthGame = true,
            maxInstalledSyzygyPieces = 5,
        )
        assertEquals(1, resolved.effectiveMultiPv)
        assertFalse(resolved.effectivePonder)
        assertTrue(resolved.effectiveHashMb <= resolved.hardHashCapMb)
        assertEquals(5, resolved.syzygy.probeLimit)
        assertTrue(resolved.warnings.any { it.code == WarningCode.HASH_CLAMPED_FOR_LMK })
        assertTrue(resolved.warnings.any { it.code == WarningCode.MULTIPV_STRENGTH_LOSS_IN_MAX_MODE })
        assertTrue(resolved.warnings.any { it.code == WarningCode.PONDER_DISABLED_LOW_BATTERY_OR_THERMAL })

        val uciOptions = StockfishConfigValidator.toUciOptions(resolved)
        assertFalse(uciOptions.containsKey("UCI_AnalyseMode"))
        assertFalse(uciOptions.containsKey("UCI_ShowRefutations"))
    }

    // --- BotPersonalityEngine ---

    @Test
    fun botPersonalityEngine_tiersAndAntiBlunderFilters() {
        val engine = DefaultBotPersonalityEngine()

        assertEquals(BotTier.EXTERNAL_SOFTMAX, BotProfile("a", "a", "a", 400).tier)
        assertEquals(BotTier.EXTERNAL_SOFTMAX, BotProfile("b", "b", "b", 1319).tier)
        assertEquals(BotTier.NATIVE_UCI_ELO, BotProfile("c", "c", "c", 1320).tier)
        assertEquals(BotTier.NATIVE_UCI_ELO, BotProfile("d", "d", "d", 3190).tier)
        assertEquals(BotTier.MAX_STRENGTH, BotProfile("e", "e", "e", 3200).tier)

        val clubBot = BotPresets.byId("club_1200")!!
        val cmd = engine.buildSearchCommand(clubBot, ply = 10, isTacticalTension = false)
        assertFalse(cmd.uciLimitStrength)
        assertEquals(5, cmd.multiPv)
        assertNotNull(cmd.depthCap)
        assertNotNull(cmd.nodesCap)

        // Anti-mate-in-1 filter for 1000+ Elo always avoids blunder.
        val mateCandidates = listOf(
            BotCandidateMove(1, "a1a2", cpScore = 50, mateIn = null, styleFeatures = MoveStyleFeatures(allowsMateInOne = false)),
            BotCandidateMove(2, "b1b2", cpScore = 40, mateIn = null, styleFeatures = MoveStyleFeatures(allowsMateInOne = true)),
        )
        repeat(20) { seed ->
            val decision = engine.selectMove(clubBot, mateCandidates, random = Random(seed))
            assertEquals("a1a2", decision.uci)
        }

        // Own mate-in-1 is always played at 800+.
        val winMateCandidates = listOf(
            BotCandidateMove(1, "h5f7", cpScore = null, mateIn = 1, styleFeatures = MoveStyleFeatures(deliversMateInOne = true)),
            BotCandidateMove(2, "d2d3", cpScore = 200, mateIn = null),
        )
        assertEquals("h5f7", engine.selectMove(clubBot, winMateCandidates, random = Random(42)).uci)

        // Think time clamps: book move in 400..1200 ms, severe time trouble <= 12%.
        val bookTime = engine.computeThinkTimeMs(
            clubBot,
            ThinkTimeContext(
                ply = 4,
                pieceCount = 32,
                legalMoveCount = 20,
                isBookMove = true,
                isInCheck = false,
                selectedIsCapture = false,
                topGapWinPercent = 0.0,
                evalSwingWinPercent = 0.0,
                remainingClockMs = 60_000L,
            ),
            random = Random(1),
        )
        assertTrue(bookTime in 400L..1200L)

        val panicTime = engine.computeThinkTimeMs(
            clubBot,
            ThinkTimeContext(
                ply = 40,
                pieceCount = 12,
                legalMoveCount = 20,
                isBookMove = false,
                isInCheck = true,
                selectedIsCapture = false,
                topGapWinPercent = 1.0,
                evalSwingWinPercent = 10.0,
                remainingClockMs = 4_000L,
            ),
            random = Random(1),
        )
        assertTrue(panicTime in 120L..480L)
    }

    // --- PolyglotBookReader & PolyglotZobristHasher ---

    @Test
    fun polyglotBookReader_unsignedBinarySearchAndCastlingConversion() {
        val highKey = 0xF000_0000_0000_0001UL
        val lowKey = 0x0000_0000_0000_0010UL

        // Encode White castle kingside e1h1 -> e1g1
        val castleMove = PolyglotMove.encode(srcFile = 4, srcRank = 0, dstFile = 7, dstRank = 0)
        // Encode normal move e2e4
        val pawnMove = PolyglotMove.encode(srcFile = 4, srcRank = 1, dstFile = 4, dstRank = 3)

        val buf = ByteBuffer.allocate(3 * PolyglotBookReader.ENTRY_SIZE_BYTES).order(ByteOrder.BIG_ENDIAN)
        // Entry 0: low key
        buf.putLong(lowKey.toLong()).putShort(pawnMove.raw.toShort()).putShort(100).putInt(0)
        // Entry 1: high key, lower weight
        buf.putLong(highKey.toLong()).putShort(pawnMove.raw.toShort()).putShort(50).putInt(0)
        // Entry 2: high key, higher weight (castling)
        buf.putLong(highKey.toLong()).putShort(castleMove.raw.toShort()).putShort(200).putInt(0)

        val reader = PolyglotBookReader.fromBytes("test", buf.array())
        assertTrue(reader.isValid)
        assertEquals(3L, reader.entryCount)
        assertEquals(2, reader.lookup(highKey).size)
        assertEquals(1, reader.lookup(lowKey).size)

        val castleFen = "r3k2r/pppppppp/8/8/8/8/PPPPPPPP/R3K2R w KQkq - 0 1"
        val picked = reader.pickMove(
            fen = castleFen,
            key = highKey,
            currentPly = 4,
            legalMovesUci = setOf("e1g1", "e2e4"),
            params = BookSelectionParams(minWeight = 10, topK = 5, temperature = 0.0),
        )
        assertNotNull(picked)
        assertEquals("e1g1", picked!!.uci)

        val picked960 = reader.pickMove(
            fen = castleFen,
            key = highKey,
            currentPly = 4,
            legalMovesUci = setOf("e1h1", "e2e4"),
            params = BookSelectionParams(minWeight = 10, topK = 5, temperature = 0.0, chess960 = true),
        )
        assertEquals("e1h1", picked960!!.uci)
    }

    @Test
    fun polyglotZobristHasher_xorsTurnKeyOnlyOnWhiteAndAdjacentEpOnly() {
        val keys = ULongArray(PolyglotRandomKeys.KEY_COUNT) { idx ->
            (idx.toULong() + 1UL) * 0x9E3779B97F4A7C15UL
        }
        val hasher = PolyglotZobristHasher(keys)

        val whiteNoEp = hasher.computeKeyFromFen("8/8/8/8/4P3/8/8/8 w - - 0 1")
        val blackNoEp = hasher.computeKeyFromFen("8/8/8/8/4P3/8/8/8 b - - 0 1")
        assertEquals(keys[PolyglotRandomKeys.TURN_INDEX], whiteNoEp xor blackNoEp)

        // Black to move with ep e3, NO black pawn on d4/f4 -> ep hash must NOT be XOR'd.
        val blackFakeEp = hasher.computeKeyFromFen("8/8/8/8/4P3/8/8/8 b - e3 0 1")
        assertEquals(blackNoEp, blackFakeEp)

        // White to move with ep f6, white pawn on e5 -> ep hash MUST be XOR'd.
        val whiteNoEp5 = hasher.computeKeyFromFen("8/8/8/4Pp2/8/8/8/8 w - - 0 3")
        val whiteRealEp5 = hasher.computeKeyFromFen("8/8/8/4Pp2/8/8/8/8 w - f6 0 3")
        assertNotEquals(whiteNoEp5, whiteRealEp5)
        assertEquals(keys[PolyglotRandomKeys.EN_PASSANT_OFFSET + 5], whiteNoEp5 xor whiteRealEp5)
    }

    // --- EcoOpeningDetector & SyzygySupport ---

    @Test
    fun ecoOpeningDetector_matchesLongestPrefixInRuAndEn() {
        val detector = BuiltInEcoOpeningDetector()
        val najdorf = listOf("e4", "c5", "Nf3", "d6", "d4", "cxd4", "Nxd4", "Nf6", "Nc3", "a6", "Be3")
        val match = detector.detectLongestMatchBySan(najdorf)
        assertNotNull(match)
        assertEquals("B90", match!!.entry.ecoCode)
        assertEquals(10, match.matchedPly)
        assertFalse(match.isExactCurrentPosition)
        assertTrue(match.entry.localizedTitle(EcoLocale.RU).contains("Найдорфа"))
        assertTrue(match.entry.localizedTitle(EcoLocale.EN).contains("Najdorf"))
    }

    @Test
    fun syzygySupport_classifiesScoresWithoutConfusingTbWinAndMate() {
        assertEquals(
            SyzygyScoreKind.TB_WIN,
            SyzygySupport.classifyScore(20000, null, 12, 5, 5, true, false),
        )
        assertEquals(
            SyzygyScoreKind.NONE,
            SyzygySupport.classifyScore(null, 5, 12, 5, 5, true, false),
        )
        assertEquals(
            SyzygyScoreKind.CURSED_WIN,
            SyzygySupport.classifyScore(1, null, 4, 5, 5, true, false),
        )
        assertEquals(
            SyzygyScoreKind.TB_DRAW,
            SyzygySupport.classifyScore(0, null, 4, 5, 5, true, false),
        )
    }

    // --- StockfishEngine FSM ---

    private class FakeUciTransport(
        private val crashOnVariant: CpuVariant? = null,
        private val crashExitCode: Int = 132,
    ) : UciTransport {
        private val _lines = Channel<String>(Channel.UNLIMITED)
        override val lines: Flow<String> = _lines.receiveAsFlow()

        private val _stderr = MutableSharedFlow<String>(
            replay = 0,
            extraBufferCapacity = 16,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        override val stderrLines: Flow<String> = _stderr.asSharedFlow()

        override var activeVariant: CpuVariant? = null
            private set

        override var isAlive: Boolean = false
            private set

        val sentCommands = mutableListOf<String>()
        private var exitCode: Int? = null

        override suspend fun open(variant: CpuVariant): Result<Unit> {
            activeVariant = variant
            isAlive = true
            exitCode = null
            if (variant == crashOnVariant) {
                isAlive = false
                exitCode = crashExitCode
            }
            return Result.success(Unit)
        }

        override suspend fun send(command: String): Result<Unit> {
            sentCommands.add(command)
            when (command) {
                "uci" -> {
                    if (isAlive) {
                        _lines.trySend("id name Stockfish 17.1")
                        _lines.trySend("id author Stockfish Team")
                        _lines.trySend("option name Threads type spin default 1 min 1 max 1024")
                        _lines.trySend("option name Hash type spin default 16 min 1 max 33554432")
                        _lines.trySend("option name UCI_ShowWDL type check default false")
                        _lines.trySend("option name NumaPolicy type string default auto")
                        _lines.trySend("uciok")
                    }
                }
                "isready" -> if (isAlive) _lines.trySend("readyok")
                "stop" -> if (isAlive) _lines.trySend("bestmove e2e4 ponder e7e5")
            }
            return Result.success(Unit)
        }

        override suspend fun awaitExitCode(timeoutMs: Long): Int? = exitCode
        override fun lastExitCodeOrNull(): Int? = exitCode
        override fun recentStderr(): List<String> = emptyList()
        override suspend fun close(graceMs: Long) {
            isAlive = false
            _lines.close()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun stockfishEngine_fallsBackFromI8mmAndBlocksForbiddenOptions() = runTest {
        val transports = mutableListOf<FakeUciTransport>()
        val blacklisted = mutableListOf<CpuVariant>()
        val engine = StockfishEngine(
            transportFactory = {
                FakeUciTransport(crashOnVariant = CpuVariant.I8MM, crashExitCode = 132).also {
                    transports.add(it)
                }
            },
            cpuCapabilitiesProvider = {
                CpuCapabilities(
                    hasDotProd = true,
                    hasI8mm = true,
                    supportedVariants = listOf(CpuVariant.I8MM, CpuVariant.DOTPROD, CpuVariant.BASE),
                    preferredVariant = CpuVariant.I8MM,
                    detectionSource = CpuDetectionSource.GETAUXVAL_JNI,
                    cpuCoreCount = 8,
                    totalRamMb = 8192L,
                )
            },
            onVariantBlacklisted = { blacklisted.add(it) },
            ioDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler),
            handshakeTimeoutMs = 300L,
            readyTimeoutMs = 500L,
        )

        try {
            val caps = engine.start(
                mapOf(
                    "Threads" to "2",
                    "UCI_AnalyseMode" to "true",
                    "UCI_ShowRefutations" to "true",
                )
            ).getOrThrow()

            assertEquals(CpuVariant.DOTPROD, caps.activeVariant)
            assertEquals(listOf(CpuVariant.I8MM), blacklisted)
            assertEquals(EngineState.READY, engine.state.value)

            val activeSent = transports.last().sentCommands
            assertFalse(activeSent.any { it.contains("UCI_AnalyseMode") })
            assertFalse(activeSent.any { it.contains("UCI_ShowRefutations") })
            assertTrue(activeSent.contains("setoption name UCI_ShowWDL value true"))
            assertTrue(activeSent.contains("setoption name NumaPolicy value none"))

            val gen1 = engine.startSearch(EnginePosition(), GoParams(infinite = true)).getOrThrow()
            assertEquals(1L, gen1)
            assertEquals(EngineState.SEARCHING, engine.state.value)

            val bm = engine.stop()
            assertNotNull(bm)
            assertEquals("e2e4", bm!!.bestMove)
            assertEquals(gen1, bm.generationId)
            assertEquals(EngineState.READY, engine.state.value)
        } finally {
            engine.shutdown()
            assertEquals(EngineState.TERMINATED, engine.state.value)
        }
    }
}
