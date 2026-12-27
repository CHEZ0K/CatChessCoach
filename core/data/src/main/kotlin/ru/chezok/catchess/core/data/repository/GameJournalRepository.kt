package ru.chezok.catchess.core.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import ru.chezok.catchess.core.data.db.CatChessDatabase
import ru.chezok.catchess.core.data.db.GameEntity
import ru.chezok.catchess.core.data.db.GameMoveEntity
import ru.chezok.catchess.core.data.db.MoveAnalysisEntity

/**
 * Sanitizes free-text queries before passing them to SQLite FTS4 MATCH.
 * Strips FTS4 operators and wraps each term as a quoted prefix token ("term"*).
 */
object FtsQuerySanitizer {
    private val NON_TOKEN_CHARS = Regex("""["*^():\-+{}~\\/!?]""")
    private val WHITESPACE = Regex("""\s+""")

    fun sanitize(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val tokens = raw.replace(NON_TOKEN_CHARS, " ")
            .trim()
            .split(WHITESPACE)
            .filter { it.isNotBlank() }
            .take(12)
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" ") { "\"$it\"*" }
    }
}

/**
 * Normalizes tags for safe JSON array storage and LIKE matching across SQLite API 26+.
 */
object TagNormalizer {
    private val ALLOWED = Regex("""^[a-z\u0430-\u044f\u04510-9_-]{1,32}$""")
    private val json = Json { ignoreUnknownKeys = true }
    private val stringListSerializer = ListSerializer(String.serializer())

    fun normalize(tags: Collection<String>): List<String> = tags
        .map { it.trim().lowercase().replace(' ', '_') }
        .filter { ALLOWED.matches(it) }
        .distinct()
        .sorted()

    fun encode(tags: Collection<String>): String =
        json.encodeToString(stringListSerializer, normalize(tags))

    fun decode(tagsJson: String): List<String> =
        if (tagsJson.isBlank()) emptyList() else runCatching {
            json.decodeFromString(stringListSerializer, tagsJson)
        }.getOrDefault(emptyList())
}

/**
 * Builds parameterized SQL queries for journal filtering, sorting, FTS4 search,
 * and keyset pagination. User values are strictly bound via positional placeholders.
 */
object GameJournalQueryBuilder {
    private const val SELECT_LIST_COLUMNS = """
        g.id, g.gameUuid, g.source, g.whiteName, g.blackName, g.whiteElo, g.blackElo,
        g.playerColor, g.result, g.timeControl, g.ecoCode, g.openingName,
        g.startedAt, g.plyCount, g.isReviewed, g.isInterrupted,
        g.whiteAccuracy, g.blackAccuracy, g.isFavorite, g.tagsJson
    """

    fun buildKeysetQuery(
        filter: GameFilter,
        cursor: GamePageCursor?,
        limit: Int
    ): SimpleSQLiteQuery {
        val args = ArrayList<Any>()
        val sql = StringBuilder("SELECT ").append(SELECT_LIST_COLUMNS).append(" FROM games g")
        appendJoinsAndWhere(sql, args, filter, cursor)
        appendOrderBy(sql, filter.sortOrder)
        sql.append(" LIMIT ?")
        args.add(limit)
        return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
    }

    fun buildPagingQuery(filter: GameFilter): SimpleSQLiteQuery {
        val args = ArrayList<Any>()
        val sql = StringBuilder("SELECT ").append(SELECT_LIST_COLUMNS).append(" FROM games g")
        appendJoinsAndWhere(sql, args, filter, cursor = null)
        appendOrderBy(sql, filter.sortOrder)
        return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
    }

