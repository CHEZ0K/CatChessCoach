package ru.chezok.catchess.di

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.chezok.catchess.core.ai.CoachCacheEntry
import ru.chezok.catchess.core.ai.CoachCacheKey
import ru.chezok.catchess.core.ai.CoachCacheRepository
import ru.chezok.catchess.core.ai.CoachReply
import ru.chezok.catchess.core.ai.CoachToneMood
import ru.chezok.catchess.core.ai.ReplySource
import ru.chezok.catchess.core.ai.ValidationSeverity
import ru.chezok.catchess.core.analysis.EngineAnalysisPort
import ru.chezok.catchess.core.analysis.EngineEvaluationSnapshot
import ru.chezok.catchess.core.analysis.OpeningBookPort
import ru.chezok.catchess.core.analysis.OpeningMatch
import ru.chezok.catchess.core.analysis.PvLine
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.TablebaseOutcome
import ru.chezok.catchess.core.analytics.WdlStats as AnalyticsWdlStats
import ru.chezok.catchess.core.chess.Color
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.data.db.CoachCacheDao
import ru.chezok.catchess.core.data.db.CoachCacheEntity
import ru.chezok.catchess.core.data.repository.CoachCacheSource
import ru.chezok.catchess.core.engine.ChessEngine
import ru.chezok.catchess.core.engine.EcoLocale
import ru.chezok.catchess.core.engine.EcoOpeningDetector
import ru.chezok.catchess.core.engine.EnginePosition
import ru.chezok.catchess.core.engine.EngineState
import ru.chezok.catchess.core.engine.GoParams
import ru.chezok.catchess.core.engine.UciScore

/**
 * Bridges `:core:engine` ChessEngine into `:core:analysis` EngineAnalysisPort,
 * converting UCI SIDE_TO_MOVE scores into WHITE_POV ScoreValue.
 */
class EngineAnalysisAdapter(
    private val chessEngine: ChessEngine,
) : EngineAnalysisPort {

    override suspend fun evaluate(
        fen: String,
        movesFromStart: List<String>,
        depth: Int,
        moveTimeMs: Long,
        multiPv: Int,
        keepHash: Boolean,
    ): EngineEvaluationSnapshot {
        if (chessEngine.state.value != EngineState.READY) {
            chessEngine.start().getOrThrow()
        }
        val pos = if (movesFromStart.isEmpty()) {
            EnginePosition(fen = fen)
        } else {
            EnginePosition(fen = FenCodec.STARTPOS_FEN, moves = movesFromStart)
        }
        val params = GoParams(
            depth = depth.takeIf { it > 0 },
            moveTimeMs = moveTimeMs.takeIf { it > 0L },
        )
        chessEngine.applyOptions(mapOf("MultiPV" to multiPv.coerceAtLeast(1).toString()))
        val sideToMove = FenCodec.decodeOrNull(fen)?.sideToMove ?: Color.WHITE
        val result = chessEngine.analyzeOnce(pos, params).getOrThrow()
        val pvLines = result.linesByMultiPv.values.sortedBy { it.multiPv }.map { info ->
            val moverScore = info.score.toAnalyticsScore()
            val whiteScore = if (sideToMove == Color.WHITE) moverScore else moverScore.negate()
            PvLine(
                rank = info.multiPv,
                scoreWhite = whiteScore,
                wdlMover = info.wdl?.let { AnalyticsWdlStats(it.winPermille, it.drawPermille, it.lossPermille) },
                movesUci = info.pv,
                depth = info.depth ?: 0,
                nodes = info.nodes ?: 0L,
                tbHits = info.tbHits ?: 0L,
            )
        }
        return EngineEvaluationSnapshot(
            normalizedFenKey = FenCodec.normalizeKey(fen),
            depth = pvLines.maxOfOrNull { it.depth } ?: depth,
            multiPv = multiPv,
            lines = pvLines,
            tbHits = pvLines.maxOfOrNull { it.tbHits } ?: 0L,
            nodes = pvLines.maxOfOrNull { it.nodes } ?: 0L,
        )
    }

    override suspend fun stopCurrent() {
        chessEngine.stop()
    }

    private fun UciScore?.toAnalyticsScore(): ScoreValue = when (this) {
        is UciScore.Cp -> ScoreValue.fromCp(value)
        is UciScore.Mate -> ScoreValue.fromMate(moves)
        is UciScore.Tablebase -> {
            val outcome = if (isWin) TablebaseOutcome.TB_WIN else TablebaseOutcome.TB_LOSS
            ScoreValue.fromTablebase(outcome)
        }
        null -> ScoreValue.fromCp(0)
    }
}

/**
 * Bridges `:core:engine` EcoOpeningDetector into `:core:analysis` OpeningBookPort.
 */
