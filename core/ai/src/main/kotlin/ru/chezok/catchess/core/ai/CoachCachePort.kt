package ru.chezok.catchess.core.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.chess.FenCodec
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class CoachCacheKey(
    val normalizedPositionHash: String,
    val moveUci: String,
    val classification: MoveClassification,
    val coachProfileId: String,
    val promptVersion: Int,
    val locale: String
)

data class CoachCacheEntry(
    val key: CoachCacheKey,
    val reply: CoachReply,
    val source: ReplySource,
    val validationSeverity: ValidationSeverity,
    val providerModel: String?,
    val createdAt: Long,
    val lastAccessedAt: Long,
    val expiresAt: Long
)

data class CacheStats(
    val totalEntries: Int,
    val llmEntries: Int,
    val offlineEntries: Int,
    val hitCount: Long,
    val missCount: Long,
    val l1HitCount: Long,
    val llmUpgradeCount: Long,
    val evictedCount: Long,
    val validationFallbackCount: Long
) {
    val hitRate: Double
        get() = if (hitCount + missCount == 0L) 0.0 else hitCount.toDouble() / (hitCount + missCount)
}

/**
 * Port implemented in `:core:data` on top of Room SQLite (`coach_reply_cache`).
 * Must enforce: an OFFLINE_TEMPLATE entry must NEVER overwrite an existing LLM entry.
 */
interface CoachCacheRepository {
    suspend fun get(key: CoachCacheKey): CoachCacheEntry?
    suspend fun upsertPreservingLlm(entry: CoachCacheEntry)
    suspend fun touchLastAccessed(key: CoachCacheKey, accessedAt: Long)
    suspend fun deleteExpired(nowMs: Long): Int
    suspend fun evictOldestIfNeeded(maxEntries: Int): Int
    suspend fun countAll(): Int
    suspend fun countLlm(): Int
    suspend fun clearOfflineTemplates(): Int
    suspend fun clearByProfile(profileId: String): Int
    suspend fun clearAll(): Int
}

/**
 * Computes canonical position hashes independent of halfmoveClock and fullmoveNumber,
 * enabling cache hits across transpositions and repeated openings.
 */
object NormalizedPositionHasher {
    fun hashFen(fen: String): String {
        val canonical = FenCodec.decodeOrNull(fen)?.let(FenCodec::normalizeKey)
            ?: fallbackNormalize(fen)
        return sha256PrefixHex(canonical, byteCount = 16)
    }

    private fun fallbackNormalize(fen: String): String {
        val parts = fen.trim().split(Regex("\\s+"))
        return if (parts.size >= 4) parts.take(4).joinToString(" ") else fen.trim()
    }

    private fun sha256PrefixHex(value: String, byteCount: Int): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val len = byteCount.coerceAtMost(digest.size)
        val hex = CharArray(len * 2)
        val digits = "0123456789abcdef"
        for (i in 0 until len) {
            val v = digest[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }
}

/**
 * Thread-safe in-memory implementation of [CoachCacheRepository] honoring TTL, LRU,
 * and the strict invariant that OFFLINE_TEMPLATE never overwrites LLM.
 */
class InMemoryCoachCacheRepository : CoachCacheRepository {
    private val store = ConcurrentHashMap<CoachCacheKey, CoachCacheEntry>()

    override suspend fun get(key: CoachCacheKey): CoachCacheEntry? = store[key]

    override suspend fun upsertPreservingLlm(entry: CoachCacheEntry) {
        store.compute(entry.key) { _, existing ->
            if (existing != null && existing.source == ReplySource.LLM && entry.source == ReplySource.OFFLINE_TEMPLATE) {
                existing
            } else {
                entry
            }
        }
    }

    override suspend fun touchLastAccessed(key: CoachCacheKey, accessedAt: Long) {
        store.computeIfPresent(key) { _, existing ->
            existing.copy(lastAccessedAt = accessedAt)
        }
    }

