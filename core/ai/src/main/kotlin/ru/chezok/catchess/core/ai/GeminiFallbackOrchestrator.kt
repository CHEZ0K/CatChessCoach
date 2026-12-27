package ru.chezok.catchess.core.ai

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

interface OfflineCircuitBreaker {
    fun currentState(nowMs: Long): CircuitState
    fun shouldAllowRequest(nowMs: Long): Boolean
    fun recordSuccess()
    fun recordNetworkFailure(nowMs: Long)
    fun remainingCooldownMs(nowMs: Long): Long
}

/**
 * Global offline circuit breaker:
 * - CLOSED -> OPEN for [initialCooldownMs] (default 20s) on network failure
 * - OPEN -> HALF_OPEN after cooldown expires (allows single probe)
 * - HALF_OPEN -> CLOSED on success, OPEN for [extendedCooldownMs] (default 30s) on failure
 */
class DefaultOfflineCircuitBreaker(
    private val initialCooldownMs: Long = 20_000L,
    private val extendedCooldownMs: Long = 30_000L
) : OfflineCircuitBreaker {
    private val lock = Any()
    private var state: CircuitState = CircuitState.CLOSED
    private var openUntilMs: Long = 0L
    private var probeInFlight: Boolean = false

    override fun currentState(nowMs: Long): CircuitState = synchronized(lock) {
        if (state == CircuitState.OPEN && nowMs >= openUntilMs) {
            state = CircuitState.HALF_OPEN
            probeInFlight = false
        }
        state
    }

    override fun shouldAllowRequest(nowMs: Long): Boolean = synchronized(lock) {
        when (currentState(nowMs)) {
            CircuitState.CLOSED -> true
            CircuitState.OPEN -> false
            CircuitState.HALF_OPEN -> {
                if (probeInFlight) {
                    false
                } else {
                    probeInFlight = true
                    true
                }
            }
        }
    }

    override fun recordSuccess() = synchronized(lock) {
        state = CircuitState.CLOSED
        openUntilMs = 0L
        probeInFlight = false
    }

    override fun recordNetworkFailure(nowMs: Long) = synchronized(lock) {
        val cooldown = if (state == CircuitState.HALF_OPEN) {
            extendedCooldownMs
        } else {
            initialCooldownMs
        }
        state = CircuitState.OPEN
        openUntilMs = nowMs + cooldown
        probeInFlight = false
    }

    override fun remainingCooldownMs(nowMs: Long): Long = synchronized(lock) {
        if (state != CircuitState.OPEN) 0L else (openUntilMs - nowMs).coerceAtLeast(0L)
    }
}

/**
 * Cascading fallback orchestrator:
 * 1. gemini-2.5-flash (key 1)
 * 2. gemini-2.5-flash-lite (key 1)
 * 3. gemini-2.5-flash (key 2) / custom OpenAI-compatible endpoint
 * 4. OfflineTemplateCoach (100% deterministic, never fails)
 */
