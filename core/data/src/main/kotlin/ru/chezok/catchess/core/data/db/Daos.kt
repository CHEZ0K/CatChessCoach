package ru.chezok.catchess.core.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Update
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import ru.chezok.catchess.core.data.repository.CoachCacheSource
import ru.chezok.catchess.core.data.repository.EvalPointTuple
import ru.chezok.catchess.core.data.repository.GameBucketRefTuple
import ru.chezok.catchess.core.data.repository.GameMoveWithAnalysis
import ru.chezok.catchess.core.data.repository.GameSource
import ru.chezok.catchess.core.data.repository.GameSummary
import ru.chezok.catchess.core.data.repository.MoveDiagnosticTuple
import ru.chezok.catchess.core.data.repository.OpeningStat
import ru.chezok.catchess.core.data.repository.PlayerColor

@Dao
interface GameDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(game: GameEntity): Long

    @Update
    suspend fun update(game: GameEntity)

    @Query("SELECT * FROM games WHERE id = :gameId")
    suspend fun getById(gameId: Long): GameEntity?

    @Query("SELECT * FROM games WHERE id = :gameId")
    fun observeById(gameId: Long): Flow<GameEntity?>

    @Query("SELECT * FROM games WHERE gameUuid = :uuid LIMIT 1")
    suspend fun getByUuid(uuid: String): GameEntity?

    @Query("SELECT * FROM games WHERE dedupHash = :hash LIMIT 1")
    suspend fun getByDedupHash(hash: String): GameEntity?

    @Query("SELECT * FROM games WHERE isInterrupted = 1 ORDER BY updatedAt DESC LIMIT 1")
    fun observeLatestInterrupted(): Flow<GameEntity?>

    @Query("SELECT * FROM games WHERE isInterrupted = 1 ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getLatestInterrupted(): GameEntity?

    @RawQuery(observedEntities = [GameEntity::class, GameFtsEntity::class])
    suspend fun queryListItems(query: SupportSQLiteQuery): List<GameSummary>

    @RawQuery(observedEntities = [GameEntity::class, GameFtsEntity::class])
    fun pagingSource(query: SupportSQLiteQuery): PagingSource<Int, GameSummary>

    @RawQuery(observedEntities = [GameEntity::class, GameFtsEntity::class])
    fun observeGameIds(query: SupportSQLiteQuery): Flow<List<Long>>

    @Query("UPDATE games SET isFavorite = :favorite, updatedAt = :updatedAt WHERE id = :gameId")
    suspend fun setFavorite(gameId: Long, favorite: Boolean, updatedAt: Long)

    @Query("UPDATE games SET notes = :notes, updatedAt = :updatedAt WHERE id = :gameId")
    suspend fun updateNotes(gameId: Long, notes: String, updatedAt: Long)

    @Query("UPDATE games SET tagsJson = :tagsJson, updatedAt = :updatedAt WHERE id = :gameId")
    suspend fun updateTags(gameId: Long, tagsJson: String, updatedAt: Long)

    @Query(
        """
        UPDATE games SET
            isReviewed = 1,
            reviewEngineVersion = :engineVersion,
            reviewDepth = :depth,
            whiteAccuracy = :whiteAccuracy,
            blackAccuracy = :blackAccuracy,
            whiteOpeningAcc = :whiteOpeningAcc,
            whiteMiddlegameAcc = :whiteMiddlegameAcc,
            whiteEndgameAcc = :whiteEndgameAcc,
            blackOpeningAcc = :blackOpeningAcc,
            blackMiddlegameAcc = :blackMiddlegameAcc,
            blackEndgameAcc = :blackEndgameAcc,
            whiteEstElo = :whiteEstElo,
            blackEstElo = :blackEstElo,
            updatedAt = :updatedAt
        WHERE id = :gameId
        """
    )
    suspend fun updateReviewSummary(
        gameId: Long,
        engineVersion: String,
        depth: Int,
        whiteAccuracy: Double?,
        blackAccuracy: Double?,
        whiteOpeningAcc: Double?,
        whiteMiddlegameAcc: Double?,
        whiteEndgameAcc: Double?,
        blackOpeningAcc: Double?,
        blackMiddlegameAcc: Double?,
        blackEndgameAcc: Double?,
        whiteEstElo: Int?,
        blackEstElo: Int?,
        updatedAt: Long
    )

    @Query("DELETE FROM games WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT id, startedAt, source, playerColor FROM games WHERE id IN (:ids)")
    suspend fun getBucketSourcesByIds(ids: List<Long>): List<GameBucketRefTuple>

    @Query(
        """
        SELECT id, startedAt, source, playerColor FROM games
        WHERE isInterrupted = 0 AND playerColor IN ('WHITE', 'BLACK') AND result != '*'
        """
    )
    suspend fun getAllCompletedPlayerBucketRefs(): List<GameBucketRefTuple>

    @Query("SELECT COUNT(*) FROM games")
    suspend fun countAll(): Int

    @Query(
        """
        SELECT * FROM games
        WHERE isInterrupted = 0
          AND source = :source
          AND playerColor = :playerColor
          AND startedAt BETWEEN :dayStartMs AND :dayEndMs
        """
    )
    suspend fun getGamesForDayBucket(
        source: GameSource,
        playerColor: PlayerColor,
        dayStartMs: Long,
        dayEndMs: Long
    ): List<GameEntity>

    @Query(
        """
        SELECT ecoCode, openingName,
               COUNT(*) AS gamesCount,
               SUM(CASE WHEN (playerColor = 'WHITE' AND result = '1-0')
                          OR (playerColor = 'BLACK' AND result = '0-1') THEN 1 ELSE 0 END) AS wins,
               SUM(CASE WHEN result = '1/2-1/2' THEN 1 ELSE 0 END) AS draws,
               SUM(CASE WHEN (playerColor = 'WHITE' AND result = '0-1')
                          OR (playerColor = 'BLACK' AND result = '1-0') THEN 1 ELSE 0 END) AS losses,
               AVG(CASE WHEN isReviewed = 1 THEN
                   CASE WHEN playerColor = 'WHITE' THEN whiteAccuracy ELSE blackAccuracy END
               END) AS avgAccuracy,
               COUNT(CASE WHEN isReviewed = 1 THEN 1 END) AS reviewedCount
        FROM games
        WHERE isInterrupted = 0
          AND playerColor IN ('WHITE', 'BLACK')
          AND result != '*'
          AND ecoCode IS NOT NULL AND ecoCode != ''
          AND startedAt BETWEEN :fromMs AND :toMs
          AND (:source IS NULL OR source = :source)
          AND (:playerColor IS NULL OR playerColor = :playerColor)
        GROUP BY ecoCode
        HAVING COUNT(*) >= :minGames
        """
    )
    suspend fun getOpeningStats(
        fromMs: Long,
        toMs: Long,
        source: GameSource?,
        playerColor: PlayerColor?,
        minGames: Int
    ): List<OpeningStat>

    @Query(
        """
        SELECT COUNT(*) FROM games
        WHERE isInterrupted = 0
          AND playerColor IN ('WHITE', 'BLACK')
          AND result != '*'
          AND startedAt BETWEEN :fromMs AND :toMs
          AND (:source IS NULL OR source = :source)
          AND (:playerColor IS NULL OR playerColor = :playerColor)
          AND (ecoCode IS NULL OR ecoCode = '')
        """
    )
    suspend fun countUnknownOpeningGames(
        fromMs: Long,
        toMs: Long,
        source: GameSource?,
        playerColor: PlayerColor?
    ): Int

    @Query("SELECT id FROM games WHERE isInterrupted = 0 ORDER BY startedAt DESC, id DESC")
    suspend fun getAllNonInterruptedIds(): List<Long>

    @Query("SELECT id FROM games WHERE id IN (:ids)")
    suspend fun existingIds(ids: List<Long>): List<Long>
}