    override suspend fun deleteExpired(nowMs: Long): Int {
        var removed = 0
        val it = store.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.value.expiresAt < nowMs) {
                it.remove()
                removed++
            }
        }
        return removed
    }

    override suspend fun evictOldestIfNeeded(maxEntries: Int): Int {
        val total = store.size
        if (total <= maxEntries) return 0
        val target = (maxEntries * 9) / 10
        val toRemove = (total - target).coerceAtLeast(0)
        val victims = store.entries
            .sortedWith(
                compareBy<Map.Entry<CoachCacheKey, CoachCacheEntry>>(
                    { if (it.value.source == ReplySource.OFFLINE_TEMPLATE) 0 else 1 },
                    { it.value.lastAccessedAt }
                )
            )
            .take(toRemove)
        var removed = 0
        for (victim in victims) {
            if (store.remove(victim.key, victim.value)) removed++
        }
        return removed
    }

    override suspend fun countAll(): Int = store.size

    override suspend fun countLlm(): Int = store.values.count { it.source == ReplySource.LLM }

    override suspend fun clearOfflineTemplates(): Int {
        var removed = 0
        val it = store.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.source == ReplySource.OFFLINE_TEMPLATE) {
                it.remove()
                removed++
            }
        }
        return removed
    }

    override suspend fun clearByProfile(profileId: String): Int {
        var removed = 0
        val it = store.entries.iterator()
        while (it.hasNext()) {
            if (it.next().key.coachProfileId == profileId) {
                it.remove()
                removed++
            }
        }
        return removed
    }

    override suspend fun clearAll(): Int {
        val size = store.size
        store.clear()
        return size
    }
}

/**
 * Main AI Coach entry point combining:
 * - L1 in-memory LRU cache (128 entries)
 * - L2 Room cache via [CoachCacheRepository]
 * - [GeminiFallbackOrchestrator] (Flash -> Flash-Lite -> Key 2 / OpenAI -> OfflineTemplateCoach)
 * - Critical-move prefetch queue with rate-limit throttling & structured cancellation.
 */
