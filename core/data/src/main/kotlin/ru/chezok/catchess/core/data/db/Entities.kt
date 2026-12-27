package ru.chezok.catchess.core.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.chess.GamePhase
import ru.chezok.catchess.core.data.repository.CoachCacheSource
import ru.chezok.catchess.core.data.repository.CoachTone
import ru.chezok.catchess.core.data.repository.CoachVerbosity
import ru.chezok.catchess.core.data.repository.GameResult
import ru.chezok.catchess.core.data.repository.GameSource
import ru.chezok.catchess.core.data.repository.PlayerColor
import ru.chezok.catchess.core.data.repository.SkinSource

@Entity(
    tableName = "games",
    indices = [
        Index(value = ["gameUuid"], unique = true, name = "idx_games_uuid"),
        Index(value = ["dedupHash"], unique = true, name = "idx_games_dedup_hash"),
        Index(value = ["startedAt", "id"], name = "idx_games_started_id"),
        Index(value = ["source", "startedAt", "id"], name = "idx_games_source_started_id"),
        Index(value = ["isReviewed", "startedAt", "id"], name = "idx_games_reviewed_started_id"),
        Index(value = ["isFavorite", "startedAt", "id"], name = "idx_games_favorite_started_id"),
        Index(value = ["ecoCode", "startedAt"], name = "idx_games_eco_started"),
        Index(value = ["playerColor", "result", "startedAt"], name = "idx_games_color_result"),
        Index(value = ["isInterrupted", "updatedAt"], name = "idx_games_interrupted")
    ]
)
data class GameEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val gameUuid: String,
    val dedupHash: String?,
    val source: GameSource,
    val whiteName: String,
    val blackName: String,
    val whiteElo: Int?,
    val blackElo: Int?,
    val playerColor: PlayerColor,
    val result: GameResult,
    val termination: String?,
    val timeControl: String?,
    val ecoCode: String?,
    val openingName: String?,
    val startedAt: Long,
    val endedAt: Long?,
    val plyCount: Int,
    val isInterrupted: Boolean = false,
    val isReviewed: Boolean = false,
    val reviewEngineVersion: String? = null,
    val reviewDepth: Int? = null,
    val whiteAccuracy: Double? = null,
    val blackAccuracy: Double? = null,
    val whiteOpeningAcc: Double? = null,
    val whiteMiddlegameAcc: Double? = null,
    val whiteEndgameAcc: Double? = null,
    val blackOpeningAcc: Double? = null,
    val blackMiddlegameAcc: Double? = null,
    val blackEndgameAcc: Double? = null,
    val whiteEstElo: Int? = null,
    val blackEstElo: Int? = null,
    val isFavorite: Boolean = false,
    val tagsJson: String = "[]",
    val pgnFull: String = "",
    val initialFen: String,
    val notes: String = "",
    val updatedAt: Long
)

@Fts4(
    contentEntity = GameEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61
)
@Entity(tableName = "games_fts")
data class GameFtsEntity(
    val whiteName: String,
    val blackName: String,
    val ecoCode: String?,
    val openingName: String?,
    val notes: String,
    val tagsJson: String
)

