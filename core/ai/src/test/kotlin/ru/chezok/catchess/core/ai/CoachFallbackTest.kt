package ru.chezok.catchess.core.ai

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import ru.chezok.catchess.core.analytics.GamePhase
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.TacticalMotif
import ru.chezok.catchess.core.chess.Color
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class CoachFallbackTest {
    private lateinit var server: MockWebServer
    private lateinit var json: Json
    private lateinit var testClient: OkHttpClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        json = Json { ignoreUnknownKeys = true }
        testClient = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .callTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `429 with Retry-After falls back immediately to flash-lite and sends thinkingBudget 0 and header key`() = runTest {
        val now = AtomicLong(1_000_000L)
        val vault = InMemoryApiKeyVault(clockMs = now::get).apply {
            setKey(ApiKeyVault.SLOT_GEMINI_KEY_1, "AIzaTestKey1234567890")
        }

        val validReply = CoachReply(
            headline = "Раннее давление на пункт f7",
            explanation = "Ход Ng5 сразу атакует пункт f7, но точнее было спокойное d3. После d5 позиция обостряется.",
            keyTakeaway = "Не торопитесь атаковать без поддержки центра.",
            suggestedFocus = "Дебют: развитие и центр",
            toneMood = CoachToneMood.THINKING,
            referencedMovesSan = listOf("Ng5", "d3", "d5")
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "12")
                .setBody("""{"error":{"code":429,"status":"RESOURCE_EXHAUSTED"}}""")
        )
        server.enqueue(geminiOkResponse(validReply, modelVersion = "gemini-2.5-flash-lite"))

        val baseUrl = server.url("/").toString().trimEnd('/')
        val flashEndpoint = GeminiProvider.defaultFlashConfig(baseUrl = baseUrl)
        val liteEndpoint = GeminiProvider.defaultFlashLiteConfig(baseUrl = baseUrl)

        val orchestrator = GeminiFallbackOrchestrator(
            providers = mapOf(ProviderType.GEMINI to GeminiProvider(testClient, clockMs = now::get)),
            apiKeyVault = vault,
            endpointsProvider = { listOf(flashEndpoint, liteEndpoint) },
            clockMs = now::get
        )

        val context = sampleOpeningContext()
        val result = orchestrator.explain(context, BuiltInCoachProfiles.CatChessCoach)

        assertEquals(ReplySource.LLM, result.source)
        assertEquals("gemini-2.5-flash-lite", result.providerModel)
        assertEquals(CoachHealthState.ONLINE_DEGRADED, orchestrator.healthState.value)
        assertTrue(orchestrator.isNodeInCooldown(flashEndpoint, now.get()))
        assertFalse(orchestrator.isNodeInCooldown(liteEndpoint, now.get()))

        // Verify first request (gemini-2.5-flash): header key, no query param, thinkingBudget = 0
        val req1 = server.takeRequest()
        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", req1.path)
        assertNull(req1.requestUrl?.queryParameter("key"))
        assertEquals("AIzaTestKey1234567890", req1.getHeader("x-goog-api-key"))
        val body1 = json.parseToJsonElement(req1.body.readUtf8()).jsonObject
        val genCfg1 = body1["generationConfig"]!!.jsonObject
        assertEquals("application/json", genCfg1["responseMimeType"]!!.jsonPrimitive.content)
        assertNotNull(genCfg1["responseSchema"])
        assertEquals(0, genCfg1["thinkingConfig"]!!.jsonObject["thinkingBudget"]!!.jsonPrimitive.int)

        // Verify second request went to gemini-2.5-flash-lite
        val req2 = server.takeRequest()
        assertEquals("/v1beta/models/gemini-2.5-flash-lite:generateContent", req2.path)

        // Next call while flash is still in cooldown skips flash completely
        server.enqueue(geminiOkResponse(validReply, modelVersion = "gemini-2.5-flash-lite"))
        val result2 = orchestrator.explain(context, BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.LLM, result2.source)
        val req3 = server.takeRequest()
        assertEquals("/v1beta/models/gemini-2.5-flash-lite:generateContent", req3.path)
    }

    @Test
    fun `401 marks key INVALID without retry and skips all nodes on that key`() = runTest {
        val vault = InMemoryApiKeyVault().apply {
            setKey(ApiKeyVault.SLOT_GEMINI_KEY_1, "AIzaInvalidKey0000")
        }

        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"code":401}}"""))

        val baseUrl = server.url("/").toString().trimEnd('/')
        val orchestrator = GeminiFallbackOrchestrator(
            providers = mapOf(ProviderType.GEMINI to GeminiProvider(testClient)),
            apiKeyVault = vault,
            endpointsProvider = {
                listOf(
                    GeminiProvider.defaultFlashConfig(baseUrl = baseUrl),
                    GeminiProvider.defaultFlashLiteConfig(baseUrl = baseUrl)
                )
            }
        )

        val result = orchestrator.explain(sampleOpeningContext(), BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.OFFLINE_TEMPLATE, result.source)
        assertEquals(KeySlotStatus.INVALID, vault.getStatus(ApiKeyVault.SLOT_GEMINI_KEY_1))
        // Exactly 1 HTTP call — no retry on 401 and flash-lite sharing key 1 was skipped
        assertEquals(1, server.requestCount)

        // Subsequent call also makes 0 HTTP requests
        val result2 = orchestrator.explain(sampleOpeningContext(), BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.OFFLINE_TEMPLATE, result2.source)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `500 retries twice with 300ms and 900ms backoff then falls back to flash-lite`() = runTest {
        val delays = mutableListOf<Long>()
        val vault = InMemoryApiKeyVault().apply {
            setKey(ApiKeyVault.SLOT_GEMINI_KEY_1, "AIzaValidKey123456")
        }

        server.enqueue(MockResponse().setResponseCode(500).setBody("internal error"))
        server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))
        server.enqueue(MockResponse().setResponseCode(502).setBody("bad gateway"))
        val validReply = CoachReply(
            headline = "Резервная модель ответила",
            explanation = "Ход Ng5 создаёт давление на f7, хотя спокойнее было d3. Следите за контрударом d5.",
            keyTakeaway = "Развивайте фигуры гармонично.",
            suggestedFocus = "Дебют: центр",
            toneMood = CoachToneMood.THINKING,
            referencedMovesSan = listOf("Ng5", "d3", "d5")
        )
        server.enqueue(geminiOkResponse(validReply, modelVersion = "gemini-2.5-flash-lite"))

        val baseUrl = server.url("/").toString().trimEnd('/')
        val orchestrator = GeminiFallbackOrchestrator(
            providers = mapOf(ProviderType.GEMINI to GeminiProvider(testClient)),
            apiKeyVault = vault,
            endpointsProvider = {
                listOf(
                    GeminiProvider.defaultFlashConfig(baseUrl = baseUrl),
                    GeminiProvider.defaultFlashLiteConfig(baseUrl = baseUrl)
                )
            },
            delayFn = { delays += it },
            jitterFn = { 1.0 }
        )

        val result = orchestrator.explain(sampleOpeningContext(), BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.LLM, result.source)
        assertEquals("gemini-2.5-flash-lite", result.providerModel)
        assertEquals(listOf(300L, 900L), delays)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `404 marks model unavailable for 24h and falls back`() = runTest {
        val now = AtomicLong(10_000L)
        val vault = InMemoryApiKeyVault(clockMs = now::get).apply {
            setKey(ApiKeyVault.SLOT_GEMINI_KEY_1, "AIzaValidKey123456")
        }
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"code":404}}"""))
        val validReply = CoachReply(
            headline = "Модель lite подхватила",
            explanation = "Ход Ng5 активен, но точнее было d3. У соперника есть ответ d5.",
            keyTakeaway = "Укрепляйте центр до ранней атаки.",
            suggestedFocus = "Дебют: развитие",
            toneMood = CoachToneMood.THINKING,
            referencedMovesSan = listOf("Ng5", "d3", "d5")
        )
        server.enqueue(geminiOkResponse(validReply, modelVersion = "gemini-2.5-flash-lite"))

        val baseUrl = server.url("/").toString().trimEnd('/')
        val flashEndpoint = GeminiProvider.defaultFlashConfig(baseUrl = baseUrl)
        val orchestrator = GeminiFallbackOrchestrator(
            providers = mapOf(ProviderType.GEMINI to GeminiProvider(testClient, clockMs = now::get)),
            apiKeyVault = vault,
            endpointsProvider = { listOf(flashEndpoint, GeminiProvider.defaultFlashLiteConfig(baseUrl = baseUrl)) },
            clockMs = now::get
        )

        val result = orchestrator.explain(sampleOpeningContext(), BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.LLM, result.source)
        assertTrue(orchestrator.isModelUnavailable(flashEndpoint, now.get()))
        assertTrue(orchestrator.isModelUnavailable(flashEndpoint, now.get() + 23L * 3600L * 1000L))
        assertFalse(orchestrator.isModelUnavailable(flashEndpoint, now.get() + 25L * 3600L * 1000L))
    }

    @Test
    fun `circuit breaker opens on network failure, skips network during cooldown, recovers on half-open probe`() = runTest {
        val now = AtomicLong(100_000L)
        val vault = InMemoryApiKeyVault(clockMs = now::get).apply {
            setKey(ApiKeyVault.SLOT_GEMINI_KEY_1, "AIzaValidKey123456")
        }

        // First call disconnects immediately -> network error
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        val baseUrl = server.url("/").toString().trimEnd('/')
        val breaker = DefaultOfflineCircuitBreaker(initialCooldownMs = 20_000L, extendedCooldownMs = 30_000L)
        val orchestrator = GeminiFallbackOrchestrator(
            providers = mapOf(ProviderType.GEMINI to GeminiProvider(testClient, clockMs = now::get)),
            apiKeyVault = vault,
            endpointsProvider = { listOf(GeminiProvider.defaultFlashConfig(baseUrl = baseUrl)) },
            circuitBreaker = breaker,
            clockMs = now::get
        )

        val r1 = orchestrator.explain(sampleOpeningContext(), BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.OFFLINE_TEMPLATE, r1.source)
        assertTrue(r1.isOfflineCircuitOpen)
        assertEquals(CircuitState.OPEN, breaker.currentState(now.get()))
        assertEquals(CoachHealthState.OFFLINE_CIRCUIT_OPEN, orchestrator.healthState.value)

        // While OPEN, no HTTP call is executed
        now.addAndGet(10_000L)
        val r2 = orchestrator.explain(sampleOpeningContext(), BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.OFFLINE_TEMPLATE, r2.source)
        assertTrue(r2.isOfflineCircuitOpen)
        assertEquals(1, server.requestCount)

        // After 20s cooldown -> HALF_OPEN probe succeeds -> CLOSED
        now.addAndGet(11_000L)
        assertEquals(CircuitState.HALF_OPEN, breaker.currentState(now.get()))
        val validReply = CoachReply(
            headline = "Связь восстановлена",
            explanation = "Ход Ng5 создаёт давление на пункт f7, хотя спокойнее было d3. Ответ чёрных d5 вскрывает центр.",
            keyTakeaway = "Проверяйте контрудары в центре.",
            suggestedFocus = "Дебют: центр",
            toneMood = CoachToneMood.THINKING,
            referencedMovesSan = listOf("Ng5", "d3", "d5")
        )
        server.enqueue(geminiOkResponse(validReply, modelVersion = "gemini-2.5-flash"))

        val r3 = orchestrator.explain(sampleOpeningContext(), BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.LLM, r3.source)
        assertFalse(r3.isOfflineCircuitOpen)
        assertEquals(CircuitState.CLOSED, breaker.currentState(now.get()))
        assertEquals(CoachHealthState.ONLINE_PRIMARY, orchestrator.healthState.value)
    }

    @Test
    fun `OpenAiCompatibleProvider calls v1 chat completions with Bearer token`() = runTest {
        val validReply = CoachReply(
            headline = "Ответ через локальный шлюз",
            explanation = "Ход Ng5 атакует f7, но точнее d3. После d5 начинается острая борьба.",
            keyTakeaway = "Сначала завершите развитие.",
            suggestedFocus = "Дебют: развитие",
            toneMood = CoachToneMood.IDLE,
            referencedMovesSan = listOf("Ng5", "d3", "d5")
        )
        val escaped = json.encodeToString(json.encodeToString(validReply))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "model": "qwen2.5:7b-instruct",
                      "choices": [
                        {
                          "finish_reason": "stop",
                          "message": { "role": "assistant", "content": $escaped }
                        }
                      ],
                      "usage": { "prompt_tokens": 120, "completion_tokens": 60 }
                    }
                    """.trimIndent()
                )
        )

        val provider = OpenAiCompatibleProvider(testClient)
        val config = LlmEndpointConfig(
            endpointId = "custom_openai",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = server.url("/").toString().trimEnd('/'),
            model = "qwen2.5:7b-instruct",
            keySlotId = ApiKeyVault.SLOT_CUSTOM_OPENAI,
            supportsJsonSchema = false
        )
        val payload = CoachPromptBuilder.buildPayload(sampleOpeningContext(), BuiltInCoachProfiles.CatChessCoach)
        val res = provider.generate(config, "sk-test-token", payload)
        assertTrue(res is LlmResult.Success)
        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer sk-test-token", req.getHeader("Authorization"))
    }

    @Test
    fun `validator enforces headline limits, rejects fake moves, emoji, missing mentions, and mate hallucination`() {
        val validator = CoachReplyValidator()
        val profile = BuiltInCoachProfiles.CatChessCoach
        val ctx = sampleBlunderContext()

        // 1. Valid blunder reply
        val okJson = json.encodeToString(
            CoachReply(
                headline = "Лапа соскользнула на пустое поле",
                explanation = "Ход Qxe4 теряет 38.5% шансов. Соперник отвечает Nf3+ с вилкой на короля и ферзя. Точнее было c3.",
                keyTakeaway = "Проверяйте ответные шахи перед взятием.",
                suggestedFocus = "Тактика: вилки",
                toneMood = CoachToneMood.ALERT,
                referencedMovesSan = listOf("Qxe4", "Nf3+", "c3")
            )
        )
        val okRes = validator.validate(okJson, ctx, profile)
        assertEquals(ValidationSeverity.ACCEPTED, okRes.severity)

        // 2. Headline 46..55 -> SOFT_FLAGGED and trimmed to <= 45
        val mediumHeadline = "Очень неприятный и неожиданный зевок в партии"
        assertTrue(mediumHeadline.length in 45..55)
        val medJson = json.encodeToString(
            CoachReply(
                headline = "Очень неприятный и неожиданный зевок на доске!",
                explanation = "Ход Qxe4 теряет шансы. После Nf3+ падает ферзь. Лучше было c3.",
                keyTakeaway = "Проверяйте шахи.",
                suggestedFocus = "Зевки: вилки",
                toneMood = CoachToneMood.ALERT,
                referencedMovesSan = listOf("Qxe4", "Nf3+", "c3")
            )
        )
        val medRes = validator.validate(medJson, ctx, profile)
        assertEquals(ValidationSeverity.SOFT_FLAGGED, medRes.severity)
        assertTrue((medRes.sanitizedReply?.headline?.length ?: 999) <= 45)

        // 3. Headline > 55 -> HARD_FALLBACK
        val longJson = json.encodeToString(
            CoachReply(
                headline = "Этот заголовок специально сделан гораздо длиннее пятидесяти пяти символов для теста",
                explanation = "Ход Qxe4 ошибочен из-за Nf3+. Надо было c3.",
                keyTakeaway = "Проверяйте шахи.",
                suggestedFocus = "Зевки",
                toneMood = CoachToneMood.ALERT,
                referencedMovesSan = listOf("Qxe4", "Nf3+", "c3")
            )
        )
        val longRes = validator.validate(longJson, ctx, profile)
        assertEquals(ValidationSeverity.HARD_FALLBACK, longRes.severity)
        assertTrue(longRes.issues.any { it.code == "HEADLINE_TOO_LONG" })

        // 4. Fake / illegal SAN move -> HARD_FALLBACK
        val fakeMoveJson = json.encodeToString(
            CoachReply(
                headline = "Грубая ошибка",
                explanation = "После Qxe4 соперник бьёт Nf3+ или играет выдуманный Qh9#. Лучше c3.",
                keyTakeaway = "Проверяйте угрозы.",
                suggestedFocus = "Тактика",
                toneMood = CoachToneMood.ALERT,
                referencedMovesSan = listOf("Qxe4", "Nf3+", "Qh9#", "c3")
            )
        )
        val fakeRes = validator.validate(fakeMoveJson, ctx, profile)
        assertEquals(ValidationSeverity.HARD_FALLBACK, fakeRes.severity)
        assertTrue(fakeRes.issues.any { it.code == "ILLEGAL_OR_HALLUCINATED_MOVE" })

        // 5. Emoji in LLM reply (constructed via escape sequence so source stays emoji-free)
        val emojiChar = "\uD83D\uDE3A"
        val emojiJson = json.encodeToString(
            CoachReply(
                headline = "Зевок ферзя $emojiChar",
                explanation = "После Qxe4 соперник отвечает Nf3+. Лучше было c3.",
                keyTakeaway = "Проверяйте шахи.",
                suggestedFocus = "Тактика",
                toneMood = CoachToneMood.ALERT,
                referencedMovesSan = listOf("Qxe4", "Nf3+", "c3")
            )
        )
        val emojiRes = validator.validate(emojiJson, ctx, profile)
        assertEquals(ValidationSeverity.HARD_FALLBACK, emojiRes.severity)
        assertTrue(emojiRes.issues.any { it.code == "EMOJI_DETECTED" })

        // 6. Missing bestMoveSan / threatMoveSan -> HARD_FALLBACK
        val missingMovesJson = json.encodeToString(
            CoachReply(
                headline = "Неудачный ход",
                explanation = "Ход Qxe4 сильно ухудшает позицию, нужно быть осторожнее.",
                keyTakeaway = "Думайте дольше.",
                suggestedFocus = "Защита",
                toneMood = CoachToneMood.ALERT,
                referencedMovesSan = listOf("Qxe4")
            )
        )
        val missingRes = validator.validate(missingMovesJson, ctx, profile)
        assertEquals(ValidationSeverity.HARD_FALLBACK, missingRes.severity)
        assertTrue(missingRes.issues.any { it.code == "MISSING_BEST_MOVE" })
        assertTrue(missingRes.issues.any { it.code == "MISSING_THREAT_MOVE" })

        // 7. Hallucinated forced mate -> HARD_FALLBACK
        val mateJson = json.encodeToString(
            CoachReply(
                headline = "Опасный зевок",
                explanation = "После Qxe4 следует Nf3+ и форсированный мат в 3 хода. Лучше было c3.",
                keyTakeaway = "Проверяйте матовые угрозы.",
                suggestedFocus = "Тактика",
                toneMood = CoachToneMood.ALERT,
                referencedMovesSan = listOf("Qxe4", "Nf3+", "c3")
            )
        )
        val mateRes = validator.validate(mateJson, ctx, profile)
        assertEquals(ValidationSeverity.HARD_FALLBACK, mateRes.severity)
        assertTrue(mateRes.issues.any { it.code == "HALLUCINATED_MATE" })

        // 8. Incompatible toneMood -> auto-corrected SOFT_FLAGGED
        val moodJson = json.encodeToString(
            CoachReply(
                headline = "Зевок в центре",
                explanation = "После Qxe4 следует Nf3+ с потерей ферзя. Надо было c3.",
                keyTakeaway = "Проверяйте шахи.",
                suggestedFocus = "Тактика",
                toneMood = CoachToneMood.HAPPY,
                referencedMovesSan = listOf("Qxe4", "Nf3+", "c3")
            )
        )
        val moodRes = validator.validate(moodJson, ctx, profile)
        assertEquals(ValidationSeverity.SOFT_FLAGGED, moodRes.severity)
        assertEquals(CoachToneMood.ALERT, moodRes.sanitizedReply?.toneMood)
    }

    @Test
    fun `OfflineTemplateCoach covers all 10 classifications, all 14 motifs, all tones with zero emoji`() {
        val base = sampleOpeningContext()
        for (classification in MoveClassification.entries) {
            for (profile in BuiltInCoachProfiles.ALL) {
                val ctx = base.copy(classification = classification)
                val r1 = OfflineTemplateCoach.explain(ctx, profile, normalizedPositionHash = "abc123")
                val r2 = OfflineTemplateCoach.explain(ctx, profile, normalizedPositionHash = "abc123")

                assertEquals("Must be deterministic", r1, r2)
                assertTrue("headline must be non-empty", r1.headline.isNotBlank())
                assertTrue("headline <= 45 for $classification / ${profile.id}: '${r1.headline}'", r1.headline.length <= 45)
                assertTrue("explanation <= limit", r1.explanation.length <= profile.lengthLimits.maxExplanationChars)
                assertTrue("keyTakeaway <= limit", r1.keyTakeaway.length <= profile.lengthLimits.maxTakeawayChars)
                assertTrue("suggestedFocus <= limit", r1.suggestedFocus.length <= profile.lengthLimits.maxFocusChars)
                assertFalse("No emoji in offline headline", CoachReplyValidator.containsDisallowedEmoji(r1.headline))
                assertFalse("No emoji in offline explanation", CoachReplyValidator.containsDisallowedEmoji(r1.explanation))
                assertFalse("No emoji in offline takeaway", CoachReplyValidator.containsDisallowedEmoji(r1.keyTakeaway))
                assertFalse("No emoji in offline focus", CoachReplyValidator.containsDisallowedEmoji(r1.suggestedFocus))
            }
        }

        // Verify all 14 tactical motifs from :core:analytics render cleanly
        for (motif in TacticalMotif.entries) {
            val ctx = sampleBlunderContext().copy(
                tacticalMotifs = listOf(
                    TacticalMotifPayload(type = motif, involvedSquares = listOf("e4", "f3"), attackerSan = "Nf3+", targetSan = "Qxe4")
                )
            )
            val reply = OfflineTemplateCoach.explain(ctx, BuiltInCoachProfiles.CatChessCoach)
            assertFalse("No emoji for motif $motif", CoachReplyValidator.containsDisallowedEmoji(reply.explanation))
            assertTrue(reply.explanation.contains(OfflineTemplateCoach.motifLabelRu(motif)))
        }
    }

    @Test
    fun `CoachService cache never overwrites LLM with OFFLINE_TEMPLATE and upgrades OFFLINE to LLM`() = runTest {
        val now = AtomicLong(1_000_000L)
        val vault = InMemoryApiKeyVault(clockMs = now::get).apply {
            setKey(ApiKeyVault.SLOT_GEMINI_KEY_1, "AIzaValidKey123456")
        }
        val baseUrl = server.url("/").toString().trimEnd('/')
        val orchestrator = GeminiFallbackOrchestrator(
            providers = mapOf(ProviderType.GEMINI to GeminiProvider(testClient, clockMs = now::get)),
            apiKeyVault = vault,
            endpointsProvider = { listOf(GeminiProvider.defaultFlashConfig(baseUrl = baseUrl)) },
            clockMs = now::get
        )
        val cache = InMemoryCoachCacheRepository()
        val service = CoachService(orchestrator, cache, clockMs = now::get, delayFn = {})
        val ctx = sampleOpeningContext()

        // 1. Offline result cached first
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val first = service.explainMove(ctx, BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.OFFLINE_TEMPLATE, first.source)
        assertEquals(0, cache.countLlm())
        assertEquals(1, cache.countAll())

        // 2. Network returns -> LLM upgrades OFFLINE_TEMPLATE in place
        now.addAndGet(25_000L)
        val llmReply = CoachReply(
            headline = "Живой разбор от Gemini",
            explanation = "Ход Ng5 сразу давит на f7, хотя спокойнее было d3. Чёрные могут ответить d5.",
            keyTakeaway = "Контролируйте центр.",
            suggestedFocus = "Дебют: центр",
            toneMood = CoachToneMood.THINKING,
            referencedMovesSan = listOf("Ng5", "d3", "d5")
        )
        server.enqueue(geminiOkResponse(llmReply, modelVersion = "gemini-2.5-flash"))
        val upgraded = service.explainMove(ctx, BuiltInCoachProfiles.CatChessCoach)
        assertEquals(ReplySource.LLM, upgraded.source)
        assertEquals(1, cache.countLlm())
        assertEquals(1L, service.getCacheStats().llmUpgradeCount)

        // 3. Even on forceRefresh with network down, existing LLM is preserved and NEVER overwritten by OFFLINE_TEMPLATE
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val preserved = service.explainMove(ctx, BuiltInCoachProfiles.CatChessCoach, forceRefresh = true)
        assertEquals(ReplySource.LLM, preserved.source)
        assertEquals("Живой разбор от Gemini", preserved.reply.headline)
        assertEquals(1, cache.countLlm())

        // 4. Transposition hash ignores halfmoveClock and fullmoveNumber
        val h1 = NormalizedPositionHasher.hashFen("r1bqkb1r/pppp1ppp/2n2n2/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4")
        val h2 = NormalizedPositionHasher.hashFen("r1bqkb1r/pppp1ppp/2n2n2/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 12 18")
        assertEquals(h1, h2)
    }

    @Test
    fun `prefetchCriticalMoves prioritizes BLUNDER, skips existing LLM, and enforces maxItems`() = runTest {
        val now = AtomicLong(2_000_000L)
        val vault = InMemoryApiKeyVault(clockMs = now::get).apply {
            setKey(ApiKeyVault.SLOT_GEMINI_KEY_1, "AIzaValidKey123456")
        }
        val baseUrl = server.url("/").toString().trimEnd('/')
        val orchestrator = GeminiFallbackOrchestrator(
            providers = mapOf(ProviderType.GEMINI to GeminiProvider(testClient, clockMs = now::get)),
            apiKeyVault = vault,
            endpointsProvider = { listOf(GeminiProvider.defaultFlashConfig(baseUrl = baseUrl)) },
            clockMs = now::get
        )
        val service = CoachService(orchestrator, InMemoryCoachCacheRepository(), clockMs = now::get, delayFn = {})

        val blunderReply = CoachReply(
            headline = "Критичный зевок",
            explanation = "После Qxe4 следует Nf3+ с вилкой. Точнее было c3.",
            keyTakeaway = "Проверяйте вилки.",
            suggestedFocus = "Тактика",
            toneMood = CoachToneMood.ALERT,
            referencedMovesSan = listOf("Qxe4", "Nf3+", "c3")
        )
        server.enqueue(geminiOkResponse(blunderReply, modelVersion = "gemini-2.5-flash"))

        val items = listOf(
            PrefetchMoveItem(sampleOpeningContext().copy(classification = MoveClassification.INACCURACY)),
            PrefetchMoveItem(sampleBlunderContext()),
            PrefetchMoveItem(sampleOpeningContext().copy(classification = MoveClassification.BOOK))
        )

        val job = service.prefetchCriticalMoves(
            scope = this,
            items = items,
            maxItems = 1,
            minIntervalMs = 0L
        )
        job.join()

        assertEquals(1, server.requestCount)
        val body = server.takeRequest().body.readUtf8()
        assertTrue("Prefetch must pick BLUNDER first", body.contains("\"BLUNDER\""))
    }

    private fun geminiOkResponse(reply: CoachReply, modelVersion: String): MockResponse {
        val replyJsonString = json.encodeToString(reply)
        val escaped = json.encodeToString(replyJsonString)
        return MockResponse()
            .setResponseCode(200)
            .setBody(
                """
                {
                  "candidates": [
                    {
                      "finishReason": "STOP",
                      "content": {
                        "role": "model",
                        "parts": [
                          { "thought": true, "text": "internal thought ignored" },
                          { "text": $escaped }
                        ]
                      }
                    }
                  ],
                  "usageMetadata": {
                    "promptTokenCount": 400,
                    "candidatesTokenCount": 110
                  },
                  "modelVersion": "$modelVersion"
                }
                """.trimIndent()
            )
    }

    private fun sampleOpeningContext(): CoachContext = CoachContext(
        fen = "r1bqkb1r/pppp1ppp/2n2n2/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4",
        moveNumber = 4,
        sideToMove = Color.WHITE,
        phase = GamePhase.OPENING,
        ecoCode = "C50",
        openingName = "Итальянская партия",
        playedMoveSan = "Ng5",
        playedMoveUci = "f3g5",
        classification = MoveClassification.GOOD,
        scoreBefore = ScoreValue.fromCp(28),
        scoreAfter = ScoreValue.fromCp(15),
        winPctBefore = 53.2,
        winPctAfter = 51.8,
        deltaWinPct = -1.4,
        moveAccuracy = 94.1,
        bestMoveSan = "d3",
        pv1San = listOf("d3", "Bc5", "c3", "d6", "O-O"),
        pv2San = listOf("Ng5", "d5", "exd5", "Na5", "Bb5+"),
        threatMoveSan = "d5",
        threatLineSan = listOf("d5", "exd5", "Na5"),
        seeValue = 0,
        isSacrifice = false,
        tacticalMotifs = listOf(
            TacticalMotifPayload(
                type = TacticalMotif.HANGING_PIECE,
                involvedSquares = listOf("f7"),
                attackerSan = "Ng5",
                targetSan = "f7"
            )
        ),
        materialDelta = 0,
        isOnlyMove = false,
        playerColor = Color.WHITE,
        gameContextSummary = "Дебютная развилка на 4-м ходу."
    )

    private fun sampleBlunderContext(): CoachContext = CoachContext(
        fen = "r1bq1rk1/ppp2ppp/2n2n2/3pp3/1bB1P3/2N2N2/PPPP1PPP/R1BQK2R w KQ - 0 6",
        moveNumber = 6,
        sideToMove = Color.WHITE,
        phase = GamePhase.MIDDLEGAME,
        ecoCode = "C50",
        openingName = "Итальянская партия",
        playedMoveSan = "Qxe4",
        playedMoveUci = "d1e4",
        classification = MoveClassification.BLUNDER,
        scoreBefore = ScoreValue.fromCp(30),
        scoreAfter = ScoreValue.fromCp(-480),
        winPctBefore = 53.5,
        winPctAfter = 15.0,
        deltaWinPct = -38.5,
        moveAccuracy = 12.0,
        bestMoveSan = "c3",
        pv1San = listOf("c3", "Ba5", "d3"),
        pv2San = emptyList(),
        threatMoveSan = "Nf3+",
        threatLineSan = listOf("Nf3+", "gxf3"),
        seeValue = -900,
        isSacrifice = false,
        tacticalMotifs = listOf(
            TacticalMotifPayload(
                type = TacticalMotif.FORK,
                involvedSquares = listOf("f3", "e4", "e1"),
                attackerSan = "Nf3+",
                targetSan = "Qxe4",
                isRoyalFork = false
            )
        ),
        materialDelta = -9,
        isOnlyMove = false,
        playerColor = Color.WHITE,
        gameContextSummary = "Потеря ферзя на вилке."
    )
}
