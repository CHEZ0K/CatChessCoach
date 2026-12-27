package ru.chezok.catchess.core.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.chess.Color
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.chess.GameNode
import ru.chezok.catchess.core.chess.GamePhase
import ru.chezok.catchess.core.chess.PgnGame
import ru.chezok.catchess.core.chess.PgnParser
import ru.chezok.catchess.core.data.db.CatChessDatabase
import ru.chezok.catchess.core.data.db.GameEntity
import ru.chezok.catchess.core.data.db.GameMoveEntity
import ru.chezok.catchess.core.data.db.MoveAnalysisEntity
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.charset.Charset
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Canonical SHA-256 deduplication hasher matching docs/data/09_database_and_journal_spec.md.
 * Comments, clocks, NAGs, whitespace, and variations are excluded so identical games exported
 * from different platforms produce the exact same hash.
 */
object PgnDedupHasher {
    private const val FIELD_SEPARATOR = "\u001F"
    private const val HEX_CHARS = "0123456789abcdef"
    private val MULTISPACE = Regex("""\s+""")

    fun normalizeHeader(raw: String?): String {
        if (raw == null) return ""
        val collapsed = raw.trim().replace(MULTISPACE, " ").lowercase(Locale.ROOT)
        return if (collapsed == "?" || collapsed == "-") "" else collapsed
    }

    fun computeDedupHash(
        white: String?,
        black: String?,
        date: String?,
        round: String?,
        result: String?,
        initialFen: String,
        mainlineMovesUci: List<String>
    ): String {
        val canonicalPayload = listOf(
            normalizeHeader(white),
            normalizeHeader(black),
            normalizeHeader(date),
            normalizeHeader(round),
            normalizeHeader(result),
            initialFen.trim().replace(MULTISPACE, " "),
            mainlineMovesUci.joinToString(" ") { it.trim().lowercase(Locale.ROOT) }
        ).joinToString(FIELD_SEPARATOR)

        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonicalPayload.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(HEX_CHARS[(b.toInt() ushr 4) and 0x0F])
            sb.append(HEX_CHARS[b.toInt() and 0x0F])
        }
        return sb.toString()
    }
}

/**
 * Streaming multi-game PGN import with progress/cancellation and SHA-256 deduplication,
 * configurable PGN export with [%eval] / [%clk] / comments / NAGs / variations, and FEN validation.
 */