@Entity(
    tableName = "game_moves",
    foreignKeys = [
        ForeignKey(
            entity = GameEntity::class,
            parentColumns = ["id"],
            childColumns = ["gameId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GameMoveEntity::class,
            parentColumns = ["id"],
            childColumns = ["parentMoveId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["gameId", "isMainLine", "ply"], name = "idx_game_moves_game_mainline_ply"),
        Index(value = ["parentMoveId", "branchOrder"], name = "idx_game_moves_parent_order"),
        Index(value = ["zobristHash"], name = "idx_game_moves_zobrist")
    ]
)
data class GameMoveEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val gameId: Long,
    val parentMoveId: Long?,
    val ply: Int,
    val isMainLine: Boolean,
    val branchOrder: Int = 0,
    val uci: String,
    val san: String,
    val fenAfter: String,
    val zobristHash: Long,
    val clockRemainingMs: Long?,
    val thinkTimeMs: Long?,
    val ecoCode: String?,
    val phase: GamePhase,
    val userComment: String? = null
)

@Entity(
    tableName = "move_analyses",
    foreignKeys = [
        ForeignKey(
            entity = GameMoveEntity::class,
            parentColumns = ["id"],
            childColumns = ["moveId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["moveId"], unique = true, name = "idx_move_analyses_move_id"),
        Index(value = ["classification"], name = "idx_move_analyses_classification")
    ]
)
data class MoveAnalysisEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val moveId: Long,
    val positionCacheKey: String?,
    val engineVersion: String,
    val scoreType: ScoreType,
    val scoreValue: Int,
    val wdlWin: Int?,
    val wdlDraw: Int?,
    val wdlLoss: Int?,
    val winPctBefore: Double,
    val winPctAfter: Double,
    val deltaWinPct: Double,
    val moveAccuracy: Double,
    val classification: MoveClassification,
    val bestMoveUci: String?,
    val bestMoveSan: String?,
    val pv1Json: String?,
    val pv2Json: String?,
    val pv3Json: String?,
    val threatUci: String?,
    val threatSan: String?,
    val seeValue: Int?,
    val isSacrifice: Boolean,
    val motifsJson: String = "[]",
    val depth: Int,
    val multiPv: Int,
    val nodes: Long,
    val analyzedAt: Long
)

@Entity(
    tableName = "position_eval_cache",
    indices = [
        Index(value = ["zobristHash", "engineVersion", "depth"], name = "idx_pos_cache_zobrist_engine"),
        Index(value = ["lastAccessedAt"], name = "idx_pos_cache_lru")
    ]
)
data class PositionEvalCacheEntity(
    @PrimaryKey val cacheKey: String,
    val zobristHash: Long,
    val normalizedFen: String,
    val engineVersion: String,
    val depth: Int,
    val multiPv: Int,
    val scoreType: ScoreType,
    val scoreValue: Int,
    val wdlW: Int?,
    val wdlD: Int?,
    val wdlL: Int?,
    val bestMoveUci: String?,
    val pvsJson: String,
    val tbHits: Long,
    val nodes: Long,
    val createdAt: Long,
    val lastAccessedAt: Long
)

@Entity(tableName = "coach_profiles")
data class CoachProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isBuiltIn: Boolean,
    val avatarKey: String?,
    val avatarUri: String?,
    val systemPrompt: String,
    val tone: CoachTone,
    val verbosity: CoachVerbosity,
    val maxChars: Int,
    val promptRevision: Int = 1,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "coach_cache",
    foreignKeys = [
        ForeignKey(
            entity = CoachProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["coachProfileId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["positionHash", "moveUci", "coachProfileId", "locale"], name = "idx_coach_cache_lookup"),
        Index(value = ["coachProfileId"], name = "idx_coach_cache_profile"),
        Index(value = ["lastAccessedAt"], name = "idx_coach_cache_lru")
    ]
)
data class CoachCacheEntity(
    @PrimaryKey val cacheKey: String,
    val positionHash: Long,
    val moveUci: String,
    val classification: MoveClassification,
    val coachProfileId: String,
    val promptVersion: Int,
    val locale: String,
    val headline: String,
    val explanation: String,
    val keyTakeaway: String,
    val toneMood: String,
    val source: CoachCacheSource,
    val modelId: String?,
    val createdAt: Long,
    val lastAccessedAt: Long
)

@Entity(tableName = "skins")
data class SkinEntity(
    @PrimaryKey val id: String,
    val name: String,
    val author: String,
    val source: SkinSource,
    val installPath: String,
    val hasPieces: Boolean,
    val hasBoard: Boolean,
    val hasSounds: Boolean,
    val schemaVersion: Int,
    val isActive: Boolean,
    val installedAt: Long
)

@Entity(
    tableName = "user_stats_daily",
    primaryKeys = ["statDate", "source", "playerColor"],
    indices = [
        Index(value = ["statDate"], name = "idx_stats_date")
    ]
)
data class UserStatsDailyEntity(
    val statDate: String,
    val source: GameSource,
    val playerColor: PlayerColor,
    val gamesPlayed: Int,
    val gamesReviewed: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int,
    val accuracySum: Double,
    val accuracyCount: Int,
    val openingAccSum: Double,
    val openingAccCount: Int,
    val middlegameAccSum: Double,
    val middlegameAccCount: Int,
    val endgameAccSum: Double,
    val endgameAccCount: Int,
    val estEloSum: Long,
    val estEloCount: Int,
    val totalMoves: Int,
    val brilliantCount: Int,
    val greatCount: Int,
    val bestCount: Int,
    val excellentCount: Int,
    val goodCount: Int,
    val bookCount: Int,
    val inaccuracyCount: Int,
    val mistakeCount: Int,
    val missCount: Int,
    val blunderCount: Int,
    val motifCountsJson: String,
    val updatedAt: Long
)