@Dao
interface GameMoveDao {
    @Insert
    suspend fun insert(move: GameMoveEntity): Long

    @Insert
    suspend fun insertAll(moves: List<GameMoveEntity>): List<Long>

    @Query("SELECT * FROM game_moves WHERE id = :moveId LIMIT 1")
    suspend fun getById(moveId: Long): GameMoveEntity?

    @Query("SELECT * FROM game_moves WHERE gameId = :gameId AND isMainLine = 1 ORDER BY ply ASC")
    suspend fun getMainLine(gameId: Long): List<GameMoveEntity>

    @Query("SELECT * FROM game_moves WHERE gameId = :gameId ORDER BY ply ASC, isMainLine DESC, branchOrder ASC")
    suspend fun getAllForGame(gameId: Long): List<GameMoveEntity>

    @Transaction
    @Query("SELECT * FROM game_moves WHERE gameId = :gameId ORDER BY ply ASC, isMainLine DESC, branchOrder ASC")
    fun observeAllWithAnalyses(gameId: Long): Flow<List<GameMoveWithAnalysis>>

    @Transaction
    @Query("SELECT * FROM game_moves WHERE gameId = :gameId ORDER BY ply ASC, isMainLine DESC, branchOrder ASC")
    suspend fun getAllWithAnalyses(gameId: Long): List<GameMoveWithAnalysis>