class EcoOpeningBookAdapter(
    private val ecoOpeningDetector: EcoOpeningDetector,
) : OpeningBookPort {
    override fun isBookPosition(fen: String, uciMovesSoFar: List<String>): OpeningMatch? {
        val match = ecoOpeningDetector.detectLongestMatchByFen(listOf(fen)) ?: return null
        return OpeningMatch(
            ecoCode = match.entry.ecoCode,
            name = match.entry.localizedTitle(EcoLocale.RU),
            matchedPly = match.matchedPly,
        )
    }
}

/**
 * Bridges `:core:data` CoachCacheDao directly to `:core:ai` CoachCacheRepository,
 * enforcing the invariant that OFFLINE_TEMPLATE never overwrites LLM responses.
 */
class AiRoomCoachCacheRepository(
    private val dao: CoachCacheDao,
) : CoachCacheRepository {

    override suspend fun get(key: CoachCacheKey): CoachCacheEntry? = withContext(Dispatchers.IO) {
        val entity = dao.get(storageKey(key)) ?: return@withContext null
        entity.toAiEntry(key)
    }

    override suspend fun upsertPreservingLlm(entry: CoachCacheEntry) = withContext(Dispatchers.IO) {
        val src = if (entry.source == ReplySource.LLM) {
            CoachCacheSource.LLM
        } else {
            CoachCacheSource.OFFLINE_TEMPLATE
        }
        val entity = CoachCacheEntity(
            cacheKey = storageKey(entry.key),
            positionHash = entry.key.normalizedPositionHash.take(16).toULongOrNull(16)?.toLong() ?: 0L,
            moveUci = entry.key.moveUci,
            classification = entry.key.classification,
            coachProfileId = entry.key.coachProfileId,
            promptVersion = entry.key.promptVersion,
            locale = entry.key.locale,
            headline = entry.reply.headline,
            explanation = entry.reply.explanation,
            keyTakeaway = entry.reply.keyTakeaway,
            toneMood = entry.reply.toneMood.name,
            source = src,
            modelId = entry.providerModel,
            createdAt = entry.createdAt,
            lastAccessedAt = entry.lastAccessedAt,
        )
        dao.upsertWithPriority(entity)
        Unit
    }

    override suspend fun touchLastAccessed(key: CoachCacheKey, accessedAt: Long) =
        withContext(Dispatchers.IO) {
            dao.touchIfStale(storageKey(key), nowMs = accessedAt, staleBeforeMs = accessedAt - 60_000L)
            Unit
        }

    override suspend fun deleteExpired(nowMs: Long): Int = withContext(Dispatchers.IO) {
        dao.deleteExpiredLlm(nowMs - 90L * 86_400_000L)
    }

    override suspend fun evictOldestIfNeeded(maxEntries: Int): Int = withContext(Dispatchers.IO) {
        val total = dao.countAll()
        if (total > maxEntries) dao.evictOldest(total - maxEntries) else 0
    }

    override suspend fun countAll(): Int = withContext(Dispatchers.IO) { dao.countAll() }

    override suspend fun countLlm(): Int = withContext(Dispatchers.IO) { dao.countLlm() }

    override suspend fun clearOfflineTemplates(): Int = withContext(Dispatchers.IO) {
        dao.deleteOfflineTemplates()
    }

    override suspend fun clearByProfile(profileId: String): Int = withContext(Dispatchers.IO) {
        dao.clearForProfile(profileId)
    }

    override suspend fun clearAll(): Int = withContext(Dispatchers.IO) {
        val count = dao.countAll()
        dao.clearAll()
        count
    }

    private fun storageKey(key: CoachCacheKey): String = listOf(
        key.normalizedPositionHash,
        key.moveUci.trim().lowercase(),
        key.classification.name,
        key.coachProfileId,
        key.promptVersion.toString(),
        key.locale.trim().lowercase(),
    ).joinToString("|")

    private fun CoachCacheEntity.toAiEntry(key: CoachCacheKey): CoachCacheEntry {
        val mood = CoachToneMood.entries.firstOrNull { it.name == toneMood } ?: CoachToneMood.IDLE
        val src = if (source == CoachCacheSource.LLM) ReplySource.LLM else ReplySource.OFFLINE_TEMPLATE
        return CoachCacheEntry(
            key = key,
            reply = CoachReply(
                headline = headline,
                explanation = explanation,
                keyTakeaway = keyTakeaway,
                suggestedFocus = "",
                toneMood = mood,
            ),
            source = src,
            validationSeverity = ValidationSeverity.ACCEPTED,
            providerModel = modelId,
            createdAt = createdAt,
            lastAccessedAt = lastAccessedAt,
            expiresAt = createdAt + if (src == ReplySource.LLM) 90L * 86_400_000L else 7L * 86_400_000L,
        )
    }
}
