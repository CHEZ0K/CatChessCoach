package ru.chezok.catchess.core.data.repository

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.chess.GamePhase
import ru.chezok.catchess.core.data.db.CatChessDatabase
import ru.chezok.catchess.core.data.db.GameEntity
import ru.chezok.catchess.core.data.db.UserStatsDailyEntity
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Computes game review summaries, normalized Eval Graph points, daily aggregate buckets,
 * and player progress analytics (weighted accuracy trends, WDL, top/worst openings, motifs).
 */
class JournalStatsAggregator(
    private val database: CatChessDatabase,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val gameDao = database.gameDao()
    private val moveDao = database.gameMoveDao()
    private val analysisDao = database.moveAnalysisDao()
    private val statsDao = database.userStatsDao()

    suspend fun getGameSummaryReport(gameId: Long): GameSummaryReport? =
        withContext(Dispatchers.IO) {
            val game = gameDao.getById(gameId) ?: return@withContext null
            val moves = moveDao.getMainLineWithAnalyses(gameId)
            val evalPoints = buildEvalGraphPoints(moveDao.getEvalPoints(gameId))
            buildGameSummaryReport(game, moves, evalPoints)
        }

    suspend fun getEvalGraphPoints(gameId: Long): List<EvalGraphPoint> =
        withContext(Dispatchers.IO) {
            buildEvalGraphPoints(moveDao.getEvalPoints(gameId))
        }

    fun observeProgressStats(
        fromDate: String,
        toDate: String,
        period: StatsBucketPeriod,
        source: GameSource? = null,
        playerColor: PlayerColor? = null,
        minOpeningGames: Int = 3
    ): Flow<PlayerProgressSummary> {
        val fromMs = dayBoundsEpochMs(fromDate, zoneId).first
        val toMs = dayBoundsEpochMs(toDate, zoneId).second

        return statsDao.observeRange(fromDate, toDate, source, playerColor)
            .map { rows ->
                val whiteRows = rows.filter { it.playerColor == PlayerColor.WHITE }
                val blackRows = rows.filter { it.playerColor == PlayerColor.BLACK }
                val openingStats = gameDao.getOpeningStats(fromMs, toMs, source, playerColor, minOpeningGames)
                val unknownCount = gameDao.countUnknownOpeningGames(fromMs, toMs, source, playerColor)
                val (bestOpenings, worstOpenings, fallback) = rankOpenings(openingStats, limit = 5)

                PlayerProgressSummary(
                    accuracyTrend = aggregateAccuracyTrend(rows, period),
                    wdlOverall = aggregateWdl(rows),
                    wdlAsWhite = aggregateWdl(whiteRows),
                    wdlAsBlack = aggregateWdl(blackRows),
                    topBestOpenings = bestOpenings,
                    topWorstOpenings = worstOpenings,
                    rankedByWinRateFallback = fallback,
                    frequentMotifs = aggregateMotifsFromDailyRows(rows),
                    unknownOpeningGamesCount = unknownCount
                )
            }
            .flowOn(Dispatchers.IO)
    }

    suspend fun recomputeDailyBucket(key: BucketKey) {
        if (key.playerColor != PlayerColor.WHITE && key.playerColor != PlayerColor.BLACK) return
        val (dayStart, dayEnd) = dayBoundsEpochMs(key.statDate, zoneId)
        val games = gameDao.getGamesForDayBucket(key.source, key.playerColor, dayStart, dayEnd)
            .filter { it.result != GameResult.ONGOING && !it.isInterrupted }

        if (games.isEmpty()) {
            statsDao.deleteBucket(key.statDate, key.source, key.playerColor)
            return
        }

        val gameIds = games.map { it.id }
        val diagnostics = gameIds.chunked(SQLITE_IN_BATCH_SIZE).flatMap { chunk ->
            analysisDao.getMoveDiagnosticsForGames(chunk)
        }
        val entity = buildDailyBucketEntity(key, games, diagnostics, clockMs())
        statsDao.upsert(entity)
    }

    suspend fun recomputeDailyBuckets(keys: Collection<BucketKey>) {
        val unique = keys
            .filter { it.playerColor == PlayerColor.WHITE || it.playerColor == PlayerColor.BLACK }
            .distinct()
        for (key in unique) {
            recomputeDailyBucket(key)
        }
    }

    suspend fun recomputeAllDailyStats() = withContext(Dispatchers.IO) {
        val refs = gameDao.getAllCompletedPlayerBucketRefs()
        val buckets = refs.map { ref ->
            BucketKey(
                statDate = toLocalDateString(ref.startedAt, zoneId),
                source = ref.source,
                playerColor = ref.playerColor
            )
        }.distinct()
        statsDao.clearAll()
        recomputeDailyBuckets(buckets)
    }

    suspend fun getStorageDiagnostics(context: Context? = null): StorageDiagnostics =
        withContext(Dispatchers.IO) {
            val dbFile = context?.getDatabasePath(CatChessDatabase.DB_NAME)
            val walFile = dbFile?.let { File("${it.path}-wal") }
            StorageDiagnostics(
                dbSizeBytes = dbFile?.takeIf { it.exists() }?.length() ?: 0L,
                walSizeBytes = walFile?.takeIf { it.exists() }?.length() ?: 0L,
                gamesCount = gameDao.countAll(),
                movesCount = moveDao.countAll(),
                moveAnalysesCount = analysisDao.countAll(),
                evalCacheCount = database.positionEvalCacheDao().countAll(),
                coachCacheCount = database.coachCacheDao().countAll()
            )
        }

    fun bucketKeyFor(game: GameEntity): BucketKey? {
        if (game.isInterrupted || game.result == GameResult.ONGOING) return null
        if (game.playerColor != PlayerColor.WHITE && game.playerColor != PlayerColor.BLACK) return null
        return BucketKey(
            statDate = toLocalDateString(game.startedAt, zoneId),
            source = game.source,
            playerColor = game.playerColor
        )
    }

    fun bucketKeyFor(ref: GameBucketRefTuple): BucketKey? {
        if (ref.playerColor != PlayerColor.WHITE && ref.playerColor != PlayerColor.BLACK) return null
        return BucketKey(
            statDate = toLocalDateString(ref.startedAt, zoneId),
            source = ref.source,
            playerColor = ref.playerColor
        )
    }

    companion object {
        private const val SQLITE_IN_BATCH_SIZE = 500
        private const val LICHESS_K = 0.00368208
        private const val TURNING_POINT_THRESHOLD = 10.0
        private const val DEFAULT_TURNING_POINT_LIMIT = 5

        private val json = Json { ignoreUnknownKeys = true }
        private val stringListSerializer = ListSerializer(String.serializer())
        private val intMapSerializer = MapSerializer(String.serializer(), Int.serializer())

        private val ERROR_CLASSIFICATIONS = setOf(
            MoveClassification.INACCURACY,
            MoveClassification.MISTAKE,
            MoveClassification.MISS,
            MoveClassification.BLUNDER
        )

        private val BEST_STREAK_CLASSIFICATIONS = setOf(
            MoveClassification.BRILLIANT,
            MoveClassification.GREAT,
            MoveClassification.BEST
        )

        private val DEFAULT_GRAPH_MARKERS = setOf(
            MoveClassification.BRILLIANT,
            MoveClassification.GREAT,
            MoveClassification.MISTAKE,
            MoveClassification.MISS,
            MoveClassification.BLUNDER
        )

        fun toLocalDateString(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
            Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate().toString()

        fun dayBoundsEpochMs(dateStr: String, zoneId: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
            val date = LocalDate.parse(dateStr)
            val start = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
            val end = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
            return start to end
        }

        /**
         * Determines which color made [ply] (1-based) given [initialFen].
         */
        fun determineMoverColor(initialFen: String, ply: Int): PlayerColor {
            val parts = initialFen.trim().split(' ')
            val startIsWhite = parts.getOrNull(1) != "b"
            val isOddPly = (ply % 2) == 1
            val moverIsWhite = if (startIsWhite) isOddPly else !isOddPly
            return if (moverIsWhite) PlayerColor.WHITE else PlayerColor.BLACK
        }

        /**
         * Normalizes an evaluation into [-1.0f, +1.0f] from White's perspective for Eval Graph.
         */
        fun normalizeEvalY(
            scoreType: ScoreType?,
            scoreValue: Int?,
            wdlWin: Int? = null,
            wdlDraw: Int? = null,
            wdlLoss: Int? = null
        ): Float {
            if (scoreType == ScoreType.MATE && scoreValue != null) {
                val sign = if (scoreValue > 0) 1.0 else -1.0
                val magnitude = (1.0 - (abs(scoreValue) - 1).coerceAtMost(20) * 0.002).coerceIn(0.96, 1.0)
                return (sign * magnitude).toFloat()
            }
            if (scoreType == ScoreType.TABLEBASE && scoreValue != null) {
                return when {
                    scoreValue >= 19_000 -> 0.96f
                    scoreValue <= -19_000 -> -0.96f
                    else -> 0.0f
                }
            }
            if (wdlWin != null && wdlDraw != null && wdlLoss != null) {
                val whiteWinPct = (wdlWin + wdlDraw * 0.5) / 10.0
                return ((whiteWinPct - 50.0) / 50.0).coerceIn(-1.0, 1.0).toFloat()
            }
            if (scoreType == ScoreType.CP && scoreValue != null) {
                val y = 2.0 / (1.0 + exp(-LICHESS_K * scoreValue.toDouble())) - 1.0
                return y.coerceIn(-1.0, 1.0).toFloat()
            }
            return 0.0f
        }

        fun formatEvalLabel(scoreType: ScoreType?, scoreValue: Int?): String {
            if (scoreType == null || scoreValue == null) return "-"
            return when (scoreType) {
                ScoreType.CP -> {
                    val pawns = scoreValue / 100.0
                    if (pawns > 0) String.format(Locale.US, "+%.2f", pawns)
                    else String.format(Locale.US, "%.2f", pawns)
                }
                ScoreType.MATE -> if (scoreValue > 0) "M$scoreValue" else "-M${abs(scoreValue)}"
                ScoreType.TABLEBASE -> when {
                    scoreValue >= 19_000 -> "TB+"
                    scoreValue <= -19_000 -> "TB-"
                    else -> "TB="
                }
            }
        }

        fun buildEvalGraphPoints(tuples: List<EvalPointTuple>): List<EvalGraphPoint> {
            val points = ArrayList<EvalGraphPoint>(tuples.size + 1)
            points.add(
                EvalGraphPoint(
                    ply = 0,
                    moveId = null,
                    san = null,
                    phase = GamePhase.OPENING,
                    normalizedY = 0.0f,
                    label = "0.00",
                    classification = null,
                    deltaWinPct = null,
                    showMarker = false
                )
            )
            for (t in tuples) {
                val cls = t.classification
                points.add(
                    EvalGraphPoint(
                        ply = t.ply,
                        moveId = t.moveId,
                        san = t.san,
                        phase = t.phase,
                        normalizedY = normalizeEvalY(t.scoreType, t.scoreValue, t.wdlWin, t.wdlDraw, t.wdlLoss),
                        label = formatEvalLabel(t.scoreType, t.scoreValue),
                        classification = cls,
                        deltaWinPct = t.deltaWinPct,
                        showMarker = cls != null && cls in DEFAULT_GRAPH_MARKERS
                    )
                )
            }
            return points
        }

        fun buildGameSummaryReport(
            game: GameEntity,
            mainLine: List<GameMoveWithAnalysis>,
            evalGraph: List<EvalGraphPoint>
        ): GameSummaryReport {
            val whiteMoves = ArrayList<GameMoveWithAnalysis>()
            val blackMoves = ArrayList<GameMoveWithAnalysis>()
            for (item in mainLine) {
                if (determineMoverColor(game.initialFen, item.move.ply) == PlayerColor.WHITE) {
                    whiteMoves.add(item)
                } else {
                    blackMoves.add(item)
                }
            }

            val turningPoints = mainLine
                .mapNotNull { item ->
                    val delta = item.analysis?.deltaWinPct ?: return@mapNotNull null
                    if (delta >= TURNING_POINT_THRESHOLD) item.move.ply to delta else null
                }
                .sortedByDescending { it.second }
                .take(DEFAULT_TURNING_POINT_LIMIT)
                .map { it.first }

            return GameSummaryReport(
                gameId = game.id,
                white = computeSideStats(
                    moves = whiteMoves,
                    storedAccuracy = game.whiteAccuracy,
                    storedOpening = game.whiteOpeningAcc,
                    storedMiddlegame = game.whiteMiddlegameAcc,
                    storedEndgame = game.whiteEndgameAcc,
                    storedEstElo = game.whiteEstElo
                ),
                black = computeSideStats(
                    moves = blackMoves,
                    storedAccuracy = game.blackAccuracy,
                    storedOpening = game.blackOpeningAcc,
                    storedMiddlegame = game.blackMiddlegameAcc,
                    storedEndgame = game.blackEndgameAcc,
                    storedEstElo = game.blackEstElo
                ),
                turningPointPlies = turningPoints,
                evalGraph = evalGraph
            )
        }

        private fun computeSideStats(
            moves: List<GameMoveWithAnalysis>,
            storedAccuracy: Double?,
            storedOpening: Double?,
            storedMiddlegame: Double?,
            storedEndgame: Double?,
            storedEstElo: Int?
        ): SideReviewStats {
            val counts = MoveClassification.entries.associateWith { 0 }.toMutableMap()
            var deltaSum = 0.0
            var deltaCount = 0
            var currentStreak = 0
            var maxStreak = 0
            var biggestBlunderPly: Int? = null
            var biggestBlunderDelta = TURNING_POINT_THRESHOLD - 1e-9

            val nonBookAcc = ArrayList<Double>()
            val openingAcc = ArrayList<Double>()
            val midAcc = ArrayList<Double>()
            val endAcc = ArrayList<Double>()

            for (item in moves) {
                val analysis = item.analysis ?: continue
                val cls = analysis.classification
                counts[cls] = (counts[cls] ?: 0) + 1

                if (cls == MoveClassification.BOOK) {
                    // Book moves neither increment nor break the best-move streak.
                    continue
                }

                nonBookAcc.add(analysis.moveAccuracy)
                when (item.move.phase) {
                    GamePhase.OPENING -> openingAcc.add(analysis.moveAccuracy)
                    GamePhase.MIDDLEGAME -> midAcc.add(analysis.moveAccuracy)
                    GamePhase.ENDGAME -> endAcc.add(analysis.moveAccuracy)
                }

                deltaSum += analysis.deltaWinPct
                deltaCount++

                if (cls in BEST_STREAK_CLASSIFICATIONS) {
                    currentStreak++
                    if (currentStreak > maxStreak) maxStreak = currentStreak
                } else {
                    currentStreak = 0
                }

                if (analysis.deltaWinPct > biggestBlunderDelta) {
                    biggestBlunderDelta = analysis.deltaWinPct
                    biggestBlunderPly = item.move.ply
                }
            }

            return SideReviewStats(
                accuracy = storedAccuracy ?: nonBookAcc.takeIf { it.isNotEmpty() }?.average(),
                openingAccuracy = storedOpening ?: openingAcc.takeIf { it.isNotEmpty() }?.average(),
                middlegameAccuracy = storedMiddlegame ?: midAcc.takeIf { it.isNotEmpty() }?.average(),
                endgameAccuracy = storedEndgame ?: endAcc.takeIf { it.isNotEmpty() }?.average(),
                estElo = storedEstElo,
                avgDeltaWinPct = if (deltaCount > 0) deltaSum / deltaCount else null,
                maxBestStreak = maxStreak,
                countsByClassification = counts,
                biggestBlunderPly = biggestBlunderPly
            )
        }

        /**
         * Aggregates daily rows into weekly (ISO) or monthly buckets using weighted averages.
         */
        fun aggregateAccuracyTrend(
            rows: List<UserStatsDailyEntity>,
            period: StatsBucketPeriod
        ): List<AccuracyTrendPoint> {
            val grouped = rows.groupBy { row ->
                val date = LocalDate.parse(row.statDate)
                when (period) {
                    StatsBucketPeriod.WEEK -> {
                        val wf = WeekFields.ISO
                        val weekYear = date.get(wf.weekBasedYear())
                        val week = date.get(wf.weekOfWeekBasedYear())
                        String.format(Locale.US, "%04d-W%02d", weekYear, week)
                    }
                    StatsBucketPeriod.MONTH -> row.statDate.take(7)
                }
            }

            return grouped.toSortedMap().map { (periodKey, bucketRows) ->
                var gamesPlayed = 0
                var gamesReviewed = 0
                var accSum = 0.0
                var accCount = 0
                var openSum = 0.0
                var openCount = 0
                var midSum = 0.0
                var midCount = 0
                var endSum = 0.0
                var endCount = 0
                var eloSum = 0L
                var eloCount = 0

                for (r in bucketRows) {
                    gamesPlayed += r.gamesPlayed
                    gamesReviewed += r.gamesReviewed
                    accSum += r.accuracySum
                    accCount += r.accuracyCount
                    openSum += r.openingAccSum
                    openCount += r.openingAccCount
                    midSum += r.middlegameAccSum
                    midCount += r.middlegameAccCount
                    endSum += r.endgameAccSum
                    endCount += r.endgameAccCount
                    eloSum += r.estEloSum
                    eloCount += r.estEloCount
                }

                AccuracyTrendPoint(
                    periodKey = periodKey,
                    gamesPlayed = gamesPlayed,
                    gamesReviewed = gamesReviewed,
                    avgAccuracy = if (accCount > 0) accSum / accCount else null,
                    avgOpeningAcc = if (openCount > 0) openSum / openCount else null,
                    avgMiddlegameAcc = if (midCount > 0) midSum / midCount else null,
                    avgEndgameAcc = if (endCount > 0) endSum / endCount else null,
                    avgEstElo = if (eloCount > 0) (eloSum.toDouble() / eloCount).roundToInt() else null
                )
            }
        }

        fun aggregateWdl(rows: List<UserStatsDailyEntity>): WinDrawLossSummary {
            var wins = 0
            var draws = 0
            var losses = 0
            for (r in rows) {
                wins += r.wins
                draws += r.draws
                losses += r.losses
            }
            return WinDrawLossSummary(
                total = wins + draws + losses,
                wins = wins,
                draws = draws,
                losses = losses
            )
        }

        /**
         * Returns Triple(topBest, topWorst, rankedByWinRateFallback).
         * Falls back to win-rate ordering if fewer than [limit] openings have reviewed games.
         */
        fun rankOpenings(
            stats: List<OpeningStat>,
            limit: Int = 5
        ): Triple<List<OpeningStat>, List<OpeningStat>, Boolean> {
            if (stats.isEmpty()) return Triple(emptyList(), emptyList(), false)
            val reviewed = stats.filter { it.avgAccuracy != null && it.reviewedCount > 0 }
            val useFallback = reviewed.size < minOf(limit, stats.size)

            if (useFallback) {
                val best = stats.sortedWith(
                    compareByDescending<OpeningStat> { it.winRate }
                        .thenByDescending { it.gamesCount }
                        .thenBy { it.ecoCode }
                ).take(limit)
                val worst = stats.sortedWith(
                    compareBy<OpeningStat> { it.winRate }
                        .thenByDescending { it.gamesCount }
                        .thenBy { it.ecoCode }
                ).take(limit)
                return Triple(best, worst, true)
            }

            val best = reviewed.sortedWith(
                compareByDescending<OpeningStat> { it.avgAccuracy ?: 0.0 }
                    .thenByDescending { it.winRate }
                    .thenByDescending { it.gamesCount }
                    .thenBy { it.ecoCode }
            ).take(limit)

            val worst = reviewed.sortedWith(
                compareBy<OpeningStat> { it.avgAccuracy ?: Double.MAX_VALUE }
                    .thenBy { it.winRate }
                    .thenByDescending { it.gamesCount }
                    .thenBy { it.ecoCode }
            ).take(limit)

            return Triple(best, worst, false)
        }

        fun aggregateMotifsFromDailyRows(
            rows: List<UserStatsDailyEntity>,
            limit: Int = 10
        ): List<MotifFrequency> {
            val counts = HashMap<String, Int>()
            for (r in rows) {
                val parsed = runCatching {
                    json.decodeFromString(intMapSerializer, r.motifCountsJson)
                }.getOrDefault(emptyMap())
                for ((code, count) in parsed) {
                    counts[code] = (counts[code] ?: 0) + count
                }
            }
            val total = counts.values.sum()
            if (total == 0) return emptyList()
            return counts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(limit)
                .map { (code, count) ->
                    MotifFrequency(
                        motifCode = code,
                        count = count,
                        shareOfErrors = count.toDouble() / total.toDouble()
                    )
                }
        }

        fun aggregateMotifsFromDiagnostics(
            diagnostics: List<MoveDiagnosticTuple>,
            limit: Int = 10
        ): List<MotifFrequency> {
            val counts = HashMap<String, Int>()
            val samples = HashMap<String, Pair<Long, Int>>()
            for (d in diagnostics) {
                if (d.classification !in ERROR_CLASSIFICATIONS) continue
                if (determineMoverColor(d.initialFen, d.ply) != d.playerColor) continue
                val motifs = runCatching {
                    json.decodeFromString(stringListSerializer, d.motifsJson)
                }.getOrDefault(emptyList())
                for (code in motifs) {
                    if (code.isBlank()) continue
                    counts[code] = (counts[code] ?: 0) + 1
                    samples.putIfAbsent(code, d.gameId to d.ply)
                }
            }
            val total = counts.values.sum()
            if (total == 0) return emptyList()
            return counts.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(limit)
                .map { (code, count) ->
                    val sample = samples[code]
                    MotifFrequency(
                        motifCode = code,
                        count = count,
                        shareOfErrors = count.toDouble() / total.toDouble(),
                        sampleGameId = sample?.first,
                        samplePly = sample?.second
                    )
                }
        }

        fun buildDailyBucketEntity(
            key: BucketKey,
            games: List<GameEntity>,
            diagnostics: List<MoveDiagnosticTuple>,
            updatedAt: Long
        ): UserStatsDailyEntity {
            var gamesPlayed = 0
            var gamesReviewed = 0
            var wins = 0
            var draws = 0
            var losses = 0
            var accSum = 0.0
            var accCount = 0
            var openSum = 0.0
            var openCount = 0
            var midSum = 0.0
            var midCount = 0
            var endSum = 0.0
            var endCount = 0
            var eloSum = 0L
            var eloCount = 0

            val gameIdsInBucket = HashSet<Long>(games.size)
            for (g in games) {
                gameIdsInBucket.add(g.id)
                gamesPlayed++
                when {
                    g.result == GameResult.DRAW -> draws++
                    (g.playerColor == PlayerColor.WHITE && g.result == GameResult.WHITE_WIN) ||
                        (g.playerColor == PlayerColor.BLACK && g.result == GameResult.BLACK_WIN) -> wins++
                    (g.playerColor == PlayerColor.WHITE && g.result == GameResult.BLACK_WIN) ||
                        (g.playerColor == PlayerColor.BLACK && g.result == GameResult.WHITE_WIN) -> losses++
                }

                if (g.isReviewed) {
                    gamesReviewed++
                    val isWhite = key.playerColor == PlayerColor.WHITE
                    (if (isWhite) g.whiteAccuracy else g.blackAccuracy)?.let {
                        accSum += it
                        accCount++
                    }
                    (if (isWhite) g.whiteOpeningAcc else g.blackOpeningAcc)?.let {
                        openSum += it
                        openCount++
                    }
                    (if (isWhite) g.whiteMiddlegameAcc else g.blackMiddlegameAcc)?.let {
                        midSum += it
                        midCount++
                    }
                    (if (isWhite) g.whiteEndgameAcc else g.blackEndgameAcc)?.let {
                        endSum += it
                        endCount++
                    }
                    (if (isWhite) g.whiteEstElo else g.blackEstElo)?.let {
                        eloSum += it.toLong()
                        eloCount++
                    }
                }
            }

            var totalMoves = 0
            var brilliantCount = 0
            var greatCount = 0
            var bestCount = 0
            var excellentCount = 0
            var goodCount = 0
            var bookCount = 0
            var inaccuracyCount = 0
            var mistakeCount = 0
            var missCount = 0
            var blunderCount = 0
            val motifCounts = HashMap<String, Int>()

            for (d in diagnostics) {
                if (d.gameId !in gameIdsInBucket) continue
                if (determineMoverColor(d.initialFen, d.ply) != key.playerColor) continue
                totalMoves++
                when (d.classification) {
                    MoveClassification.BRILLIANT -> brilliantCount++
                    MoveClassification.GREAT -> greatCount++
                    MoveClassification.BEST -> bestCount++
                    MoveClassification.EXCELLENT -> excellentCount++
                    MoveClassification.GOOD -> goodCount++
                    MoveClassification.BOOK -> bookCount++
                    MoveClassification.INACCURACY -> inaccuracyCount++
                    MoveClassification.MISTAKE -> mistakeCount++
                    MoveClassification.MISS -> missCount++
                    MoveClassification.BLUNDER -> blunderCount++
                }
                if (d.classification in ERROR_CLASSIFICATIONS) {
                    val motifs = runCatching {
                        json.decodeFromString(stringListSerializer, d.motifsJson)
                    }.getOrDefault(emptyList())
                    for (code in motifs) {
                        if (code.isNotBlank()) {
                            motifCounts[code] = (motifCounts[code] ?: 0) + 1
                        }
                    }
                }
            }

            return UserStatsDailyEntity(
                statDate = key.statDate,
                source = key.source,
                playerColor = key.playerColor,
                gamesPlayed = gamesPlayed,
                gamesReviewed = gamesReviewed,
                wins = wins,
                draws = draws,
                losses = losses,
                accuracySum = accSum,
                accuracyCount = accCount,
                openingAccSum = openSum,
                openingAccCount = openCount,
                middlegameAccSum = midSum,
                middlegameAccCount = midCount,
                endgameAccSum = endSum,
                endgameAccCount = endCount,
                estEloSum = eloSum,
                estEloCount = eloCount,
                totalMoves = totalMoves,
                brilliantCount = brilliantCount,
                greatCount = greatCount,
                bestCount = bestCount,
                excellentCount = excellentCount,
                goodCount = goodCount,
                bookCount = bookCount,
                inaccuracyCount = inaccuracyCount,
                mistakeCount = mistakeCount,
                missCount = missCount,
                blunderCount = blunderCount,
                motifCountsJson = json.encodeToString(intMapSerializer, motifCounts),
                updatedAt = updatedAt
            )
        }
    }
}