class PgnIoService(
    private val database: CatChessDatabase,
    private val statsAggregator: JournalStatsAggregator,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val gameDao = database.gameDao()
    private val moveDao = database.gameMoveDao()
    private val coachCacheDao = database.coachCacheDao()

    fun importPgnText(
        pgnText: String,
        duplicatePolicy: DuplicatePolicy = DuplicatePolicy.SKIP,
        defaultPlayerColor: PlayerColor = PlayerColor.BOTH,
        batchSize: Int = DEFAULT_BATCH_SIZE
    ): Flow<PgnImportProgress> {
        val bytes = pgnText.toByteArray(Charsets.UTF_8)
        return importPgnStream(
            inputStream = ByteArrayInputStream(bytes),
            totalBytes = bytes.size.toLong(),
            duplicatePolicy = duplicatePolicy,
            defaultPlayerColor = defaultPlayerColor,
            batchSize = batchSize
        )
    }

    fun importPgnStream(
        inputStream: InputStream,
        totalBytes: Long? = null,
        duplicatePolicy: DuplicatePolicy = DuplicatePolicy.SKIP,
        defaultPlayerColor: PlayerColor = PlayerColor.BOTH,
        batchSize: Int = DEFAULT_BATCH_SIZE
    ): Flow<PgnImportProgress> = flow {
        val countingStream = CountingInputStream(inputStream)
        val safeBatchSize = batchSize.coerceIn(1, 100)
        val errors = ArrayList<PgnImportError>()
        val pendingBatch = ArrayList<PreparedImportGame>(safeBatchSize)
        val affectedBuckets = HashSet<BucketKey>()

        var gamesParsed = 0
        var gamesImported = 0
        var gamesSkipped = 0
        var gamesFailed = 0
        var currentTitle: String? = null

        val reader = BufferedReader(InputStreamReader(countingStream, UTF8_CHARSET), IO_BUFFER_SIZE)
        reader.use { br ->
            val sequence = PgnParser.parseSequence(br)
            for (pgnGame in sequence) {
                currentCoroutineContext().ensureActive()
                gamesParsed++

                val white = pgnGame.headers["White"]?.trim().orEmpty().ifEmpty { "Unknown" }
                val black = pgnGame.headers["Black"]?.trim().orEmpty().ifEmpty { "Unknown" }
                currentTitle = "$white vs $black"

                val variant = pgnGame.headers["Variant"]?.trim()
                if (!variant.isNullOrEmpty() && !variant.equals("Standard", ignoreCase = true)) {
                    gamesFailed++
                    errors.add(
                        PgnImportError(
                            gameIndex = gamesParsed,
                            lineNumber = 0,
                            reasonCode = "UNSUPPORTED_VARIANT",
                            message = "Unsupported variant: $variant",
                            titlePreview = currentTitle
                        )
                    )
                    emit(
                        PgnImportProgress(
                            bytesRead = countingStream.bytesRead,
                            totalBytes = totalBytes,
                            gamesParsed = gamesParsed,
                            gamesImported = gamesImported,
                            gamesSkippedDuplicate = gamesSkipped,
                            gamesFailed = gamesFailed,
                            currentTitle = currentTitle,
                            isFinished = false,
                            errors = errors.toList()
                        )
                    )
                    continue
                }

                val mainlineNodes = pgnGame.mainlineNodes().drop(1)
                if (mainlineNodes.size > MAX_PLY_COUNT) {
                    gamesFailed++
                    errors.add(
                        PgnImportError(
                            gameIndex = gamesParsed,
                            lineNumber = 0,
                            reasonCode = "MAX_PLY_EXCEEDED",
                            message = "Game exceeds max allowed ply count ($MAX_PLY_COUNT)",
                            titlePreview = currentTitle
                        )
                    )
                    continue
                }

                val prepared = buildPreparedGame(pgnGame, defaultPlayerColor, clockMs())
                pendingBatch.add(prepared)

                if (pendingBatch.size >= safeBatchSize) {
                    val outcome = persistBatch(pendingBatch, duplicatePolicy, affectedBuckets)
                    gamesImported += outcome.imported
                    gamesSkipped += outcome.skipped
                    pendingBatch.clear()

                    emit(
                        PgnImportProgress(
                            bytesRead = countingStream.bytesRead,
                            totalBytes = totalBytes,
                            gamesParsed = gamesParsed,
                            gamesImported = gamesImported,
                            gamesSkippedDuplicate = gamesSkipped,
                            gamesFailed = gamesFailed,
                            currentTitle = currentTitle,
                            isFinished = false,
                            errors = errors.toList()
                        )
                    )
                }
            }
        }

        if (pendingBatch.isNotEmpty()) {
            val outcome = persistBatch(pendingBatch, duplicatePolicy, affectedBuckets)
            gamesImported += outcome.imported
            gamesSkipped += outcome.skipped
            pendingBatch.clear()
        }

        if (affectedBuckets.isNotEmpty()) {
            database.withTransaction {
                statsAggregator.recomputeDailyBuckets(affectedBuckets)
            }
        }

        emit(
            PgnImportProgress(
                bytesRead = totalBytes ?: countingStream.bytesRead,
                totalBytes = totalBytes,
                gamesParsed = gamesParsed,
                gamesImported = gamesImported,
                gamesSkippedDuplicate = gamesSkipped,
                gamesFailed = gamesFailed,
                currentTitle = currentTitle,
                isFinished = true,
                errors = errors.toList()
            )
        )
    }.flowOn(Dispatchers.IO)

    suspend fun exportGameToPgn(
        gameId: Long,
        options: PgnExportOptions = PgnExportOptions()
    ): String = withContext(Dispatchers.IO) {
        val game = gameDao.getById(gameId) ?: return@withContext ""
        val movesWithAnalysis = moveDao.getAllWithAnalyses(gameId)
        val coachNotes = if (options.includeAnalysisComments) {
            loadCoachComments(movesWithAnalysis)
        } else {
            emptyMap()
        }
        formatGamePgn(game, movesWithAnalysis, coachNotes, options)
    }

    suspend fun exportGamesToStream(
        gameIds: List<Long>,
        outputStream: OutputStream,
        options: PgnExportOptions = PgnExportOptions()
    ): Int = withContext(Dispatchers.IO) {
        var exported = 0
        OutputStreamWriter(outputStream, UTF8_CHARSET).buffered(IO_BUFFER_SIZE).use { writer ->
            for (gameId in gameIds) {
                currentCoroutineContext().ensureActive()
                val pgn = exportGameToPgn(gameId, options)
                if (pgn.isNotEmpty()) {
                    if (exported > 0) writer.write("\n")
                    writer.write(pgn)
                    exported++
                }
            }
            writer.flush()
        }
        exported
    }

    fun validateAndNormalizeFen(rawFen: String): FenImportResult {
        val trimmed = rawFen.trim()
        if (trimmed.isEmpty()) {
            return FenImportResult.Invalid("FEN string is empty")
        }
        val position = FenCodec.decodeOrNull(trimmed)
            ?: return FenImportResult.Invalid("Invalid or illegal FEN position")
        val side = if (position.sideToMove == Color.WHITE) PlayerColor.WHITE else PlayerColor.BLACK
        return FenImportResult.Valid(normalizedFen = position.toFen(), sideToMove = side)
    }

    private suspend fun persistBatch(
        batch: List<PreparedImportGame>,
        policy: DuplicatePolicy,
        affectedBuckets: MutableSet<BucketKey>
    ): BatchOutcome {
        var imported = 0
        var skipped = 0
        database.withTransaction {
            val seenInBatch = HashSet<String>()
            for (item in batch) {
                val hash = item.game.dedupHash
                val existing = if (hash != null) {
                    if (hash in seenInBatch) null else gameDao.getByDedupHash(hash)
                } else {
                    null
                }

                if (hash != null && hash in seenInBatch && policy != DuplicatePolicy.IMPORT_AS_COPY) {
                    skipped++
                    continue
                }

                if (existing != null) {
                    when (policy) {
                        DuplicatePolicy.SKIP -> {
                            skipped++
                            continue
                        }
                        DuplicatePolicy.REPLACE_METADATA -> {
                            val mergedTags = TagNormalizer.encode(
                                TagNormalizer.decode(existing.tagsJson) + TagNormalizer.decode(item.game.tagsJson)
                            )
                            val updated = existing.copy(
                                whiteElo = existing.whiteElo ?: item.game.whiteElo,
                                blackElo = existing.blackElo ?: item.game.blackElo,
                                ecoCode = existing.ecoCode ?: item.game.ecoCode,
                                openingName = existing.openingName ?: item.game.openingName,
                                notes = existing.notes.ifBlank { item.game.notes },
                                tagsJson = mergedTags,
                                updatedAt = clockMs()
                            )
                            gameDao.update(updated)
                            skipped++
                            continue
                        }
                        DuplicatePolicy.IMPORT_AS_COPY -> {
                            val copyGame = item.game.copy(dedupHash = null)
                            val newId = gameDao.insert(copyGame)
                            insertMoveTree(newId, item.rootNode)
                            statsAggregator.bucketKeyFor(copyGame)?.let(affectedBuckets::add)
                            imported++
                            continue
                        }
                    }
                }

                val newId = gameDao.insert(item.game)
                insertMoveTree(newId, item.rootNode)
                if (hash != null) seenInBatch.add(hash)
                statsAggregator.bucketKeyFor(item.game)?.let(affectedBuckets::add)
                imported++
            }
        }
        return BatchOutcome(imported = imported, skipped = skipped)
    }

    private suspend fun insertMoveTree(gameId: Long, root: GameNode) {
        val stack = ArrayDeque<Triple<GameNode, Long?, Pair<Boolean, Int>>>()
        root.children.forEachIndexed { idx, child ->
            stack.addLast(Triple(child, null, (idx == 0) to idx))
        }
        while (stack.isNotEmpty()) {
            val (node, parentMoveId, branchInfo) = stack.removeFirst()
            val (isMainLine, branchOrder) = branchInfo
            val uci = node.uci ?: continue
            val san = node.san ?: uci
            val position = FenCodec.decodeOrNull(node.fen)
            val zobrist = position?.zobristHash ?: 0L
            val clockMs = node.clockSeconds?.let { (it * 1000.0).roundToLong() }
            val emtMs = node.embeddedAnnotations["emt"]?.let(::parseTimeToMs)
            val cleanedComment = stripInlineTags(node.comment)?.take(MAX_COMMENT_LENGTH)

            val entity = GameMoveEntity(
                gameId = gameId,
                parentMoveId = parentMoveId,
                ply = node.ply,
                isMainLine = isMainLine,
                branchOrder = branchOrder,
                uci = uci,
                san = san,
                fenAfter = node.fen,
                zobristHash = zobrist,
                clockRemainingMs = clockMs,
                thinkTimeMs = emtMs,
                ecoCode = null,
                phase = inferPhase(node.ply, position?.toFen() ?: node.fen),
                userComment = cleanedComment
            )
            val insertedId = moveDao.insert(entity)

            node.children.forEachIndexed { childIdx, child ->
                stack.addLast(Triple(child, insertedId, (isMainLine && childIdx == 0) to childIdx))
            }
        }
    }

    private suspend fun loadCoachComments(moves: List<GameMoveWithAnalysis>): Map<Long, String> {
        // Placeholder hook: returns empty map until :core:ai populates coach_cache keys per move.
        // Kept isolated to avoid unnecessary DB scans when no comments exist.
        return if (coachCacheDao.countAll() == 0) emptyMap() else emptyMap()
    }

    private fun buildPreparedGame(
        pgnGame: PgnGame,
        defaultPlayerColor: PlayerColor,
        nowMs: Long
    ): PreparedImportGame {
        val headers = pgnGame.headers
        val whiteName = headers["White"]?.trim().orEmpty().ifEmpty { "Unknown" }
        val blackName = headers["Black"]?.trim().orEmpty().ifEmpty { "Unknown" }
        val dateStr = headers["Date"]
        val roundStr = headers["Round"]
        val startedAt = parsePgnDateToEpochMs(dateStr, zoneId) ?: nowMs
        val mainlineUcis = pgnGame.mainlineUcis()
        val result = GameResult.fromPgn(pgnGame.result)
        val dedupHash = PgnDedupHasher.computeDedupHash(
            white = whiteName,
            black = blackName,
            date = dateStr,
            round = roundStr,
            result = result.pgnToken,
            initialFen = pgnGame.initialFen,
            mainlineMovesUci = mainlineUcis
        )

        val entity = GameEntity(
            gameUuid = UUID.randomUUID().toString(),
            dedupHash = dedupHash,
            source = GameSource.IMPORTED,
            whiteName = whiteName,
            blackName = blackName,
            whiteElo = headers["WhiteElo"]?.toIntOrNull(),
            blackElo = headers["BlackElo"]?.toIntOrNull(),
            playerColor = defaultPlayerColor,
            result = result,
            termination = headers["Termination"]?.trim(),
            timeControl = headers["TimeControl"]?.trim(),
            ecoCode = headers["ECO"]?.trim()?.uppercase(Locale.ROOT),
            openingName = headers["Opening"]?.trim(),
            startedAt = startedAt,
            endedAt = if (result == GameResult.ONGOING) null else startedAt,
            plyCount = mainlineUcis.size,
            isInterrupted = false,
            pgnFull = PgnParser.exportPgn(pgnGame),
            initialFen = pgnGame.initialFen,
            notes = stripInlineTags(pgnGame.root.comment).orEmpty(),
            updatedAt = nowMs
        )
        return PreparedImportGame(game = entity, rootNode = pgnGame.root)
    }

    private data class PreparedImportGame(
        val game: GameEntity,
        val rootNode: GameNode
    )

    private data class BatchOutcome(
        val imported: Int,
        val skipped: Int
    )

    private class CountingInputStream(private val delegate: InputStream) : InputStream() {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = delegate.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }

        override fun close() = delegate.close()
    }

    companion object {
        const val DEFAULT_BATCH_SIZE = 25
        private const val IO_BUFFER_SIZE = 64 * 1024
        private const val MAX_PLY_COUNT = 1500
        private const val MAX_COMMENT_LENGTH = 16 * 1024
        private val UTF8_CHARSET: Charset = Charsets.UTF_8

        private val INLINE_TAG_REGEX = Regex("""\[%[a-zA-Z]+\s+[^\]]+]""")
        private val TIME_REGEX = Regex("""^(\d+):(\d{1,2}):(\d{1,2}(?:\.\d+)?)$""")
        private val DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.US)

        private val json = Json { ignoreUnknownKeys = true }
        private val stringListSerializer = ListSerializer(String.serializer())
        private val ERROR_PV_CLASSIFICATIONS = setOf(
            MoveClassification.INACCURACY,
            MoveClassification.MISTAKE,
            MoveClassification.MISS,
            MoveClassification.BLUNDER
        )

        internal fun stripInlineTags(comment: String?): String? {
            if (comment.isNullOrBlank()) return null
            val cleaned = comment.replace(INLINE_TAG_REGEX, "").trim()
                .replace(Regex("""\s+"""), " ")
            return cleaned.ifEmpty { null }
        }

        internal fun parseTimeToMs(raw: String): Long? {
            val m = TIME_REGEX.matchEntire(raw.trim()) ?: return null
            val h = m.groupValues[1].toLongOrNull() ?: return null
            val min = m.groupValues[2].toLongOrNull() ?: return null
            val sec = m.groupValues[3].toDoubleOrNull() ?: return null
            return ((h * 3600.0 + min * 60.0 + sec) * 1000.0).roundToLong()
        }

        fun formatClockTag(clockMs: Long): String {
            val totalSeconds = (clockMs.coerceAtLeast(0L) / 1000.0)
            val hours = (totalSeconds / 3600).toLong()
            val minutes = ((totalSeconds % 3600) / 60).toLong()
            val seconds = totalSeconds % 60
            return if (clockMs % 1000L == 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds.toLong())
            } else {
                String.format(Locale.US, "%d:%02d:%04.1f", hours, minutes, seconds)
            }
        }

        fun formatEvalTag(analysis: MoveAnalysisEntity): String? = when (analysis.scoreType) {
            ScoreType.CP -> String.format(Locale.US, "%.2f", analysis.scoreValue / 100.0)
            ScoreType.MATE -> "#${analysis.scoreValue}"
            ScoreType.TABLEBASE -> when {
                analysis.scoreValue >= 19_000 -> "#+99"
                analysis.scoreValue <= -19_000 -> "#-99"
                else -> "0.00"
            }
        }

        fun formatGamePgn(
            game: GameEntity,
            movesWithAnalysis: List<GameMoveWithAnalysis>,
            coachCommentsByMoveId: Map<Long, String> = emptyMap(),
            options: PgnExportOptions = PgnExportOptions(),
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String {
            val sb = StringBuilder()
            val dateStr = java.time.Instant.ofEpochMilli(game.startedAt)
                .atZone(zoneId)
                .toLocalDate()
                .format(DATE_FORMATTER)

            fun tag(name: String, value: String?) {
                if (value.isNullOrBlank()) return
                val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
                sb.append('[').append(name).append(" \"").append(escaped).append("\"]\n")
            }

            // Seven Tag Roster in canonical order.
            tag("Event", if (game.source == GameSource.PLAYED) "CatChessCoach Game" else "Imported Game")
            tag("Site", "CatChessCoach")
            tag("Date", dateStr)
            tag("Round", "-")
            tag("White", game.whiteName)
            tag("Black", game.blackName)
            tag("Result", game.result.pgnToken)

            // Optional standard headers.
            tag("WhiteElo", game.whiteElo?.toString())
            tag("BlackElo", game.blackElo?.toString())
            tag("TimeControl", game.timeControl)
            tag("ECO", game.ecoCode)
            tag("Opening", game.openingName)
            tag("Termination", game.termination)

            if (game.initialFen != FenCodec.STARTPOS_FEN) {
                tag("SetUp", "1")
                tag("FEN", game.initialFen)
            }

            if (options.includePrivateMetadata) {
                game.whiteAccuracy?.let { tag("CatChessAccuracyWhite", String.format(Locale.US, "%.1f", it)) }
                game.blackAccuracy?.let { tag("CatChessAccuracyBlack", String.format(Locale.US, "%.1f", it)) }
                game.whiteEstElo?.let { tag("CatChessEstEloWhite", it.toString()) }
                game.blackEstElo?.let { tag("CatChessEstEloBlack", it.toString()) }
                tag("CatChessEngine", game.reviewEngineVersion)
            }

            sb.append('\n')

            val childrenByParent = movesWithAnalysis.groupBy { it.move.parentMoveId }
            val tokens = ArrayList<String>()

            if (options.includeUserNotes && game.notes.isNotBlank()) {
                tokens.add("{ ${game.notes.trim()} }")
            }

            emitLineTokens(
                parentMoveId = null,
                childrenByParent = childrenByParent,
                coachCommentsByMoveId = coachCommentsByMoveId,
                options = options,
                out = tokens,
                forceMoveNumber = true,
                initialFen = game.initialFen
            )
            tokens.add(game.result.pgnToken)

            val wrap = options.lineWrapColumn.coerceAtLeast(40)
            var lineLen = 0
            for (tok in tokens) {
                if (lineLen == 0) {
                    sb.append(tok)
                    lineLen = tok.length
                } else if (lineLen + 1 + tok.length <= wrap) {
                    sb.append(' ').append(tok)
                    lineLen += 1 + tok.length
                } else {
                    sb.append('\n').append(tok)
                    lineLen = tok.length
                }
            }
            sb.append('\n')
            return sb.toString()
        }

        private fun emitLineTokens(
            parentMoveId: Long?,
            childrenByParent: Map<Long?, List<GameMoveWithAnalysis>>,
            coachCommentsByMoveId: Map<Long, String>,
            options: PgnExportOptions,
            out: MutableList<String>,
            forceMoveNumber: Boolean,
            initialFen: String
        ) {
            val siblings = childrenByParent[parentMoveId] ?: return
            val main = siblings.firstOrNull { it.move.isMainLine } ?: siblings.firstOrNull() ?: return
            val alternatives = if (options.includeVariations) {
                siblings.filter { it.move.id != main.move.id }.sortedBy { it.move.branchOrder }
            } else {
                emptyList()
            }

            val isWhite = JournalStatsAggregator.determineMoverColor(initialFen, main.move.ply) == PlayerColor.WHITE
            val moveNumber = (main.move.ply + 1) / 2
            if (isWhite) {
                out.add("$moveNumber.")
            } else if (forceMoveNumber) {
                out.add("$moveNumber...")
            }

            out.add(main.move.san)

            val analysis = main.analysis
            if (options.includeNags && analysis != null) {
                analysis.classification.nag?.let { out.add(it) }
            }

            val commentParts = ArrayList<String>()
            if (options.includeAnalysisComments) {
                coachCommentsByMoveId[main.move.id]?.takeIf { it.isNotBlank() }?.let(commentParts::add)
            }
            main.move.userComment?.takeIf { it.isNotBlank() }?.let(commentParts::add)
            if (options.includeEvalTags && analysis != null) {
                formatEvalTag(analysis)?.let { commentParts.add("[%eval $it]") }
            }
            if (options.includeClockTags && main.move.clockRemainingMs != null) {
                commentParts.add("[%clk ${formatClockTag(main.move.clockRemainingMs)}]")
            }
            if (options.includeEmtTags && main.move.thinkTimeMs != null) {
                commentParts.add("[%emt ${formatClockTag(main.move.thinkTimeMs)}]")
            }
            val emittedComment = commentParts.isNotEmpty()
            if (emittedComment) {
                out.add("{ ${commentParts.joinToString(" ")} }")
            }

            if (options.includeBestLinePv && analysis?.pv1Json != null) {
                val pvMoves = runCatching {
                    json.decodeFromString(stringListSerializer, analysis.pv1Json)
                }.getOrDefault(emptyList())
                if (pvMoves.isNotEmpty() && analysis.classification in ERROR_PV_CLASSIFICATIONS) {
                    out.add("(${pvMoves.take(6).joinToString(" ")})")
                }
            }

            for (alt in alternatives) {
                val varTokens = ArrayList<String>()
                emitVariationBranch(
                    node = alt,
                    childrenByParent = childrenByParent,
                    coachCommentsByMoveId = coachCommentsByMoveId,
                    options = options,
                    out = varTokens,
                    initialFen = initialFen
                )
                if (varTokens.isNotEmpty()) {
                    varTokens[0] = "(" + varTokens[0]
                    varTokens[varTokens.lastIndex] = varTokens.last() + ")"
                    out.addAll(varTokens)
                }
            }

            emitLineTokens(
                parentMoveId = main.move.id,
                childrenByParent = childrenByParent,
                coachCommentsByMoveId = coachCommentsByMoveId,
                options = options,
                out = out,
                forceMoveNumber = emittedComment || alternatives.isNotEmpty(),
                initialFen = initialFen
            )
        }

        private fun emitVariationBranch(
            node: GameMoveWithAnalysis,
            childrenByParent: Map<Long?, List<GameMoveWithAnalysis>>,
            coachCommentsByMoveId: Map<Long, String>,
            options: PgnExportOptions,
            out: MutableList<String>,
            initialFen: String
        ) {
            val isWhite = JournalStatsAggregator.determineMoverColor(initialFen, node.move.ply) == PlayerColor.WHITE
            val moveNumber = (node.move.ply + 1) / 2
            out.add(if (isWhite) "$moveNumber." else "$moveNumber...")
            out.add(node.move.san)
            if (options.includeNags) {
                node.analysis?.classification?.nag?.let { out.add(it) }
            }
            node.move.userComment?.takeIf { it.isNotBlank() }?.let {
                out.add("{ $it }")
            }
            emitLineTokens(
                parentMoveId = node.move.id,
                childrenByParent = childrenByParent,
                coachCommentsByMoveId = coachCommentsByMoveId,
                options = options,
                out = out,
                forceMoveNumber = !node.move.userComment.isNullOrBlank(),
                initialFen = initialFen
            )
        }

        private fun parsePgnDateToEpochMs(dateStr: String?, zoneId: ZoneId): Long? {
            if (dateStr.isNullOrBlank() || '?' in dateStr) return null
            return runCatching {
                LocalDate.parse(dateStr.trim(), DATE_FORMATTER)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
        }

        private fun inferPhase(ply: Int, fen: String): GamePhase {
            if (ply <= 16) return GamePhase.OPENING
            val board = fen.substringBefore(' ')
            var majorMinor = 0
            for (ch in board) {
                when (ch.lowercaseChar()) {
                    'q' -> majorMinor += 9
                    'r' -> majorMinor += 5
                    'b', 'n' -> majorMinor += 3
                }
            }
            return if (majorMinor <= 24) GamePhase.ENDGAME else GamePhase.MIDDLEGAME
        }
    }
}
