package ru.chezok.catchess.core.analysis

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.chezok.catchess.core.analytics.AccuracyEngine
import ru.chezok.catchess.core.analytics.ClassificationInput
import ru.chezok.catchess.core.analytics.GameAccuracySummary
import ru.chezok.catchess.core.analytics.MoveAccuracyPoint
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.MoveClassifier
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.TacticalMotif
import ru.chezok.catchess.core.analytics.WinProbabilityCalculator
import ru.chezok.catchess.core.analytics.WinRateSource
import ru.chezok.catchess.core.chess.Color
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.chess.GameNode
import ru.chezok.catchess.core.chess.GamePhase
import ru.chezok.catchess.core.chess.Move
import ru.chezok.catchess.core.chess.Piece
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.chess.Position
import ru.chezok.catchess.core.chess.Square
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Two-pass backward Game Review pipeline with Threat Arrow scanning,
 * two-level caching (L1 LRU + L2 repository), pause/resume/cancel lifecycle,
 * EMA-based ETA estimation, and interactive Sandbox preemption.
 */
class AnalysisPipeline(
    private val engine: EngineAnalysisPort,
    private val cacheRepository: AnalysisCacheRepository? = null,
    private val openingBook: OpeningBookPort? = null,
    private val memoryCache: LruEvalMemoryCache = LruEvalMemoryCache(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val moveClassifier: MoveClassifier = MoveClassifier(),
    private val winRateSource: WinRateSource = WinRateSource.LICHESS_CP,
    private val seeProvider: ((before: Position, move: Move) -> Int)? = null,
    private val motifProvider: ((
        before: Position,
        after: Position,
        move: Move,
        scoreAfterWhite: ScoreValue,
        classification: MoveClassification,
        seeValue: Int,
        threatUci: String?
    ) -> List<TacticalMotif>)? = null
) {
    private val _progress = MutableStateFlow(AnalysisProgress.Idle)
    val progress: StateFlow<AnalysisProgress> = _progress.asStateFlow()

    private val engineMutex = Mutex()
    private val gateMutex = Mutex()

    private val userPaused = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val sandboxActiveCount = AtomicInteger(0)

    @Volatile
    private var resumeSignal: CompletableDeferred<Unit> = CompletableDeferred<Unit>().apply {
        complete(Unit)
    }

    /**
     * Pauses the active analysis cleanly after stopping the current engine search.
     * Warm transposition table (Hash) and completed evaluations are preserved.
     */
    suspend fun pause() {
        gateMutex.withLock {
            if (!userPaused.getAndSet(true)) {
                resumeSignal = CompletableDeferred()
            }
        }
        val current = _progress.value
        _progress.value = current.copy(isPaused = true)
        engine.stopCurrent()
    }

    /**
     * Resumes a paused analysis from the next unprocessed position.
     */
    suspend fun resume() {
        val signalToComplete = gateMutex.withLock {
            userPaused.set(false)
            if (sandboxActiveCount.get() == 0) {
                resumeSignal
            } else {
                null
            }
        }
        signalToComplete?.complete(Unit)
        val current = _progress.value
        if (current.isPaused && sandboxActiveCount.get() == 0) {
            _progress.value = current.copy(isPaused = false)
        }
    }

    /**
     * Safely cancels the active analysis, sends stop inside [NonCancellable],
     * and wakes any suspended gates so coroutines terminate without leaking.
     */
    suspend fun cancel() {
        cancelled.set(true)
        val signalToComplete = gateMutex.withLock {
            userPaused.set(false)
            resumeSignal
        }
        signalToComplete.complete(Unit)

        withContext(NonCancellable) {
            engine.stopCurrent()
            val current = _progress.value
            _progress.value = current.copy(
                phase = ReviewStage.CANCELLED,
                isPaused = false,
                etaMs = null
            )
        }
    }

    /**
     * Executes a high-priority interactive Sandbox / Explorer evaluation.
     * Preempts the background Game Review safely at the current engine call,
     * preserves warm Hash, and automatically resumes background review afterwards
     * unless the user explicitly paused or cancelled it.
     */
    suspend fun analyzeSandboxPosition(
        fen: String,
        depth: Int,
        multiPv: Int,
        moveTimeMs: Long = 0L
    ): EngineEvaluationSnapshot {
        require(depth >= 1) { "depth must be >= 1" }
        require(multiPv >= 1) { "multiPv must be >= 1" }

        val firstPreemptor = gateMutex.withLock {
            val count = sandboxActiveCount.incrementAndGet()
            if (count == 1 && resumeSignal.isCompleted) {
                resumeSignal = CompletableDeferred()
            }
            count == 1
        }

        if (firstPreemptor) {
            engine.stopCurrent()
        }

        return try {
            engineMutex.withLock {
                engine.evaluate(
                    fen = fen,
                    movesFromStart = emptyList(),
                    depth = depth,
                    moveTimeMs = moveTimeMs,
                    multiPv = multiPv,
                    keepHash = true
                )
            }
        } finally {
            val signalToComplete = gateMutex.withLock {
                val remaining = sandboxActiveCount.decrementAndGet()
                if (remaining == 0 && (!userPaused.get() || cancelled.get())) {
                    resumeSignal
                } else {
                    null
                }
            }
            signalToComplete?.complete(Unit)
        }
    }

    /**
     * Runs the full two-pass backward Game Review on the mainline rooted at [root].
     */
    suspend fun analyzeGame(
        root: GameNode,
        config: AnalysisConfig = AnalysisConfig()
    ): ReviewResult {
        resetLifecycleState()
        val startTimeMs = clockMs()

        val etaFast = EmaEstimator(EMA_ALPHA)
        val etaDeep = EmaEstimator(EMA_ALPHA)
        val etaThreat = EmaEstimator(EMA_ALPHA)

        val mainline = root.mainlineNodes()
        val positions = Array(mainline.size) { i -> FenCodec.decode(mainline[i].fen) }
        val totalPlies = (mainline.size - 1).coerceAtLeast(0)

        emitProgress(
            phase = ReviewStage.PREPARING,
            completedSteps = 0,
            totalSteps = totalPlies,
            currentPly = null,
            etaMs = null
        )

        if (totalPlies == 0) {
            val emptySummary = AccuracyEngine.summarizeGame(emptyList())
            emitProgress(
                phase = ReviewStage.COMPLETED,
                completedSteps = 0,
                totalSteps = 0,
                currentPly = 0,
                etaMs = 0L
            )
            return ReviewResult(
                evaluations = emptyList(),
                whiteSummary = emptySummary,
                blackSummary = emptySummary,
                elapsedMs = (clockMs() - startTimeMs).coerceAtLeast(0L),
                cacheHits = 0,
                deepenedCount = 0
            )
        }

        // Preparing stage: build FENs, UCI history, and mark contiguous opening book prefix.
        val fens = Array(mainline.size) { i -> FenCodec.encode(positions[i]) }
        val normalizedKeys = Array(mainline.size) { i -> FenCodec.normalizeKey(positions[i]) }
        val fiftyMoveBuckets = ByteArray(mainline.size) { i ->
            fiftyMoveBucket(positions[i].halfMoveClock)
        }
        val uciHistoryByPly = Array(mainline.size) { emptyList<String>() }
        val runningMoves = mutableListOf<String>()
        for (ply in 1 until mainline.size) {
            val moveUci = mainline[ply].uci ?: mainline[ply].move?.toUci()
            if (moveUci != null) {
                runningMoves.add(moveUci)
            }
            uciHistoryByPly[ply] = runningMoves.toList()
        }

        val lastBookPly = markOpeningBookPrefix(
            mainline = mainline,
            fens = fens,
            uciHistoryByPly = uciHistoryByPly
        )

        // Boundary rule: internal book positions are skipped,
        // but the exit position (lastBookPly) is ALWAYS evaluated.
        val startEvalPly = if (config.skipBookMoves && lastBookPly > 0) {
            minOf(lastBookPly, totalPlies)
        } else {
            0
        }

        val pass1Indices = (totalPlies downTo startEvalPly).toList()
        val snapshots = arrayOfNulls<EngineEvaluationSnapshot>(mainline.size)
        val deepenedPositionPlies = mutableSetOf<Int>()
        val cacheHits = AtomicInteger(0)

        val estimatedInitialThreats = if (config.enableThreatArrow) pass1Indices.size else 0
        val estimatedInitialDeep = minOf(config.maxCriticalPositions, pass1Indices.size)
        var totalSteps = pass1Indices.size + estimatedInitialDeep + estimatedInitialThreats
        var completedSteps = 0

        // Pass 1: Fast backward scan (N -> startEvalPly) keeping warm Hash.
        for ((idx, posPly) in pass1Indices.withIndex()) {
            awaitActiveOrCancelled()
            val stepStart = clockMs()

            val eval = evaluateWithCache(
                fen = fens[posPly],
                normalizedFenKey = normalizedKeys[posPly],
                fiftyMoveBucket = fiftyMoveBuckets[posPly],
                movesFromStart = uciHistoryByPly[posPly],
                depth = config.pass1Depth,
                moveTimeMs = config.pass1MoveTimeMs,
                multiPv = config.pass1MultiPv,
                config = config,
                cacheHits = cacheHits
            )
            awaitActiveOrCancelled()
            snapshots[posPly] = eval

            val elapsed = (clockMs() - stepStart).coerceAtLeast(1L)
            etaFast.record(elapsed)
            completedSteps++

            val remainingFast = pass1Indices.size - (idx + 1)
            val estCritical = minOf(
                config.maxCriticalPositions,
                ((totalPlies - startEvalPly) * 0.25).toInt().coerceAtLeast(0)
            )
            val etaMs = estimateEtaMs(
                remainingFast = remainingFast,
                remainingDeep = estCritical,
                remainingThreat = if (config.enableThreatArrow) pass1Indices.size else 0,
                etaFast = etaFast,
                etaDeep = etaDeep,
                etaThreat = etaThreat
            )

            emitProgress(
                phase = ReviewStage.PASS1_FAST_SCAN,
                completedSteps = completedSteps,
                totalSteps = totalSteps,
                currentPly = posPly,
                etaMs = etaMs
            )
        }

        awaitActiveOrCancelled()

        // Preliminary classification to identify critical positions for Pass 2.
        val firstAnalyzedMovePly = startEvalPly + 1
        val preliminaryMoveEvals = mutableMapOf<Int, PreliminaryEval>()
        var prevClassification: MoveClassification? = null
        var prevDeltaWinPct = 0.0
        var currentPhase = GamePhase.OPENING

        for (ply in firstAnalyzedMovePly..totalPlies) {
            val node = mainline[ply]
            val beforePos = positions[ply - 1]
            val afterPos = positions[ply]
            val move = node.move
            val beforeSnap = snapshots[ply - 1] ?: continue
            val afterSnap = snapshots[ply] ?: continue

            val mover = beforePos.sideToMove
            val isBookMove = node.isBook && ply <= lastBookPly
            currentPhase = detectPhase(currentPhase, beforePos.fullMoveNumber, afterPos, isBookMove)

            val prelim = computeMoveMetrics(
                ply = ply,
                node = node,
                beforePos = beforePos,
                afterPos = afterPos,
                move = move,
                beforeSnap = beforeSnap,
                afterSnap = afterSnap,
                mover = mover,
                phase = currentPhase,
                isBookMove = isBookMove,
                oppPrevClassification = prevClassification,
                oppPrevDeltaWinPct = prevDeltaWinPct,
                threat = null,
                wasDeepened = false
            )
            preliminaryMoveEvals[ply] = prelim
            prevClassification = prelim.evaluation.classification
            prevDeltaWinPct = prelim.evaluation.deltaWinPct
        }

        val criticalPositionPlies = selectCriticalPositions(
            preliminaryEvals = preliminaryMoveEvals,
            lastBookPly = lastBookPly,
            config = config
        ).sortedDescending()

        val threatTargetPlies = if (config.enableThreatArrow) {
            (totalPlies downTo startEvalPly).toList()
        } else {
            emptyList()
        }

        totalSteps = pass1Indices.size + criticalPositionPlies.size + threatTargetPlies.size

        // Pass 2: Deep critical re-analysis in backward order keeping warm Hash.
        for ((idx, posPly) in criticalPositionPlies.withIndex()) {
            awaitActiveOrCancelled()
            val stepStart = clockMs()

            val deepEval = evaluateWithCache(
                fen = fens[posPly],
                normalizedFenKey = normalizedKeys[posPly],
                fiftyMoveBucket = fiftyMoveBuckets[posPly],
                movesFromStart = uciHistoryByPly[posPly],
                depth = config.pass2Depth,
                moveTimeMs = config.pass2MoveTimeMs,
                multiPv = config.pass2MultiPv,
                config = config,
                cacheHits = cacheHits
            )
            if (cancelled.get()) throw CancellationException("Analysis cancelled")
            snapshots[posPly] = deepEval
            deepenedPositionPlies.add(posPly)

            val elapsed = (clockMs() - stepStart).coerceAtLeast(1L)
            etaDeep.record(elapsed)
            completedSteps++

            val remainingDeep = criticalPositionPlies.size - (idx + 1)
            val etaMs = estimateEtaMs(
                remainingFast = 0,
                remainingDeep = remainingDeep,
                remainingThreat = threatTargetPlies.size,
                etaFast = etaFast,
                etaDeep = etaDeep,
                etaThreat = etaThreat
            )

            emitProgress(
                phase = ReviewStage.PASS2_DEEP_CRITICAL,
                completedSteps = completedSteps,
                totalSteps = totalSteps,
                currentPly = posPly,
                etaMs = etaMs
            )
        }

        // Threat Arrow scan for non-internal-book positions.
        val threatsByPositionPly = mutableMapOf<Int, ThreatInfo>()
        if (config.enableThreatArrow) {
            for ((idx, posPly) in threatTargetPlies.withIndex()) {
                awaitActiveOrCancelled()
                val stepStart = clockMs()

                val pos = positions[posPly]
                val threat = computeThreatArrow(
                    position = pos,
                    fen = fens[posPly],
                    config = config
                )
                if (cancelled.get()) throw CancellationException("Analysis cancelled")
                if (threat != null) {
                    threatsByPositionPly[posPly] = threat
                }

                val elapsed = (clockMs() - stepStart).coerceAtLeast(1L)
                etaThreat.record(elapsed)
                completedSteps++

                val remainingThreat = threatTargetPlies.size - (idx + 1)
                val etaMs = estimateEtaMs(
                    remainingFast = 0,
                    remainingDeep = 0,
                    remainingThreat = remainingThreat,
                    etaFast = etaFast,
                    etaDeep = etaDeep,
                    etaThreat = etaThreat
                )

                emitProgress(
                    phase = ReviewStage.THREAT_SCAN,
                    completedSteps = completedSteps,
                    totalSteps = totalSteps,
                    currentPly = posPly,
                    etaMs = etaMs
                )
            }
        }

        awaitActiveOrCancelled()

        emitProgress(
            phase = ReviewStage.FINALIZING,
            completedSteps = totalSteps,
            totalSteps = totalSteps,
            currentPly = null,
            etaMs = 0L
        )

        // Finalize MoveEvaluation list for every ply 1..N.
        val finalEvaluations = ArrayList<MoveEvaluation>(totalPlies)
        val accuracyPoints = ArrayList<MoveAccuracyPoint>(totalPlies)
        prevClassification = null
        prevDeltaWinPct = 0.0
        currentPhase = GamePhase.OPENING

        for (ply in 1..totalPlies) {
            val node = mainline[ply]
            val beforePos = positions[ply - 1]
            val afterPos = positions[ply]
            val move = node.move
            val mover = beforePos.sideToMove
            val uci = node.uci ?: move?.toUci().orEmpty()
            val san = node.san.orEmpty()
            val isBookMove = node.isBook && ply <= lastBookPly

            currentPhase = detectPhase(currentPhase, beforePos.fullMoveNumber, afterPos, isBookMove)

            if (isBookMove && ply <= startEvalPly) {
                val bookEval = MoveEvaluation(
                    ply = ply,
                    uci = uci,
                    san = san,
                    fenBefore = fens[ply - 1],
                    fenAfter = fens[ply],
                    phase = currentPhase,
                    scoreBeforeWhite = ScoreValue.fromCp(0),
                    scoreAfterWhite = ScoreValue.fromCp(0),
                    moverWinPctBefore = 50.0,
                    moverWinPctAfter = 50.0,
                    deltaWinPct = 0.0,
                    moveAccuracy = 100.0,
                    classification = MoveClassification.BOOK,
                    isForced = false,
                    bestMoveUci = null,
                    bestMoveSan = null,
                    pvLines = emptyList(),
                    threat = null,
                    seeValue = 0,
                    isSacrifice = false,
                    motifs = emptyList(),
                    depth = 0,
                    nodes = 0L,
                    wasDeepened = false
                )
                finalEvaluations.add(bookEval)
                accuracyPoints.add(
                    MoveAccuracyPoint(
                        plyIndex = ply,
                        mover = mover,
                        phase = currentPhase,
                        winPctBefore = 50.0,
                        winPctAfter = 50.0,
                        winPctAfterWhite = 50.0,
                        deltaWinPct = 0.0,
                        moveAccuracy = 100.0,
                        classification = MoveClassification.BOOK,
                        isForced = false,
                        isTrivialPosition = false
                    )
                )
                prevClassification = MoveClassification.BOOK
                prevDeltaWinPct = 0.0
                continue
            }

            val beforeSnap = snapshots[ply - 1]
            val afterSnap = snapshots[ply]
            if (beforeSnap == null || afterSnap == null) {
                continue
            }

            val result = computeMoveMetrics(
                ply = ply,
                node = node,
                beforePos = beforePos,
                afterPos = afterPos,
                move = move,
                beforeSnap = beforeSnap,
                afterSnap = afterSnap,
                mover = mover,
                phase = currentPhase,
                isBookMove = isBookMove,
                oppPrevClassification = prevClassification,
                oppPrevDeltaWinPct = prevDeltaWinPct,
                threat = threatsByPositionPly[ply],
                wasDeepened = deepenedPositionPlies.contains(ply - 1)
            )
            finalEvaluations.add(result.evaluation)
            accuracyPoints.add(result.accuracyPoint)
            prevClassification = result.evaluation.classification
            prevDeltaWinPct = result.evaluation.deltaWinPct
        }

        val allWinPctWhiteSeries = accuracyPoints.map { it.winPctAfterWhite }
        val whitePoints = accuracyPoints.filter { it.mover == Color.WHITE }
        val blackPoints = accuracyPoints.filter { it.mover == Color.BLACK }

        val whiteSummary = AccuracyEngine.summarizeGame(
            moves = whitePoints,
            allWinPctWhiteSeries = allWinPctWhiteSeries
        )
        val blackSummary = AccuracyEngine.summarizeGame(
            moves = blackPoints,
            allWinPctWhiteSeries = allWinPctWhiteSeries
        )

        emitProgress(
            phase = ReviewStage.COMPLETED,
            completedSteps = totalSteps,
            totalSteps = totalSteps,
            currentPly = totalPlies,
            etaMs = 0L
        )

        return ReviewResult(
            evaluations = finalEvaluations,
            whiteSummary = whiteSummary,
            blackSummary = blackSummary,
            elapsedMs = (clockMs() - startTimeMs).coerceAtLeast(0L),
            cacheHits = cacheHits.get(),
            deepenedCount = deepenedPositionPlies.size
        )
    }

    private fun resetLifecycleState() {
        cancelled.set(false)
        userPaused.set(false)
        sandboxActiveCount.set(0)
        resumeSignal = CompletableDeferred<Unit>().apply { complete(Unit) }
    }

    private suspend fun awaitActiveOrCancelled() {
        currentCoroutineContext().ensureActive()
        if (cancelled.get()) {
            throw CancellationException("Analysis cancelled")
        }
        while (userPaused.get() || sandboxActiveCount.get() > 0) {
            val signal = gateMutex.withLock { resumeSignal }
            if (cancelled.get()) {
                throw CancellationException("Analysis cancelled")
            }
            signal.await()
            currentCoroutineContext().ensureActive()
            if (cancelled.get()) {
                throw CancellationException("Analysis cancelled")
            }
        }
    }

    private fun markOpeningBookPrefix(
        mainline: List<GameNode>,
        fens: Array<String>,
        uciHistoryByPly: Array<List<String>>
    ): Int {
        val book = openingBook ?: return 0
        var lastBookPly = 0
        for (ply in 1 until mainline.size) {
            val match = book.isBookPosition(fens[ply], uciHistoryByPly[ply])
            if (match != null) {
                mainline[ply].isBook = true
                lastBookPly = ply
            } else {
                break
            }
        }
        return lastBookPly
    }

    private suspend fun evaluateWithCache(
        fen: String,
        normalizedFenKey: String,
        fiftyMoveBucket: Byte,
        movesFromStart: List<String>,
        depth: Int,
        moveTimeMs: Long,
        multiPv: Int,
        config: AnalysisConfig,
        cacheHits: AtomicInteger
    ): EngineEvaluationSnapshot {
        val key = AnalysisCacheKey(
            normalizedFenKey = normalizedFenKey,
            fiftyMoveBucket = fiftyMoveBucket,
            engineVersion = config.engineVersion,
            depth = depth,
            multiPv = multiPv
        )

        if (config.useMemoryCache) {
            val memHit = memoryCache.findDominating(
                normalizedFenKey = normalizedFenKey,
                fiftyMoveBucket = fiftyMoveBucket,
                engineVersion = config.engineVersion,
                minDepth = depth,
                minMultiPv = multiPv
            )
            if (memHit != null) {
                cacheHits.incrementAndGet()
                return memHit
            }
        }

        if (config.usePersistentCache && cacheRepository != null) {
            val repoHit = cacheRepository.get(key)
            if (repoHit != null && repoHit.depth >= depth && repoHit.multiPv >= multiPv) {
                cacheHits.incrementAndGet()
                if (config.useMemoryCache) {
                    memoryCache.put(key, repoHit)
                }
                return repoHit
            }
        }

        val fresh = engineMutex.withLock {
            engine.evaluate(
                fen = fen,
                movesFromStart = movesFromStart,
                depth = depth,
                moveTimeMs = moveTimeMs,
                multiPv = multiPv,
                keepHash = true
            )
        }

        if (config.useMemoryCache) {
            memoryCache.put(key, fresh)
        }
        if (config.usePersistentCache && cacheRepository != null) {
            cacheRepository.put(key, fresh)
        }
        return fresh
    }

    private suspend fun computeThreatArrow(
        position: Position,
        fen: String,
        config: AnalysisConfig
    ): ThreatInfo? {
        // Case A: side to move is in check. Build arrow directly from checkers without null-move.
        if (position.isInCheck(position.sideToMove)) {
            val checkers = position.checkers(position.sideToMove)
            if (checkers == 0L) return null
            val checkerSq = checkers.countTrailingZeroBits()
            val kingSq = findKingSquare(position, position.sideToMove) ?: return null
            val from = Square.nameOf(checkerSq)
            val to = Square.nameOf(kingSq)
            return ThreatInfo(
                fromSquare = from,
                toSquare = to,
                uci = "$from$to",
                san = "",
                threatLineUci = listOf("$from$to"),
                isCheckOnBoard = true
            )
        }

        // Case B: safe null-move FEN (halfMoveClock >= 99 resets to 0 to avoid spurious 50-move draw).
        val nullFen = toNullMoveFen(fen) ?: return null
        val nullPos = FenCodec.decodeOrNull(nullFen) ?: return null
        if (!isValidNullMovePosition(nullPos)) return null

        val threatEval = engineMutex.withLock {
            engine.evaluate(
                fen = nullFen,
                movesFromStart = emptyList(),
                depth = config.threatDepth,
                moveTimeMs = config.threatMoveTimeMs,
                multiPv = 1,
                keepHash = true
            )
        }

        val bestLine = threatEval.bestLine ?: return null
        val bestUci = bestLine.bestMoveUci ?: return null
        if (bestUci.length < 4 || bestUci == "0000") return null

        val fromSquare = bestUci.substring(0, 2)
        val toSquare = bestUci.substring(2, 4)
        return ThreatInfo(
            fromSquare = fromSquare,
            toSquare = toSquare,
            uci = bestUci,
            san = bestUci,
            threatLineUci = bestLine.movesUci,
            isCheckOnBoard = false
        )
    }

    private fun isValidNullMovePosition(position: Position): Boolean {
        // FenCodec.decodeOrNull validates that the non-active side (who skipped a move) is not in check.
        // Also guard against corrupted positions where the active side is already in check.
        return !position.isInCheck(position.sideToMove)
    }

    private fun findKingSquare(position: Position, color: Color): Int? {
        val targetPiece = Piece.of(color, PieceType.KING).code
        for (sq in 0 until Square.COUNT) {
            if (position.pieceAt(sq) == targetPiece) return sq
        }
        return null
    }

    private fun computeMoveMetrics(
        ply: Int,
        node: GameNode,
        beforePos: Position,
        afterPos: Position,
        move: Move?,
        beforeSnap: EngineEvaluationSnapshot,
        afterSnap: EngineEvaluationSnapshot,
        mover: Color,
        phase: GamePhase,
        isBookMove: Boolean,
        oppPrevClassification: MoveClassification?,
        oppPrevDeltaWinPct: Double,
        threat: ThreatInfo?,
        wasDeepened: Boolean
    ): PreliminaryEval {
        val sortedLines = beforeSnap.lines.sortedBy { it.rank }
        val pv1 = sortedLines.firstOrNull()
        val pv2 = sortedLines.getOrNull(1)
        val afterPv1 = afterSnap.bestLine

        val scoreBeforeWhite = pv1?.scoreWhite ?: ScoreValue.fromCp(0)
        val scoreAfterWhite = afterPv1?.scoreWhite ?: ScoreValue.fromCp(0)
        val scorePv2White = pv2?.scoreWhite

        val wdlBeforeWhite = pv1?.wdlMover?.forSide(beforePos.sideToMove)
        val wdlPv2White = pv2?.wdlMover?.forSide(beforePos.sideToMove)
        val wdlAfterWhite = afterPv1?.wdlMover?.forSide(afterPos.sideToMove)

        val uci = node.uci ?: move?.toUci().orEmpty()
        val san = node.san.orEmpty()
        val bestMoveUci = pv1?.bestMoveUci
        val seeValue = if (move != null && seeProvider != null) seeProvider.invoke(beforePos, move) else 0
        val isCapture = move?.isCapture ?: false
        val isSacrifice = seeValue < SACRIFICE_SEE_THRESHOLD_CP
        val materialAfter = countMaterial(afterPos)

        val input = ClassificationInput(
            plyIndex = ply,
            fullMoveNumber = beforePos.fullMoveNumber,
            mover = mover,
            moveUci = uci,
            pv1Uci = bestMoveUci,
            evalBeforeWhite = scoreBeforeWhite,
            wdlBeforeWhite = wdlBeforeWhite,
            evalPv2White = scorePv2White,
            wdlPv2White = wdlPv2White,
            evalAfterWhite = scoreAfterWhite,
            wdlAfterWhite = wdlAfterWhite,
            multiPvCount = sortedLines.size.coerceAtLeast(1),
            legalMoveCount = 20,
            isInBook = isBookMove,
            isCapture = isCapture,
            seeMoveCp = seeValue,
            seeQuietExposedCp = if (!isCapture) seeValue else 0,
            oppPrevClassification = oppPrevClassification,
            oppPrevDeltaWinPct = oppPrevDeltaWinPct,
            phase = phase,
            winRateSource = winRateSource,
            materialAfterMove = materialAfter
        )

        val classified = moveClassifier.classify(input)
        val winPctAfterWhite = WinProbabilityCalculator.fromScoreWithSource(
            score = scoreAfterWhite,
            wdl = wdlAfterWhite,
            source = winRateSource,
            materialCount = materialAfter
        )
        val pv1ToPv2Gap = classified.winPctPv2?.let { classified.winPctBefore - it }

        val motifs = if (move != null && motifProvider != null) {
            motifProvider.invoke(
                beforePos,
                afterPos,
                move,
                scoreAfterWhite,
                classified.classification,
                seeValue,
                threat?.uci
            )
        } else {
            emptyList()
        }

        val evaluation = MoveEvaluation(
            ply = ply,
            uci = uci,
            san = san,
            fenBefore = FenCodec.encode(beforePos),
            fenAfter = FenCodec.encode(afterPos),
            phase = phase,
            scoreBeforeWhite = scoreBeforeWhite,
            scoreAfterWhite = scoreAfterWhite,
            moverWinPctBefore = classified.winPctBefore,
            moverWinPctAfter = classified.winPctAfter,
            deltaWinPct = classified.deltaWinPct,
            moveAccuracy = classified.moveAccuracy,
            classification = classified.classification,
            isForced = classified.isForced,
            bestMoveUci = bestMoveUci,
            bestMoveSan = bestMoveUci,
            pvLines = sortedLines,
            threat = threat,
            seeValue = seeValue,
            isSacrifice = isSacrifice,
            motifs = motifs,
            depth = beforeSnap.depth,
            nodes = beforeSnap.nodes,
            wasDeepened = wasDeepened
        )

        val accuracyPoint = MoveAccuracyPoint(
            plyIndex = ply,
            mover = mover,
            phase = phase,
            winPctBefore = classified.winPctBefore,
            winPctAfter = classified.winPctAfter,
            winPctAfterWhite = winPctAfterWhite,
            deltaWinPct = classified.deltaWinPct,
            moveAccuracy = classified.moveAccuracy,
            classification = classified.classification,
            isForced = classified.isForced,
            isTrivialPosition = classified.isTrivialPosition
        )

        return PreliminaryEval(
            evaluation = evaluation,
            accuracyPoint = accuracyPoint,
            pv1ToPv2GapWinPct = pv1ToPv2Gap,
            isMateTransition = isMateTransition(scoreBeforeWhite, scoreAfterWhite)
        )
    }

    private fun selectCriticalPositions(
        preliminaryEvals: Map<Int, PreliminaryEval>,
        lastBookPly: Int,
        config: AnalysisConfig
    ): List<Int> {
        if (config.maxCriticalPositions <= 0) return emptyList()

        val scored = mutableListOf<Pair<Int, Double>>()
        for ((ply, prelim) in preliminaryEvals) {
            val eval = prelim.evaluation
            var score = 0.0

            val absDelta = abs(eval.deltaWinPct)
            if (absDelta >= config.criticalDeltaThreshold) {
                score += absDelta * 2.0
            }

            if (eval.classification in CRITICAL_CLASSIFICATIONS) {
                score += 30.0
            }

            if (prelim.isMateTransition) {
                score += 50.0
            }

            val gap = prelim.pv1ToPv2GapWinPct
            if (gap != null && gap >= config.onlyMoveGapThreshold) {
                score += gap
            }

            if (crossesStrategicThreshold(eval.moverWinPctBefore, eval.moverWinPctAfter)) {
                score += 12.0
            }

            if (ply == lastBookPly + 1 && absDelta >= config.exitBookSharpDeltaThreshold) {
                score += 15.0
            }

            if (score > 0.0) {
                // Critical position to deepen is the position BEFORE the critical move (ply - 1).
                scored.add((ply - 1) to score)
            }
        }

        return scored
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .take(config.maxCriticalPositions)
    }

    private fun isMateTransition(before: ScoreValue, after: ScoreValue): Boolean {
        val beforeIsMate = before.type == ScoreType.MATE
        val afterIsMate = after.type == ScoreType.MATE
        if (beforeIsMate != afterIsMate) return true
        if (beforeIsMate && afterIsMate) {
            val bm = before.mate ?: 0
            val am = after.mate ?: 0
            return (bm > 0) != (am > 0)
        }
        return false
    }

    private fun crossesStrategicThreshold(before: Double, after: Double): Boolean {
        for (threshold in STRATEGIC_THRESHOLDS) {
            if ((before < threshold && after >= threshold) || (before >= threshold && after < threshold)) {
                return true
            }
        }
        return false
    }

    private fun detectPhase(
        current: GamePhase,
        fullMoveNumber: Int,
        afterPos: Position,
        isBookMove: Boolean
    ): GamePhase {
        if (current == GamePhase.ENDGAME) return GamePhase.ENDGAME
        val nonPawnPieces = countNonPawnPieces(afterPos)
        if (nonPawnPieces <= 6) return GamePhase.ENDGAME
        if (current == GamePhase.OPENING && ((!isBookMove && fullMoveNumber >= 12) || nonPawnPieces <= 12)) {
            return GamePhase.MIDDLEGAME
        }
        return current
    }

    private fun countNonPawnPieces(position: Position): Int {
        var count = 0
        for (sq in 0 until Square.COUNT) {
            val raw = position.pieceAt(sq)
            if (raw != Piece.NONE) {
                val type = Piece.fromCode(raw).type
                if (type != PieceType.PAWN && type != PieceType.KING) {
                    count++
                }
            }
        }
        return count
    }

    private fun countMaterial(position: Position): Int {
        var total = 0
        for (sq in 0 until Square.COUNT) {
            val raw = position.pieceAt(sq)
            if (raw != Piece.NONE) {
                total += Piece.fromCode(raw).type.materialValue
            }
        }
        return total
    }

    private fun estimateEtaMs(
        remainingFast: Int,
        remainingDeep: Int,
        remainingThreat: Int,
        etaFast: EmaEstimator,
        etaDeep: EmaEstimator,
        etaThreat: EmaEstimator
    ): Long? {
        if (remainingFast <= 0 && remainingDeep <= 0 && remainingThreat <= 0) return 0L
        val fastAvg = etaFast.value ?: return null
        val deepAvg = etaDeep.value ?: (fastAvg * 2.5)
        val threatAvg = etaThreat.value ?: (fastAvg * 0.5)
        val total = remainingFast * fastAvg + remainingDeep * deepAvg + remainingThreat * threatAvg
        return total.toLong().coerceAtLeast(0L)
    }

    private fun emitProgress(
        phase: ReviewStage,
        completedSteps: Int,
        totalSteps: Int,
        currentPly: Int?,
        etaMs: Long?
    ) {
        if (cancelled.get() && phase != ReviewStage.CANCELLED) {
            return
        }
        val fraction = if (totalSteps <= 0) {
            if (phase == ReviewStage.COMPLETED) 1f else 0f
        } else {
            (completedSteps.toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f)
        }
        _progress.value = AnalysisProgress(
            phase = phase,
            completedSteps = completedSteps,
            totalSteps = totalSteps,
            currentPly = currentPly,
            etaMs = etaMs,
            isPaused = userPaused.get(),
            fraction = fraction
        )
    }

    private data class PreliminaryEval(
        val evaluation: MoveEvaluation,
        val accuracyPoint: MoveAccuracyPoint,
        val pv1ToPv2GapWinPct: Double?,
        val isMateTransition: Boolean
    )

    private class EmaEstimator(private val alpha: Double) {
        var value: Double? = null
            private set

        fun record(sampleMs: Long) {
            val sample = sampleMs.toDouble()
            value = value?.let { prev -> alpha * sample + (1.0 - alpha) * prev } ?: sample
        }
    }

    companion object {
        private const val EMA_ALPHA = 0.25
        private const val SACRIFICE_SEE_THRESHOLD_CP = -50
        private const val FIFTY_MOVE_BUCKET_THRESHOLD = 80
        private const val NULL_MOVE_HALF_CLOCK_RESET_THRESHOLD = 99
        private val STRATEGIC_THRESHOLDS = doubleArrayOf(35.0, 50.0, 65.0)
        private val CRITICAL_CLASSIFICATIONS = setOf(
            MoveClassification.BRILLIANT,
            MoveClassification.GREAT,
            MoveClassification.MISS,
            MoveClassification.BLUNDER
        )

        /**
         * Buckets the half-move clock so entries near the 50-move rule draw do not pollute
         * earlier evaluations of the same piece placement.
         */
        fun fiftyMoveBucket(halfMoveClock: Int): Byte =
            if (halfMoveClock < FIFTY_MOVE_BUCKET_THRESHOLD) 0 else 1

        /**
         * Constructs a safe null-move FEN for Threat Arrow scanning:
         * - Flips side to move (`w <-> b`).
         * - Resets en passant square to `-`.
         * - Increments halfMoveClock, OR resets it to `0` when `halfMoveClock >= 99` so
         *   Stockfish does not emit a spurious 0 cp 50-move-rule draw score on mate threats.
         * - Increments fullMoveNumber when flipping from black to white.
         */
        fun toNullMoveFen(fen: String): String? {
            val parts = fen.trim().split(Regex("\\s+"))
            if (parts.size < 4) return null
            val board = parts[0]
            val side = parts[1]
            val castling = parts[2]
            val halfMove = parts.getOrNull(4)?.toIntOrNull() ?: 0
            val fullMove = parts.getOrNull(5)?.toIntOrNull() ?: 1

            val newSide = when (side) {
                "w" -> "b"
                "b" -> "w"
                else -> return null
            }
            val newHalfMove = if (halfMove >= NULL_MOVE_HALF_CLOCK_RESET_THRESHOLD) 0 else halfMove + 1
            val newFullMove = if (side == "b") fullMove + 1 else fullMove

            return "$board $newSide $castling - $newHalfMove $newFullMove"
        }
    }
}