    private fun appendJoinsAndWhere(
        sql: StringBuilder,
        args: MutableList<Any>,
        filter: GameFilter,
        cursor: GamePageCursor?
    ) {
        val ftsQuery = FtsQuerySanitizer.sanitize(filter.searchQuery)
        if (ftsQuery != null) {
            sql.append(" INNER JOIN games_fts ON g.id = games_fts.rowid")
        }

        val conditions = ArrayList<String>()
        if (ftsQuery != null) {
            conditions.add("games_fts MATCH ?")
            args.add(ftsQuery)
        }
        if (!filter.includeInterrupted) {
            conditions.add("g.isInterrupted = 0")
        }
        if (filter.sources.isNotEmpty()) {
            conditions.add("g.source IN (${placeholders(filter.sources.size)})")
            filter.sources.forEach { args.add(it.name) }
        }
        if (filter.playerColors.isNotEmpty()) {
            conditions.add("g.playerColor IN (${placeholders(filter.playerColors.size)})")
            filter.playerColors.forEach { args.add(it.name) }
        }
        if (filter.results.isNotEmpty()) {
            conditions.add("g.result IN (${placeholders(filter.results.size)})")
            filter.results.forEach { args.add(it.pgnToken) }
        }
        if (filter.outcomes.isNotEmpty()) {
            val outcomeClauses = filter.outcomes.map { outcome ->
                when (outcome) {
                    PlayerOutcome.WIN -> "((g.playerColor = 'WHITE' AND g.result = '1-0') OR (g.playerColor = 'BLACK' AND g.result = '0-1'))"
                    PlayerOutcome.LOSS -> "((g.playerColor = 'WHITE' AND g.result = '0-1') OR (g.playerColor = 'BLACK' AND g.result = '1-0'))"
                    PlayerOutcome.DRAW -> "(g.result = '1/2-1/2')"
                    PlayerOutcome.ONGOING -> "(g.result = '*')"
                }
            }
            conditions.add("(${outcomeClauses.joinToString(" OR ")})")
        }
        if (!filter.ecoPrefix.isNullOrBlank()) {
            conditions.add("g.ecoCode LIKE ?")
            args.add("${filter.ecoPrefix.trim().uppercase()}%")
        }
        if (filter.dateFromMs != null) {
            conditions.add("g.startedAt >= ?")
            args.add(filter.dateFromMs)
        }
        if (filter.dateToMs != null) {
            conditions.add("g.startedAt <= ?")
            args.add(filter.dateToMs)
        }
        if (filter.opponentEloMin != null) {
            conditions.add(
                "(CASE WHEN g.playerColor = 'WHITE' THEN g.blackElo WHEN g.playerColor = 'BLACK' THEN g.whiteElo ELSE NULL END) >= ?"
            )
            args.add(filter.opponentEloMin)
        }
        if (filter.opponentEloMax != null) {
            conditions.add(
                "(CASE WHEN g.playerColor = 'WHITE' THEN g.blackElo WHEN g.playerColor = 'BLACK' THEN g.whiteElo ELSE NULL END) <= ?"
            )
            args.add(filter.opponentEloMax)
        }
        when (filter.reviewFilter) {
            ReviewFilter.ALL -> Unit
            ReviewFilter.REVIEWED -> conditions.add("g.isReviewed = 1")
            ReviewFilter.UNREVIEWED -> conditions.add("g.isReviewed = 0")
        }
        if (filter.favoritesOnly) {
            conditions.add("g.isFavorite = 1")
        }
        val normalizedTags = TagNormalizer.normalize(filter.requiredTags)
        for (tag in normalizedTags) {
            conditions.add("g.tagsJson LIKE ?")
            args.add("%\"$tag\"%")
        }
        if (cursor != null) {
            if (filter.sortOrder == GameSortOrder.DATE_ASC) {
                conditions.add("(g.startedAt > ? OR (g.startedAt = ? AND g.id > ?))")
            } else {
                conditions.add("(g.startedAt < ? OR (g.startedAt = ? AND g.id < ?))")
            }
            args.add(cursor.startedAt)
            args.add(cursor.startedAt)
            args.add(cursor.id)
        }

        if (conditions.isNotEmpty()) {
            sql.append(" WHERE ").append(conditions.joinToString(" AND "))
        }
    }

