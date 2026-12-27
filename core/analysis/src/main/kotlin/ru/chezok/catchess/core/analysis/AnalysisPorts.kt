package ru.chezok.catchess.core.analysis

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Engine adapter port implemented by :core:engine.
 * Only one search is active at a time; callers must serialize invocations.
 */
interface EngineAnalysisPort {
    suspend fun evaluate(
        fen: String,
        movesFromStart: List<String>,
        depth: Int,
        moveTimeMs: Long,
        multiPv: Int,
        keepHash: Boolean
    ): EngineEvaluationSnapshot

    suspend fun stopCurrent()
}

/**
 * Persistent evaluation cache repository implemented by :core:data.
 */
interface AnalysisCacheRepository {
    suspend fun get(key: AnalysisCacheKey): EngineEvaluationSnapshot?
    suspend fun put(key: AnalysisCacheKey, eval: EngineEvaluationSnapshot)
}

/**
 * Opening book / ECO detector port implemented by :core:engine.
 */
interface OpeningBookPort {
    fun isBookPosition(fen: String, uciMovesSoFar: List<String>): OpeningMatch?
}

/**
 * Thread-safe in-memory LRU cache (L1) backed by a [LinkedHashMap] in access-order mode
 * and guarded by a coroutine [Mutex].
 */
class LruEvalMemoryCache(
    val maxEntries: Int = 2048
) {
    init {
        require(maxEntries >= 1) { "maxEntries must be >= 1" }
    }

    private val mutex = Mutex()
    private val map = object : LinkedHashMap<AnalysisCacheKey, EngineEvaluationSnapshot>(
        minOf(maxEntries, 64),
        0.75f,
        true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<AnalysisCacheKey, EngineEvaluationSnapshot>?
        ): Boolean = size > maxEntries
    }

    suspend fun get(key: AnalysisCacheKey): EngineEvaluationSnapshot? = mutex.withLock {
        map[key]
    }

    /**
     * Finds a cached snapshot matching [normalizedFenKey], [fiftyMoveBucket], and [engineVersion]
     * whose depth and multiPv dominate (are >=) the requested thresholds, preferring the highest
     * depth then highest multiPv. Also refreshes LRU recency of the matched entry.
     */
    suspend fun findDominating(
        normalizedFenKey: String,
        fiftyMoveBucket: Byte,
        engineVersion: String,
        minDepth: Int,
        minMultiPv: Int
    ): EngineEvaluationSnapshot? = mutex.withLock {
        var bestKey: AnalysisCacheKey? = null
        var bestEval: EngineEvaluationSnapshot? = null
        for ((key, value) in map) {
            if (key.normalizedFenKey == normalizedFenKey &&
                key.fiftyMoveBucket == fiftyMoveBucket &&
                key.engineVersion == engineVersion &&
                value.depth >= minDepth &&
                value.multiPv >= minMultiPv
            ) {
                val isBetter = bestEval == null ||
                    value.depth > bestEval.depth ||
                    (value.depth == bestEval.depth && value.multiPv > bestEval.multiPv)
                if (isBetter) {
                    bestKey = key
                    bestEval = value
                }
            }
        }
        if (bestKey != null) {
            // Touch in access-order LinkedHashMap to mark as most recently used.
            map[bestKey]
        }
        bestEval
    }

    suspend fun put(key: AnalysisCacheKey, eval: EngineEvaluationSnapshot) = mutex.withLock {
        map[key] = eval
    }

    suspend fun clear() = mutex.withLock {
        map.clear()
    }

    suspend fun size(): Int = mutex.withLock {
        map.size
    }
}