class GeminiFallbackOrchestrator(
    private val providers: Map<ProviderType, LlmProvider>,
    private val apiKeyVault: ApiKeyVault,
    private val validator: CoachReplyValidator = CoachReplyValidator(),
    private val endpointsProvider: () -> List<LlmEndpointConfig> = { defaultCascadeEndpoints() },
    val circuitBreaker: OfflineCircuitBreaker = DefaultOfflineCircuitBreaker(),
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val jitterFn: () -> Double = { Random.nextDouble(0.8, 1.2) }
) {
    private val nodeCooldownUntil = ConcurrentHashMap<String, Long>()
    private val modelUnavailableUntil = ConcurrentHashMap<String, Long>()
    private val validationFallbackCounter = AtomicLong(0L)

    private val _healthState = MutableStateFlow(CoachHealthState.ONLINE_PRIMARY)
    val healthState: StateFlow<CoachHealthState> = _healthState.asStateFlow()

    val validationFallbackCount: Long
        get() = validationFallbackCounter.get()

    suspend fun explain(
        context: CoachContext,
        profile: CoachProfile,
        normalizedPositionHash: String = context.fen,
        locale: String = "ru",
        isPrefetch: Boolean = false
    ): CoachRequestResult {
        val startMs = clockMs()
        val now = startMs

        if (!circuitBreaker.shouldAllowRequest(now)) {
            _healthState.value = CoachHealthState.OFFLINE_CIRCUIT_OPEN
            return offlineResult(
                context = context,
                profile = profile,
                normalizedPositionHash = normalizedPositionHash,
                locale = locale,
                startMs = startMs,
                isOfflineCircuitOpen = true
            )
        }

        val endpoints = endpointsProvider()
        val payload = CoachPromptBuilder.buildPayload(context, profile, locale, isPrefetch)
        val legalMovesFromFen by lazy { CoachReplyValidator.extractLegalMovesFromFen(context.fen) }

        var anyConfiguredKey = false
        var attemptedAnyNode = false
        var degraded = false
        var lastIssues: List<ValidationIssue> = emptyList()

        for ((index, endpoint) in endpoints.withIndex()) {
            val currentNow = clockMs()
            val nodeKey = nodeKey(endpoint)
            val modelKey = modelKey(endpoint)

            // Skip model marked unavailable (404) for 24h
            val unavailableUntil = modelUnavailableUntil[modelKey] ?: 0L
            if (currentNow < unavailableUntil) {
                degraded = true
                continue
            }

            // Skip node currently in cooldown (429 / 5xx exhausted)
            val cooldownUntil = nodeCooldownUntil[nodeKey] ?: 0L
            if (currentNow < cooldownUntil) {
                degraded = true
                continue
            }

            val apiKey = if (endpoint.keySlotId != null) {
                val status = apiKeyVault.getStatus(endpoint.keySlotId)
                if (status == KeySlotStatus.INVALID) {
                    degraded = true
                    continue
                }
                val key = apiKeyVault.getKey(endpoint.keySlotId)
                if (endpoint.requiresApiKey && key.isNullOrBlank()) {
                    continue
                }
                anyConfiguredKey = true
                key
            } else {
                anyConfiguredKey = true
                null
            }

            val provider = providers[endpoint.providerType] ?: continue
            attemptedAnyNode = true

            val llmResult = executeWithServerRetry(provider, endpoint, apiKey, payload)
            when (llmResult) {
                is LlmResult.Success -> {
                    circuitBreaker.recordSuccess()
                    val validation = validator.validate(
                        rawJson = llmResult.response.text,
                        context = context,
                        profile = profile,
                        finishReason = llmResult.response.finishReason,
                        legalMovesFromFen = legalMovesFromFen
                    )
                    val sanitized = validation.sanitizedReply
                    if (validation.severity != ValidationSeverity.HARD_FALLBACK && sanitized != null) {
                        _healthState.value = if (index == 0 && !degraded) {
                            CoachHealthState.ONLINE_PRIMARY
                        } else {
                            CoachHealthState.ONLINE_DEGRADED
                        }
                        return CoachRequestResult(
                            reply = sanitized,
                            source = ReplySource.LLM,
                            validationSeverity = validation.severity,
                            providerModel = llmResult.response.modelVersion ?: endpoint.model,
                            fromCache = false,
                            latencyMs = (clockMs() - startMs).coerceAtLeast(0L),
                            isOfflineCircuitOpen = false,
                            issues = validation.issues
                        )
                    } else {
                        validationFallbackCounter.incrementAndGet()
                        lastIssues = validation.issues
                        degraded = true
                    }
                }

                is LlmResult.Failure -> {
                    degraded = true
                    when (val error = llmResult.error) {
                        is LlmError.RateLimited -> {
                            val defaultCooldown = if (error.isQuotaExhausted) {
                                DEFAULT_QUOTA_COOLDOWN_MS
                            } else {
                                DEFAULT_RPM_COOLDOWN_MS
                            }
                            val cooldownMs = error.retryAfterMs ?: defaultCooldown
                            val until = clockMs() + cooldownMs
                            nodeCooldownUntil[nodeKey] = until
                            if (endpoint.keySlotId != null && error.isQuotaExhausted) {
                                apiKeyVault.markStatus(endpoint.keySlotId, KeySlotStatus.COOLDOWN, until)
                            }
                        }

                        is LlmError.ServerError -> {
                            nodeCooldownUntil[nodeKey] = clockMs() + SERVER_ERROR_COOLDOWN_MS
                        }

                        is LlmError.Unauthorized -> {
                            if (endpoint.keySlotId != null) {
                                apiKeyVault.markStatus(endpoint.keySlotId, KeySlotStatus.INVALID, null)
                            }
                        }

                        is LlmError.ModelNotFound -> {
                            modelUnavailableUntil[modelKey] = clockMs() + MODEL_NOT_FOUND_COOLDOWN_MS
                        }

                        is LlmError.NetworkError -> {
                            circuitBreaker.recordNetworkFailure(clockMs())
                            _healthState.value = CoachHealthState.OFFLINE_CIRCUIT_OPEN
                            return offlineResult(
                                context = context,
                                profile = profile,
                                normalizedPositionHash = normalizedPositionHash,
                                locale = locale,
                                startMs = startMs,
                                isOfflineCircuitOpen = true
                            )
                        }

                        is LlmError.BadRequest,
                        is LlmError.ParseError -> {
                            validationFallbackCounter.incrementAndGet()
                        }
                    }
                }
            }
        }

        _healthState.value = when {
            !anyConfiguredKey && !attemptedAnyNode -> CoachHealthState.NO_API_KEY
            else -> CoachHealthState.ONLINE_DEGRADED
        }

        return offlineResult(
            context = context,
            profile = profile,
            normalizedPositionHash = normalizedPositionHash,
            locale = locale,
            startMs = startMs,
            isOfflineCircuitOpen = false,
            issues = lastIssues
        )
    }

    private suspend fun executeWithServerRetry(
        provider: LlmProvider,
        config: LlmEndpointConfig,
        apiKey: String?,
        payload: LlmPromptPayload
    ): LlmResult {
        var attempt = 0
        while (true) {
            val result = provider.generate(config, apiKey, payload)
            if (result is LlmResult.Failure && result.error is LlmError.ServerError && attempt < SERVER_BACKOFF_BASE_MS.size) {
                val baseMs = SERVER_BACKOFF_BASE_MS[attempt]
                val waitMs = (baseMs * jitterFn()).toLong().coerceAtLeast(0L)
                delayFn(waitMs)
                attempt++
                continue
            }
            return result
        }
    }

    private fun offlineResult(
        context: CoachContext,
        profile: CoachProfile,
        normalizedPositionHash: String,
        locale: String,
        startMs: Long,
        isOfflineCircuitOpen: Boolean,
        issues: List<ValidationIssue> = emptyList()
    ): CoachRequestResult {
        val reply = OfflineTemplateCoach.explain(
            context = context,
            profile = profile,
            normalizedPositionHash = normalizedPositionHash,
            locale = locale
        )
        return CoachRequestResult(
            reply = reply,
            source = ReplySource.OFFLINE_TEMPLATE,
            validationSeverity = ValidationSeverity.ACCEPTED,
            providerModel = null,
            fromCache = false,
            latencyMs = (clockMs() - startMs).coerceAtLeast(0L),
            isOfflineCircuitOpen = isOfflineCircuitOpen,
            issues = issues
        )
    }

    fun clearCooldowns() {
        nodeCooldownUntil.clear()
        modelUnavailableUntil.clear()
    }

    fun isNodeInCooldown(endpoint: LlmEndpointConfig, nowMs: Long = clockMs()): Boolean =
        nowMs < (nodeCooldownUntil[nodeKey(endpoint)] ?: 0L)

    fun isModelUnavailable(endpoint: LlmEndpointConfig, nowMs: Long = clockMs()): Boolean =
        nowMs < (modelUnavailableUntil[modelKey(endpoint)] ?: 0L)

    private fun nodeKey(config: LlmEndpointConfig): String =
        "${config.endpointId}|${config.model}|${config.keySlotId.orEmpty()}"

    private fun modelKey(config: LlmEndpointConfig): String =
        "${config.endpointId}|${config.model}"

    companion object {
        val SERVER_BACKOFF_BASE_MS: LongArray = longArrayOf(300L, 900L)
        const val DEFAULT_RPM_COOLDOWN_MS = 15_000L
        const val DEFAULT_QUOTA_COOLDOWN_MS = 60_000L
        const val SERVER_ERROR_COOLDOWN_MS = 30_000L
        const val MODEL_NOT_FOUND_COOLDOWN_MS = 24L * 60L * 60L * 1_000L

        fun defaultCascadeEndpoints(
            customOpenAiEndpoint: LlmEndpointConfig? = null,
            geminiBaseUrl: String = GeminiProvider.DEFAULT_BASE_URL
        ): List<LlmEndpointConfig> = buildList {
            add(GeminiProvider.defaultFlashConfig(endpointId = "gemini_flash_k1", keySlotId = ApiKeyVault.SLOT_GEMINI_KEY_1, baseUrl = geminiBaseUrl))
            add(GeminiProvider.defaultFlashLiteConfig(endpointId = "gemini_lite_k1", keySlotId = ApiKeyVault.SLOT_GEMINI_KEY_1, baseUrl = geminiBaseUrl))
            add(GeminiProvider.defaultFlashConfig(endpointId = "gemini_flash_k2", keySlotId = ApiKeyVault.SLOT_GEMINI_KEY_2, baseUrl = geminiBaseUrl))
            if (customOpenAiEndpoint != null) {
                add(customOpenAiEndpoint)
            }
        }
    }
}