    private fun appendOrderBy(sql: StringBuilder, sortOrder: GameSortOrder) {
        val clause = when (sortOrder) {
            GameSortOrder.DATE_DESC -> "g.startedAt DESC, g.id DESC"
            GameSortOrder.DATE_ASC -> "g.startedAt ASC, g.id ASC"
            GameSortOrder.ACCURACY_DESC ->
                "CASE WHEN g.playerColor = 'WHITE' THEN g.whiteAccuracy WHEN g.playerColor = 'BLACK' THEN g.blackAccuracy ELSE NULL END DESC, g.startedAt DESC, g.id DESC"
            GameSortOrder.ACCURACY_ASC ->
                "CASE WHEN g.playerColor = 'WHITE' THEN g.whiteAccuracy WHEN g.playerColor = 'BLACK' THEN g.blackAccuracy ELSE NULL END ASC, g.startedAt DESC, g.id DESC"
            GameSortOrder.OPPONENT_ELO_DESC ->
                "CASE WHEN g.playerColor = 'WHITE' THEN g.blackElo WHEN g.playerColor = 'BLACK' THEN g.whiteElo ELSE NULL END DESC, g.startedAt DESC, g.id DESC"
        }
        sql.append(" ORDER BY ").append(clause)
    }

    private fun placeholders(count: Int): String = List(count) { "?" }.joinToString(", ")
}

interface GameJournalRepository {
    suspend fun saveCompletedGame(game: GameEntity, mainLineMoves: List<GameMoveEntity>): Long
    suspend fun saveOrUpdateInterruptedGame(game: GameEntity, mainLineMoves: List<GameMoveEntity>): Long
    fun observeLatestInterruptedGame(): Flow<GameEntity?>
    suspend fun discardInterruptedGame(gameId: Long)

    suspend fun getGamesKeyset(
        filter: GameFilter = GameFilter(),
        cursor: GamePageCursor? = null,
        pageSize: Int = 30
    ): KeysetPage<GameSummary>

    fun observeGamesPaged(
        filter: GameFilter = GameFilter(),
        pageSize: Int = 30
    ): Flow<PagingData<GameSummary>>

    fun observeGame(gameId: Long): Flow<GameEntity?>
    fun observeGameTree(gameId: Long): Flow<List<GameMoveWithAnalysis>>

    suspend fun saveGameReview(
        gameId: Long,
        engineVersion: String,
        depth: Int,
        analyses: List<MoveAnalysisEntity>,
        summaryFields: ReviewSummaryFields
    )

    suspend fun addVariationMoves(parentMoveId: Long, moves: List<GameMoveEntity>): List<Long>
    suspend fun deleteVariationBranch(branchRootMoveId: Long)
    suspend fun updateMoveComment(moveId: Long, comment: String?)

    suspend fun setFavorite(gameId: Long, isFavorite: Boolean)
    suspend fun updateNotes(gameId: Long, notes: String)
    suspend fun updateTags(gameId: Long, tags: Set<String>)
    suspend fun deleteGames(gameIds: Set<Long>)
}