    @Transaction
    @Query("SELECT * FROM game_moves WHERE gameId = :gameId AND isMainLine = 1 ORDER BY ply ASC")
    suspend fun getMainLineWithAnalyses(gameId: Long): List<GameMoveWithAnalysis>

    @Query(
        """
        SELECT m.id AS moveId, m.ply, m.san, m.phase,
               a.scoreType, a.scoreValue, a.wdlWin, a.wdlDraw, a.wdlLoss,
               a.deltaWinPct, a.classification
        FROM game_moves m
        LEFT JOIN move_analyses a ON a.moveId = m.id
        WHERE m.gameId = :gameId AND m.isMainLine = 1
        ORDER BY m.ply ASC
        """
    )
    suspend fun getEvalPoints(gameId: Long): List<EvalPointTuple>

    @Query("SELECT COALESCE(MAX(branchOrder), -1) + 1 FROM game_moves WHERE parentMoveId = :parentMoveId")
    suspend fun nextBranchOrder(parentMoveId: Long): Int

    @Query("UPDATE game_moves SET userComment = :comment WHERE id = :moveId")
    suspend fun updateUserComment(moveId: Long, comment: String?)

    @Query("DELETE FROM game_moves WHERE id = :branchRootMoveId AND isMainLine = 0")
    suspend fun deleteVariationBranch(branchRootMoveId: Long)

    @Query("DELETE FROM game_moves WHERE gameId = :gameId")
    suspend fun deleteAllForGame(gameId: Long)

    @Query("SELECT COUNT(*) FROM game_moves")
    suspend fun countAll(): Int
}

@Dao
interface MoveAnalysisDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<MoveAnalysisEntity>)

    @Query("SELECT * FROM move_analyses WHERE moveId = :moveId LIMIT 1")
    suspend fun getByMoveId(moveId: Long): MoveAnalysisEntity?

    @Query(
        """
        SELECT g.id AS gameId, m.ply, g.initialFen, g.playerColor, a.classification, a.motifsJson
        FROM move_analyses a
        INNER JOIN game_moves m ON m.id = a.moveId
        INNER JOIN games g ON g.id = m.gameId
        WHERE g.id IN (:gameIds)
          AND m.isMainLine = 1
        """
    )
    suspend fun getMoveDiagnosticsForGames(gameIds: List<Long>): List<MoveDiagnosticTuple>

    @Query("DELETE FROM move_analyses WHERE moveId IN (SELECT id FROM game_moves WHERE gameId = :gameId)")
    suspend fun deleteForGame(gameId: Long)

    @Query("SELECT COUNT(*) FROM move_analyses")
    suspend fun countAll(): Int
}

@Dao
interface PositionEvalCacheDao {
    @Query("SELECT * FROM position_eval_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun get(cacheKey: String): PositionEvalCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putForce(entity: PositionEvalCacheEntity)

    @Transaction
    suspend fun putIfBetter(entity: PositionEvalCacheEntity): Boolean {
        val existing = get(entity.cacheKey)
        val shouldReplace = existing == null ||
            entity.depth > existing.depth ||
            (entity.depth == existing.depth && entity.multiPv >= existing.multiPv)
        if (shouldReplace) {
            putForce(entity)
        }
        return shouldReplace
    }

    @Query(
        """
        UPDATE position_eval_cache
        SET lastAccessedAt = :nowMs
        WHERE cacheKey = :cacheKey AND lastAccessedAt < :staleBeforeMs
        """
    )
    suspend fun touchIfStale(cacheKey: String, nowMs: Long, staleBeforeMs: Long)

    @Query("SELECT COUNT(*) FROM position_eval_cache")
    suspend fun countAll(): Int

    @Query(
        """
        DELETE FROM position_eval_cache
        WHERE cacheKey IN (
            SELECT cacheKey FROM position_eval_cache
            ORDER BY lastAccessedAt ASC
            LIMIT :limit
        )
        """
    )
    suspend fun evictOldest(limit: Int): Int

    @Query("DELETE FROM position_eval_cache")
    suspend fun clearAll()
}

@Dao
interface CoachProfileDao {
    @Query("SELECT * FROM coach_profiles ORDER BY isBuiltIn DESC, createdAt ASC")
    fun observeAll(): Flow<List<CoachProfileEntity>>

