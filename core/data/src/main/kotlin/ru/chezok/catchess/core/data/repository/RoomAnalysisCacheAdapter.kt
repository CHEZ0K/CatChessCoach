package ru.chezok.catchess.core.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import ru.chezok.catchess.core.analysis.AnalysisCacheKey
import ru.chezok.catchess.core.analysis.AnalysisCacheRepository
import ru.chezok.catchess.core.analysis.EngineEvaluationSnapshot
import ru.chezok.catchess.core.analysis.PvLine
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.TablebaseOutcome
import ru.chezok.catchess.core.analytics.WdlStats
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.data.db.PositionEvalCacheDao
import ru.chezok.catchess.core.data.db.PositionEvalCacheEntity

/**
 * Room-backed persistent evaluation cache implementing [AnalysisCacheRepository] from :core:analysis.
 *
 * Key invariants:
 * - Cache key embeds Zobrist hex, canonical 4-field FEN, 50-move bucket, and engineVersion
 *   to avoid cross-engine contamination, hash collisions, and 50-move boundary bugs.
 * - Writes never replace a deeper evaluation (or equal-depth evaluation with higher MultiPV).
 * - LRU eviction trims oldest entries to 80% of [maxRows].
 */
class RoomAnalysisCacheAdapter(
    private val dao: PositionEvalCacheDao,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : AnalysisCacheRepository {

    private val json = Json { ignoreUnknownKeys = true }
    private val pvListSerializer = ListSerializer(CachedPvLineDto.serializer())

    override suspend fun get(key: AnalysisCacheKey): EngineEvaluationSnapshot? =
        withContext(Dispatchers.IO) {
            val storageKey = buildStorageKey(key.normalizedFenKey, key.fiftyMoveBucket, key.engineVersion)
            val entity = dao.get(storageKey) ?: return@withContext null
            if (entity.depth < key.depth || entity.multiPv < key.multiPv) {
                return@withContext null
            }

            val now = clockMs()
            if (entity.lastAccessedAt < now - TOUCH_INTERVAL_MS) {
                dao.touchIfStale(storageKey, nowMs = now, staleBeforeMs = now - TOUCH_INTERVAL_MS)
            }

            decodeSnapshot(entity)
        }

    override suspend fun put(key: AnalysisCacheKey, eval: EngineEvaluationSnapshot) {
        withContext(Dispatchers.IO) {
            val now = clockMs()
            val zobrist = computeZobristForNormalizedFen(eval.normalizedFenKey)
            val storageKey = buildStorageKey(
                eval.normalizedFenKey,
                key.fiftyMoveBucket,
                key.engineVersion,
                zobrist
            )
            val best = eval.bestLine
            val bestScore = best?.scoreWhite ?: ScoreValue.fromCp(0)
            val whiteToMove = isWhiteToMove(eval.normalizedFenKey)
            val wdlWhite = best?.wdlMover?.let { if (whiteToMove) it else it.negate() }

            val pvsDto = eval.lines.map { line ->
                CachedPvLineDto(
                    rank = line.rank,
                    scoreType = line.scoreWhite.type,
                    scoreValue = encodeScoreValue(line.scoreWhite),
                    tbOutcome = line.scoreWhite.tbOutcome,
                    dtz = line.scoreWhite.dtz,
                    wdlMoverW = line.wdlMover?.win,
                    wdlMoverD = line.wdlMover?.draw,
                    wdlMoverL = line.wdlMover?.loss,
                    movesUci = line.movesUci,
                    depth = line.depth,
                    nodes = line.nodes,
                    tbHits = line.tbHits
                )
            }

            val entity = PositionEvalCacheEntity(
                cacheKey = storageKey,
                zobristHash = zobrist,
                normalizedFen = eval.normalizedFenKey,
                engineVersion = key.engineVersion,
                depth = eval.depth,
                multiPv = eval.multiPv,
                scoreType = bestScore.type,
                scoreValue = encodeScoreValue(bestScore),
                wdlW = wdlWhite?.win,
                wdlD = wdlWhite?.draw,
                wdlL = wdlWhite?.loss,
                bestMoveUci = eval.bestMoveUci,
                pvsJson = json.encodeToString(pvListSerializer, pvsDto),
                tbHits = eval.tbHits,
                nodes = eval.nodes,
                createdAt = now,
                lastAccessedAt = now
            )

            dao.putIfBetter(entity)
        }
    }

    suspend fun prune(maxRows: Int = DEFAULT_MAX_ROWS): Int = withContext(Dispatchers.IO) {
        val count = dao.countAll()
        if (count <= maxRows) return@withContext 0
        val target = (maxRows * EVICTION_TARGET_RATIO).toInt().coerceAtLeast(0)
        val toEvict = (count - target).coerceAtLeast(0)
        if (toEvict == 0) 0 else dao.evictOldest(toEvict)
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        dao.clearAll()
    }

    private fun decodeSnapshot(entity: PositionEvalCacheEntity): EngineEvaluationSnapshot? {
        val dtos = runCatching {
            json.decodeFromString(pvListSerializer, entity.pvsJson)
        }.getOrNull() ?: return null

        val lines = dtos.map { dto ->
            val score = decodeScoreValue(dto.scoreType, dto.scoreValue, dto.tbOutcome, dto.dtz)
            val wdl = if (dto.wdlMoverW != null && dto.wdlMoverD != null && dto.wdlMoverL != null) {
                runCatching { WdlStats(dto.wdlMoverW, dto.wdlMoverD, dto.wdlMoverL) }.getOrNull()
            } else {
                null
            }
            PvLine(
                rank = dto.rank,
                scoreWhite = score,
                wdlMover = wdl,
                movesUci = dto.movesUci,
                depth = dto.depth,
                nodes = dto.nodes,
                tbHits = dto.tbHits
            )
        }

        return EngineEvaluationSnapshot(
            normalizedFenKey = entity.normalizedFen,
            depth = entity.depth,
            multiPv = entity.multiPv,
            lines = lines,
            tbHits = entity.tbHits,
            nodes = entity.nodes
        )
    }

    companion object {
        const val DEFAULT_MAX_ROWS = 100_000
        private const val EVICTION_TARGET_RATIO = 0.80
        private const val TOUCH_INTERVAL_MS = 24L * 60L * 60L * 1000L

        fun buildStorageKey(
            normalizedFenKey: String,
            fiftyMoveBucket: Byte,
            engineVersion: String,
            zobristHash: Long = computeZobristForNormalizedFen(normalizedFenKey)
        ): String {
            val zobristHex = zobristHash.toULong().toString(16).padStart(16, '0')
            return "$zobristHex|$normalizedFenKey|b$fiftyMoveBucket|$engineVersion"
        }

        fun computeZobristForNormalizedFen(normalizedFenKey: String): Long {
            val trimmed = normalizedFenKey.trim()
            val fullFen = if (trimmed.split(' ').size == 4) "$trimmed 0 1" else trimmed
            return FenCodec.decodeOrNull(fullFen)?.zobristHash ?: fnv1a64(trimmed)
        }

        private fun fnv1a64(text: String): Long {
            var hash = -3750763034362895579L // 0xcbf29ce484222325
            for (b in text.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (b.toLong() and 0xFFL)
                hash *= 1099511628211L // 0x100000001b3
            }
            return hash
        }

        private fun isWhiteToMove(normalizedFenKey: String): Boolean {
            val parts = normalizedFenKey.trim().split(' ')
            return parts.getOrNull(1) != "b"
        }

        private fun encodeScoreValue(score: ScoreValue): Int = when (score.type) {
            ScoreType.CP -> score.cp ?: 0
            ScoreType.MATE -> score.mate ?: 0
            ScoreType.TABLEBASE -> when (score.tbOutcome) {
                TablebaseOutcome.TB_WIN -> 20_000 - (score.dtz ?: 0).coerceIn(0, 999)
                TablebaseOutcome.CURSED_WIN -> 100
                TablebaseOutcome.DRAW -> 0
                TablebaseOutcome.BLESSED_LOSS -> -100
                TablebaseOutcome.TB_LOSS -> -20_000 + (score.dtz ?: 0).coerceIn(0, 999)
                null -> 0
            }
        }

        private fun decodeScoreValue(
            type: ScoreType,
            rawValue: Int,
            tbOutcome: TablebaseOutcome?,
            dtz: Int?
        ): ScoreValue = when (type) {
            ScoreType.CP -> ScoreValue.fromCp(rawValue)
            ScoreType.MATE -> ScoreValue.fromMate(rawValue)
            ScoreType.TABLEBASE -> ScoreValue.fromTablebase(
                outcome = tbOutcome ?: when {
                    rawValue >= 19_000 -> TablebaseOutcome.TB_WIN
                    rawValue <= -19_000 -> TablebaseOutcome.TB_LOSS
                    rawValue > 0 -> TablebaseOutcome.CURSED_WIN
                    rawValue < 0 -> TablebaseOutcome.BLESSED_LOSS
                    else -> TablebaseOutcome.DRAW
                },
                dtz = dtz
            )
        }
    }
}

@Serializable
private data class CachedPvLineDto(
    val rank: Int,
    val scoreType: ScoreType,
    val scoreValue: Int,
    val tbOutcome: TablebaseOutcome? = null,
    val dtz: Int? = null,
    val wdlMoverW: Int? = null,
    val wdlMoverD: Int? = null,
    val wdlMoverL: Int? = null,
    val movesUci: List<String>,
    val depth: Int,
    val nodes: Long,
    val tbHits: Long
)