class CoachService(
    private val orchestrator: GeminiFallbackOrchestrator,
    private val cacheRepository: CoachCacheRepository = InMemoryCoachCacheRepository(),
    private val l1MaxEntries: Int = DEFAULT_L1_CAPACITY,
    private val l2MaxEntries: Int = DEFAULT_L2_CAPACITY,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val delayFn: suspend (Long) -> Unit = { delay(it) }
) {
    private val l1Lock = Any()
    private val l1Cache = object : LinkedHashMap<CoachCacheKey, CoachCacheEntry>(l1MaxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CoachCacheKey, CoachCacheEntry>?): Boolean =
            size > l1MaxEntries
    }

    private val hitCount = AtomicLong(0L)
    private val missCount = AtomicLong(0L)
    private val l1HitCount = AtomicLong(0L)
    private val llmUpgradeCount = AtomicLong(0L)
    private val evictedCount = AtomicLong(0L)
    private val writesSinceMaintenance = AtomicLong(0L)

    val healthState: StateFlow<CoachHealthState>
        get() = orchestrator.healthState

    suspend fun explainMove(
        context: CoachContext,
        profile: CoachProfile = BuiltInCoachProfiles.CatChessCoach,
        locale: String = "ru",
        forceRefresh: Boolean = false,
        isPrefetch: Boolean = false
    ): CoachRequestResult {
        val startMs = clockMs()
        val positionHash = NormalizedPositionHasher.hashFen(context.fen)
        val cacheKey = buildCacheKey(context, profile, positionHash, locale)

        val cachedEntry = synchronized(l1Lock) { l1Cache[cacheKey] }
            ?: cacheRepository.get(cacheKey)
        val existingEntry: CoachCacheEntry? = cachedEntry?.takeIf { it.expiresAt >= startMs }

        if (!forceRefresh && existingEntry != null) {
            val fromL1 = synchronized(l1Lock) { l1Cache[cacheKey] === existingEntry }
            if (!fromL1) {
                putL1(existingEntry)
                cacheRepository.touchLastAccessed(cacheKey, startMs)
            }
            if (existingEntry.source == ReplySource.LLM || isCircuitOpen(startMs)) {
                if (fromL1) l1HitCount.incrementAndGet()
                hitCount.incrementAndGet()
                return CoachRequestResult(
                    reply = existingEntry.reply,
                    source = existingEntry.source,
                    validationSeverity = existingEntry.validationSeverity,
                    providerModel = existingEntry.providerModel,
                    fromCache = true,
                    latencyMs = (clockMs() - startMs).coerceAtLeast(0L),
                    isOfflineCircuitOpen = isCircuitOpen(startMs)
                )
            }
        }

        missCount.incrementAndGet()

        val fresh = orchestrator.explain(
            context = context,
            profile = profile,
            normalizedPositionHash = positionHash,
            locale = locale,
            isPrefetch = isPrefetch
        )

        val now = clockMs()
        // Never overwrite an existing valid LLM entry with an OFFLINE_TEMPLATE result.
        val preserveExistingLlm = existingEntry?.source == ReplySource.LLM &&
            fresh.source == ReplySource.OFFLINE_TEMPLATE

        if (preserveExistingLlm && existingEntry != null) {
            return CoachRequestResult(
                reply = existingEntry.reply,
                source = ReplySource.LLM,
                validationSeverity = existingEntry.validationSeverity,
                providerModel = existingEntry.providerModel,
                fromCache = true,
                latencyMs = (now - startMs).coerceAtLeast(0L),
                isOfflineCircuitOpen = fresh.isOfflineCircuitOpen,
                issues = fresh.issues
            )
        }

        val ttlMs = if (fresh.source == ReplySource.LLM) LLM_TTL_MS else OFFLINE_TTL_MS
        val newEntry = CoachCacheEntry(
            key = cacheKey,
            reply = fresh.reply,
            source = fresh.source,
            validationSeverity = fresh.validationSeverity,
            providerModel = fresh.providerModel,
            createdAt = now,
            lastAccessedAt = now,
            expiresAt = now + ttlMs
        )

        if (existingEntry?.source == ReplySource.OFFLINE_TEMPLATE && fresh.source == ReplySource.LLM) {
            llmUpgradeCount.incrementAndGet()
        }

        cacheRepository.upsertPreservingLlm(newEntry)
        val shouldPutL1 = synchronized(l1Lock) {
            val prev = l1Cache[cacheKey]
            !(prev != null && prev.source == ReplySource.LLM && newEntry.source == ReplySource.OFFLINE_TEMPLATE)
        }
        if (shouldPutL1) {
            putL1(newEntry)
        }

        if (writesSinceMaintenance.incrementAndGet() % MAINTENANCE_INTERVAL == 0L) {
            val expired = cacheRepository.deleteExpired(now)
            val evicted = cacheRepository.evictOldestIfNeeded(l2MaxEntries)
            evictedCount.addAndGet((expired + evicted).toLong())
        }

        return fresh
    }

    /**
     * Sequentially prefetches explanations for critical moves after Game Review.
     * Respects priority order, budget cap, existing LLM cache hits, rate-limit interval,
     * circuit breaker state, and coroutine cancellation.
     */
    fun prefetchCriticalMoves(
        scope: CoroutineScope,
        items: List<PrefetchMoveItem>,
        profile: CoachProfile = BuiltInCoachProfiles.CatChessCoach,
        locale: String = "ru",
        maxItems: Int = DEFAULT_PREFETCH_BUDGET,
        minIntervalMs: Long = DEFAULT_PREFETCH_INTERVAL_MS
    ): Job = scope.launch {
        val candidates = items
            .filter { it.context.classification in PREFETCH_ELIGIBLE_CLASSIFICATIONS }
            .sortedBy { it.priorityRank }
            .take(maxItems.coerceIn(0, 20))

        var requestedCount = 0
        for (item in candidates) {
            currentCoroutineContext().ensureActive()
            if (isCircuitOpen(clockMs())) break

            val hash = NormalizedPositionHasher.hashFen(item.context.fen)
            val key = buildCacheKey(item.context, profile, hash, locale)
            val cached = synchronized(l1Lock) { l1Cache[key] } ?: cacheRepository.get(key)
            if (cached != null && cached.source == ReplySource.LLM && cached.expiresAt >= clockMs()) {
                continue
            }

            if (requestedCount > 0 && minIntervalMs > 0L) {
                delayFn(minIntervalMs)
            }
            currentCoroutineContext().ensureActive()

            explainMove(
                context = item.context,
                profile = profile,
                locale = locale,
                forceRefresh = false,
                isPrefetch = true
            )
            requestedCount++

            if (isCircuitOpen(clockMs())) break
        }
    }

    suspend fun getCacheStats(): CacheStats {
        val total = cacheRepository.countAll()
        val llm = cacheRepository.countLlm()
        return CacheStats(
            totalEntries = total,
            llmEntries = llm,
            offlineEntries = (total - llm).coerceAtLeast(0),
            hitCount = hitCount.get(),
            missCount = missCount.get(),
            l1HitCount = l1HitCount.get(),
            llmUpgradeCount = llmUpgradeCount.get(),
            evictedCount = evictedCount.get(),
            validationFallbackCount = orchestrator.validationFallbackCount
        )
    }

    suspend fun clearOfflineTemplates(): Int {
        synchronized(l1Lock) {
            val it = l1Cache.entries.iterator()
            while (it.hasNext()) {
                if (it.next().value.source == ReplySource.OFFLINE_TEMPLATE) it.remove()
            }
        }
        return cacheRepository.clearOfflineTemplates()
    }

    suspend fun clearByProfile(profileId: String): Int {
        synchronized(l1Lock) {
            val it = l1Cache.entries.iterator()
            while (it.hasNext()) {
                if (it.next().key.coachProfileId == profileId) it.remove()
            }
        }
        return cacheRepository.clearByProfile(profileId)
    }

    suspend fun clearAllCache(): Int {
        synchronized(l1Lock) { l1Cache.clear() }
        return cacheRepository.clearAll()
    }

    private fun buildCacheKey(
        context: CoachContext,
        profile: CoachProfile,
        positionHash: String,
        locale: String
    ): CoachCacheKey = CoachCacheKey(
        normalizedPositionHash = positionHash,
        moveUci = context.playedMoveUci.lowercase(),
        classification = context.classification,
        coachProfileId = profile.id,
        promptVersion = profile.promptVersion,
        locale = locale
    )

    private fun putL1(entry: CoachCacheEntry) {
        synchronized(l1Lock) {
            l1Cache[entry.key] = entry
        }
    }

    private fun isCircuitOpen(nowMs: Long): Boolean =
        orchestrator.circuitBreaker.currentState(nowMs) == CircuitState.OPEN

    companion object {
        const val DEFAULT_L1_CAPACITY = 128
        const val DEFAULT_L2_CAPACITY = 5_000
        const val DEFAULT_PREFETCH_BUDGET = 10
        const val DEFAULT_PREFETCH_INTERVAL_MS = 1_500L
        const val MAINTENANCE_INTERVAL = 50L
        const val LLM_TTL_MS = 90L * 24L * 60L * 60L * 1_000L
        const val OFFLINE_TTL_MS = 7L * 24L * 60L * 60L * 1_000L

        private val PREFETCH_ELIGIBLE_CLASSIFICATIONS = setOf(
            MoveClassification.BLUNDER,
            MoveClassification.MISS,
            MoveClassification.MISTAKE,
            MoveClassification.BRILLIANT,
            MoveClassification.GREAT,
            MoveClassification.INACCURACY
        )
    }
}