    @Query("SELECT * FROM coach_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CoachProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: CoachProfileEntity)

    @Query("DELETE FROM coach_profiles WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustom(id: String): Int
}

@Dao
interface CoachCacheDao {
    @Query("SELECT * FROM coach_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun get(cacheKey: String): CoachCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUnsafe(entry: CoachCacheEntity)

    /**
     * Prevents an offline template fallback from ever overwriting a cached LLM response.
     * An LLM response may always replace an offline template or an older LLM response.
     */
    @Transaction
    suspend fun upsertWithPriority(entry: CoachCacheEntity): Boolean {
        val existing = get(entry.cacheKey)
        if (existing != null &&
            existing.source == CoachCacheSource.LLM &&
            entry.source == CoachCacheSource.OFFLINE_TEMPLATE
        ) {
            return false
        }
        upsertUnsafe(entry)
        return true
    }

    @Query(
        """
        UPDATE coach_cache
        SET lastAccessedAt = :nowMs
        WHERE cacheKey = :cacheKey AND lastAccessedAt < :staleBeforeMs
        """
    )
    suspend fun touchIfStale(cacheKey: String, nowMs: Long, staleBeforeMs: Long)

    @Query("DELETE FROM coach_cache WHERE coachProfileId = :profileId")
    suspend fun clearForProfile(profileId: String): Int

    @Query("DELETE FROM coach_cache WHERE source = 'OFFLINE_TEMPLATE'")
    suspend fun deleteOfflineTemplates(): Int

    @Query("SELECT COUNT(*) FROM coach_cache WHERE source = 'LLM'")
    suspend fun countLlm(): Int

    @Query("DELETE FROM coach_cache WHERE source = 'LLM' AND lastAccessedAt < :expiresBeforeMs")
    suspend fun deleteExpiredLlm(expiresBeforeMs: Long): Int

    @Query(
        """
        DELETE FROM coach_cache
        WHERE cacheKey IN (
            SELECT cacheKey FROM coach_cache
            ORDER BY lastAccessedAt ASC
            LIMIT :limit
        )
        """
    )
    suspend fun evictOldest(limit: Int): Int

    @Query("SELECT COUNT(*) FROM coach_cache")
    suspend fun countAll(): Int

    @Query("DELETE FROM coach_cache")
    suspend fun clearAll()
}

@Dao
interface SkinDao {
    @Query("SELECT * FROM skins ORDER BY isActive DESC, source ASC, installedAt DESC")
    fun observeAll(): Flow<List<SkinEntity>>

    @Query("SELECT * FROM skins WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<SkinEntity?>

    @Query("SELECT * FROM skins WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SkinEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(skin: SkinEntity)

    @Query("UPDATE skins SET isActive = 0 WHERE isActive = 1")
    suspend fun deactivateAll()

    @Query("UPDATE skins SET isActive = 1 WHERE id = :skinId")
    suspend fun markActive(skinId: String)

    @Query("DELETE FROM skins WHERE id = :skinId AND source = 'USER_IMPORT'")
    suspend fun deleteUserSkin(skinId: String): Int
}

@Dao
interface UserStatsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserStatsDailyEntity)

    @Query(
        """
        DELETE FROM user_stats_daily
        WHERE statDate = :statDate AND source = :source AND playerColor = :playerColor
        """
    )
    suspend fun deleteBucket(statDate: String, source: GameSource, playerColor: PlayerColor)

    @Query(
        """
        SELECT * FROM user_stats_daily
        WHERE statDate BETWEEN :fromDate AND :toDate
          AND (:source IS NULL OR source = :source)
          AND (:playerColor IS NULL OR playerColor = :playerColor)
        ORDER BY statDate ASC
        """
    )
    fun observeRange(
        fromDate: String,
        toDate: String,
        source: GameSource?,
        playerColor: PlayerColor?
    ): Flow<List<UserStatsDailyEntity>>

    @Query(
        """
        SELECT * FROM user_stats_daily
        WHERE statDate BETWEEN :fromDate AND :toDate
          AND (:source IS NULL OR source = :source)
          AND (:playerColor IS NULL OR playerColor = :playerColor)
        ORDER BY statDate ASC
        """
    )
    suspend fun getRange(
        fromDate: String,
        toDate: String,
        source: GameSource?,
        playerColor: PlayerColor?
    ): List<UserStatsDailyEntity>

    @Query("DELETE FROM user_stats_daily")
    suspend fun clearAll()
}
