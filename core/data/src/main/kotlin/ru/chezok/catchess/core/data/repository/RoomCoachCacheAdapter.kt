package ru.chezok.catchess.core.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.data.db.CoachCacheDao
import ru.chezok.catchess.core.data.db.CoachCacheEntity
import java.security.MessageDigest

/**
 * Deterministic key identifying a cached AI coach or offline template explanation.
 * Mirrors the :core:ai contract defined in docs/data/09_database_and_journal_spec.md.
 * Once :core:ai is added, it can delegate directly to [CoachCacheRepository].
 */
data class CoachCacheKey(
    val positionHash: Long,
    val moveUci: String,
    val classification: MoveClassification,
    val coachProfileId: String,
    val promptVersion: Int,
    val promptRevision: Int,
    val locale: String,
    val groundingDigest: String
) {
    fun toStorageKey(): String {
        val payload = listOf(
            positionHash.toULong().toString(16).padStart(16, '0'),
            moveUci.trim().lowercase(),
            classification.name,
            coachProfileId,
            promptVersion.toString(),
            promptRevision.toString(),
            locale.trim().lowercase(),
            groundingDigest
        ).joinToString("|")
        return sha256Hex(payload)
    }

    companion object {
        internal fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(HEX_CHARS[(b.toInt() ushr 4) and 0x0F])
                sb.append(HEX_CHARS[b.toInt() and 0x0F])
            }
            return sb.toString()
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}

/**
 * Pure adapter interface for coach explanation caching.
 */
interface CoachCacheRepository {
    suspend fun get(key: CoachCacheKey): CoachCacheEntity?
    suspend fun put(key: CoachCacheKey, entry: CoachCacheEntity): Boolean
    suspend fun getByStorageKey(cacheKey: String): CoachCacheEntity?
    suspend fun putRaw(entry: CoachCacheEntity): Boolean
    suspend fun prune(maxRows: Int = RoomCoachCacheAdapter.DEFAULT_MAX_ROWS, llmTtlDays: Int = 90): Int
    suspend fun clear(profileId: String? = null)
}

/**
 * Room-backed implementation of [CoachCacheRepository].
 * Enforces priority: an [CoachCacheSource.OFFLINE_TEMPLATE] entry can never overwrite
 * an existing [CoachCacheSource.LLM] response.
 */
class RoomCoachCacheAdapter(
    private val dao: CoachCacheDao,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) : CoachCacheRepository {

    override suspend fun get(key: CoachCacheKey): CoachCacheEntity? =
        getByStorageKey(key.toStorageKey())

    override suspend fun getByStorageKey(cacheKey: String): CoachCacheEntity? =
        withContext(Dispatchers.IO) {
            val entry = dao.get(cacheKey) ?: return@withContext null
            val now = clockMs()
            if (entry.lastAccessedAt < now - TOUCH_INTERVAL_MS) {
                dao.touchIfStale(cacheKey, nowMs = now, staleBeforeMs = now - TOUCH_INTERVAL_MS)
            }
            entry
        }

    override suspend fun put(key: CoachCacheKey, entry: CoachCacheEntity): Boolean =
        putRaw(entry.copy(cacheKey = key.toStorageKey()))

    override suspend fun putRaw(entry: CoachCacheEntity): Boolean =
        withContext(Dispatchers.IO) {
            dao.upsertWithPriority(entry.copy(lastAccessedAt = clockMs()))
        }

    override suspend fun prune(maxRows: Int, llmTtlDays: Int): Int =
        withContext(Dispatchers.IO) {
            val now = clockMs()
            val expiresBefore = now - llmTtlDays.toLong() * DAY_MS
            var removed = dao.deleteExpiredLlm(expiresBefore)

            val remaining = dao.countAll()
            if (remaining > maxRows) {
                val target = (maxRows * EVICTION_TARGET_RATIO).toInt().coerceAtLeast(0)
                val toEvict = (remaining - target).coerceAtLeast(0)
                if (toEvict > 0) {
                    removed += dao.evictOldest(toEvict)
                }
            }
            removed
        }

    override suspend fun clear(profileId: String?) {
        withContext(Dispatchers.IO) {
            if (profileId == null) {
                dao.clearAll()
            } else {
                dao.clearForProfile(profileId)
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_ROWS = 20_000
        private const val EVICTION_TARGET_RATIO = 0.80
        private const val DAY_MS = 24L * 60L * 60L * 1000L
        private const val TOUCH_INTERVAL_MS = DAY_MS
    }
}