class GameJournalRepositoryImpl(
    private val database: CatChessDatabase,
    private val statsAggregator: JournalStatsAggregator,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : GameJournalRepository {

    private val gameDao = database.gameDao()
    private val moveDao = database.gameMoveDao()
    private val analysisDao = database.moveAnalysisDao()

    override suspend fun saveCompletedGame(
        game: GameEntity,
        mainLineMoves: List<GameMoveEntity>
    ): Long = withContext(Dispatchers.IO) {
        val now = clockMs()
        database.withTransaction {
            val existing = gameDao.getByUuid(game.gameUuid)
            val savedGame = game.copy(
                id = existing?.id ?: 0L,
                isInterrupted = false,
                endedAt = game.endedAt ?: now,
                plyCount = mainLineMoves.size,
                updatedAt = now
            )
            val gameId = if (existing == null) {
                gameDao.insert(savedGame)
            } else {
                gameDao.update(savedGame)
                moveDao.deleteAllForGame(existing.id)
                existing.id
            }

            insertMainLineMoves(gameId, mainLineMoves)

            val affectedBuckets = buildList {
                existing?.let { statsAggregator.bucketKeyFor(it)?.let(::add) }
                statsAggregator.bucketKeyFor(savedGame)?.let(::add)
            }
            statsAggregator.recomputeDailyBuckets(affectedBuckets)
            gameId
        }
    }

    override suspend fun saveOrUpdateInterruptedGame(
        game: GameEntity,
        mainLineMoves: List<GameMoveEntity>
    ): Long = withContext(Dispatchers.IO) {
        val now = clockMs()
        database.withTransaction {
            val existing = gameDao.getByUuid(game.gameUuid)
            val draft = game.copy(
                id = existing?.id ?: 0L,
                dedupHash = null,
                result = GameResult.ONGOING,
                termination = game.termination ?: TERMINATION_INTERRUPTED,
                isInterrupted = true,
                endedAt = null,
                plyCount = mainLineMoves.size,
                updatedAt = now
            )
            val gameId = if (existing == null) {
                gameDao.insert(draft)
            } else {
                gameDao.update(draft)
                moveDao.deleteAllForGame(existing.id)
                existing.id
            }
            insertMainLineMoves(gameId, mainLineMoves)
            gameId
        }
    }

    override fun observeLatestInterruptedGame(): Flow<GameEntity?> =
        gameDao.observeLatestInterrupted().flowOn(Dispatchers.IO)

    override suspend fun discardInterruptedGame(gameId: Long) {
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val existing = gameDao.getById(gameId) ?: return@withTransaction
                if (existing.isInterrupted) {
                    gameDao.deleteByIds(listOf(gameId))
                }
            }
        }
    }

    override suspend fun getGamesKeyset(
        filter: GameFilter,
        cursor: GamePageCursor?,
        pageSize: Int
    ): KeysetPage<GameSummary> = withContext(Dispatchers.IO) {
        val safeLimit = pageSize.coerceIn(1, 200)
        val query = GameJournalQueryBuilder.buildKeysetQuery(filter, cursor, safeLimit + 1)
        val rows = gameDao.queryListItems(query)
        val hasMore = rows.size > safeLimit
        val items = if (hasMore) rows.take(safeLimit) else rows
        val nextCursor = if (hasMore) {
            items.lastOrNull()?.let { GamePageCursor(it.startedAt, it.id) }
        } else {
            null
        }
        KeysetPage(items = items, nextCursor = nextCursor, hasMore = hasMore)
    }

    override fun observeGamesPaged(
        filter: GameFilter,
        pageSize: Int
    ): Flow<PagingData<GameSummary>> {
        val safePageSize = pageSize.coerceIn(1, 100)
        val query = GameJournalQueryBuilder.buildPagingQuery(filter)
        return Pager(
            config = PagingConfig(
                pageSize = safePageSize,
                prefetchDistance = safePageSize,
                enablePlaceholders = false
            ),
            pagingSourceFactory = { gameDao.pagingSource(query) }
        ).flow.flowOn(Dispatchers.IO)
    }

    override fun observeGame(gameId: Long): Flow<GameEntity?> =
        gameDao.observeById(gameId).flowOn(Dispatchers.IO)

    override fun observeGameTree(gameId: Long): Flow<List<GameMoveWithAnalysis>> =
        moveDao.observeAllWithAnalyses(gameId).flowOn(Dispatchers.IO)

    override suspend fun saveGameReview(
        gameId: Long,
        engineVersion: String,
        depth: Int,
        analyses: List<MoveAnalysisEntity>,
        summaryFields: ReviewSummaryFields
    ) {
        withContext(Dispatchers.IO) {
            val now = clockMs()
            database.withTransaction {
                val game = gameDao.getById(gameId) ?: return@withTransaction
                if (analyses.isNotEmpty()) {
                    analysisDao.upsertAll(analyses.map { it.copy(analyzedAt = now) })
                }
                gameDao.updateReviewSummary(
                    gameId = gameId,
                    engineVersion = engineVersion,
                    depth = depth,
                    whiteAccuracy = summaryFields.whiteAccuracy,
                    blackAccuracy = summaryFields.blackAccuracy,
                    whiteOpeningAcc = summaryFields.whiteOpeningAcc,
                    whiteMiddlegameAcc = summaryFields.whiteMiddlegameAcc,
                    whiteEndgameAcc = summaryFields.whiteEndgameAcc,
                    blackOpeningAcc = summaryFields.blackOpeningAcc,
                    blackMiddlegameAcc = summaryFields.blackMiddlegameAcc,
                    blackEndgameAcc = summaryFields.blackEndgameAcc,
                    whiteEstElo = summaryFields.whiteEstElo,
                    blackEstElo = summaryFields.blackEstElo,
                    updatedAt = now
                )
                statsAggregator.bucketKeyFor(game)?.let {
                    statsAggregator.recomputeDailyBucket(it)
                }
            }
        }
    }

    override suspend fun addVariationMoves(
        parentMoveId: Long,
        moves: List<GameMoveEntity>
    ): List<Long> = withContext(Dispatchers.IO) {
        if (moves.isEmpty()) return@withContext emptyList()
        database.withTransaction {
            val parent = moveDao.getById(parentMoveId) ?: return@withTransaction emptyList()
            val firstBranchOrder = moveDao.nextBranchOrder(parentMoveId)
            val insertedIds = ArrayList<Long>(moves.size)
            var currentParentId = parentMoveId
            moves.sortedBy { it.ply }.forEachIndexed { idx, move ->
                val entity = move.copy(
                    id = 0L,
                    gameId = parent.gameId,
                    parentMoveId = currentParentId,
                    isMainLine = false,
                    branchOrder = if (idx == 0) firstBranchOrder else 0
                )
                val newId = moveDao.insert(entity)
                insertedIds.add(newId)
                currentParentId = newId
            }
            insertedIds
        }
    }

    override suspend fun deleteVariationBranch(branchRootMoveId: Long) {
        withContext(Dispatchers.IO) {
            moveDao.deleteVariationBranch(branchRootMoveId)
        }
    }

    override suspend fun updateMoveComment(moveId: Long, comment: String?) {
        withContext(Dispatchers.IO) {
            moveDao.updateUserComment(moveId, comment?.trim()?.ifEmpty { null })
        }
    }

    override suspend fun setFavorite(gameId: Long, isFavorite: Boolean) {
        withContext(Dispatchers.IO) {
            gameDao.setFavorite(gameId, isFavorite, clockMs())
        }
    }

    override suspend fun updateNotes(gameId: Long, notes: String) {
        withContext(Dispatchers.IO) {
            gameDao.updateNotes(gameId, notes, clockMs())
        }
    }

    override suspend fun updateTags(gameId: Long, tags: Set<String>) {
        withContext(Dispatchers.IO) {
            gameDao.updateTags(gameId, TagNormalizer.encode(tags), clockMs())
        }
    }

    override suspend fun deleteGames(gameIds: Set<Long>) {
        if (gameIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            database.withTransaction {
                val buckets = HashSet<BucketKey>()
                gameIds.toList().chunked(SQLITE_IN_BATCH_SIZE).forEach { chunk ->
                    gameDao.getBucketSourcesByIds(chunk).forEach { ref ->
                        statsAggregator.bucketKeyFor(ref)?.let(buckets::add)
                    }
                    gameDao.deleteByIds(chunk)
                }
                statsAggregator.recomputeDailyBuckets(buckets)
            }
        }
    }

    private suspend fun insertMainLineMoves(gameId: Long, moves: List<GameMoveEntity>) {
        var parentId: Long? = null
        val sorted = moves.sortedBy { it.ply }
        for (move in sorted) {
            val entity = move.copy(
                id = 0L,
                gameId = gameId,
                parentMoveId = parentId,
                isMainLine = true,
                branchOrder = 0
            )
            parentId = moveDao.insert(entity)
        }
    }

    companion object {
        private const val SQLITE_IN_BATCH_SIZE = 500
        private const val TERMINATION_INTERRUPTED = "INTERRUPTED"
    }
}
