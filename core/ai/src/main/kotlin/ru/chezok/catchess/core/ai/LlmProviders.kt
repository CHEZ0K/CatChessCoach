package ru.chezok.catchess.core.ai

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import kotlin.coroutines.resume

data class LlmRawResponse(
    val text: String,
    val modelVersion: String?,
    val finishReason: String?,
    val promptTokens: Int?,
    val outputTokens: Int?,
    val latencyMs: Long
)

sealed interface LlmError {
    data class RateLimited(
        val retryAfterMs: Long? = null,
        val isQuotaExhausted: Boolean = false
    ) : LlmError

    data class ServerError(
        val code: Int,
        val message: String? = null
    ) : LlmError

    data class Unauthorized(
        val code: Int
    ) : LlmError

    data class ModelNotFound(
        val model: String
    ) : LlmError

    data class BadRequest(
        val code: Int,
        val errorCode: String? = null
    ) : LlmError

    data class NetworkError(
        val causeClass: String,
        val isTimeout: Boolean = false
    ) : LlmError

    data class ParseError(
        val reason: String
    ) : LlmError
}

sealed interface LlmResult {
    data class Success(val response: LlmRawResponse) : LlmResult
    data class Failure(val error: LlmError) : LlmResult
}

interface LlmProvider {
    val providerType: ProviderType

    suspend fun generate(
        config: LlmEndpointConfig,
        apiKey: String?,
        payload: LlmPromptPayload
    ): LlmResult
}

/**
 * Ensures API key headers are never leaked into HTTP debug logs.
 */
class RedactingHeaderInterceptor(
    private val onRequest: (method: String, sanitizedPath: String, redactedHeaders: Map<String, String>) -> Unit = { _, _, _ -> }
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val headers = buildMap {
            for (name in req.headers.names()) {
                val redacted = if (name.equals(HEADER_GEMINI_KEY, ignoreCase = true) ||
                    name.equals(HEADER_AUTH, ignoreCase = true)
                ) {
                    REDACTED_VALUE
                } else {
                    req.header(name).orEmpty()
                }
                put(name, redacted)
            }
        }
        onRequest(req.method, req.url.encodedPath, headers)
        return chain.proceed(req)
    }

    companion object {
        const val HEADER_GEMINI_KEY = "x-goog-api-key"
        const val HEADER_AUTH = "Authorization"
        const val REDACTED_VALUE = "[REDACTED]"
    }
}

/**
 * Gemini v1beta REST adapter.
 * Sends API key strictly via `x-goog-api-key` header (never query param).
 * For `gemini-2.5-flash` sets `thinkingConfig.thinkingBudget = 0` when configured.
 */
class GeminiProvider(
    private val baseClient: OkHttpClient = defaultOkHttpClient(),
    private val json: Json = defaultJson,
    private val clockMs: () -> Long = System::currentTimeMillis
) : LlmProvider {
    override val providerType: ProviderType = ProviderType.GEMINI

    override suspend fun generate(
        config: LlmEndpointConfig,
        apiKey: String?,
        payload: LlmPromptPayload
    ): LlmResult {
        if (config.requiresApiKey && apiKey.isNullOrBlank()) {
            return LlmResult.Failure(LlmError.Unauthorized(code = 401))
        }

        val normalizedBase = config.baseUrl.trimEnd('/')
        val url = "$normalizedBase/v1beta/models/${config.model}:generateContent"
        val requestJson = buildRequestBody(config, payload)

        val requestBuilder = Request.Builder()
            .url(url)
            .post(requestJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json; charset=utf-8")
            .header("Accept", "application/json")
        if (!apiKey.isNullOrBlank()) {
            requestBuilder.header(RedactingHeaderInterceptor.HEADER_GEMINI_KEY, apiKey.trim())
        }

        val client = baseClient.forTimeouts(config, payload.isPrefetch)
        val startMs = clockMs()

        return try {
            val response = client.newCall(requestBuilder.build()).await()
            response.use { res ->
                val latency = (clockMs() - startMs).coerceAtLeast(0L)
                val bodyString = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return LlmResult.Failure(mapHttpFailure(res.code, res.header("Retry-After"), bodyString, config.model, clockMs()))
                }
                parseGeminiResponse(bodyString, latency)
            }
        } catch (e: IOException) {
            LlmResult.Failure(mapIoException(e))
        } catch (e: Exception) {
            LlmResult.Failure(LlmError.ParseError(e.javaClass.simpleName))
        }
    }

    internal fun buildRequestBody(config: LlmEndpointConfig, payload: LlmPromptPayload): JsonObject =
        buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    add(buildJsonObject { put("text", payload.systemInstruction) })
                }
            }
            putJsonArray("contents") {
                add(
                    buildJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            add(buildJsonObject { put("text", payload.userContent) })
                        }
                    }
                )
            }
            putJsonObject("generationConfig") {
                put("temperature", config.temperature)
                put("topP", config.topP)
                put("maxOutputTokens", config.maxOutputTokens)
                put("responseMimeType", "application/json")
                if (config.disableThinkingBudget) {
                    putJsonObject("thinkingConfig") {
                        put("thinkingBudget", 0)
                    }
                }
                if (config.supportsJsonSchema) {
                    put("responseSchema", payload.jsonSchema)
                }
            }
        }

    internal fun parseGeminiResponse(body: String, latencyMs: Long): LlmResult {
        return try {
            val root = json.parseToJsonElement(body).jsonObject
            val candidates = root["candidates"]?.jsonArray
            if (candidates == null || candidates.isEmpty()) {
                return LlmResult.Failure(LlmError.ParseError("Empty candidates array"))
            }
            val first = candidates[0].jsonObject
            val finishReason = first["finishReason"]?.jsonPrimitive?.contentOrNull
            val parts = first["content"]?.jsonObject?.get("parts")?.jsonArray
                ?: return LlmResult.Failure(LlmError.ParseError("Missing content.parts"))

            // Skip any internal thought parts if present.
            val textPart = parts.firstOrNull { part ->
                val obj = part.jsonObject
                obj["thought"]?.jsonPrimitive?.booleanOrNull != true &&
                    obj["text"]?.jsonPrimitive?.contentOrNull != null
            }?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                ?: return LlmResult.Failure(LlmError.ParseError("No text part in candidate"))

            val usage = root["usageMetadata"]?.jsonObject
            val promptTokens = usage?.get("promptTokenCount")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            val outputTokens = usage?.get("candidatesTokenCount")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            val modelVersion = root["modelVersion"]?.jsonPrimitive?.contentOrNull

            LlmResult.Success(
                LlmRawResponse(
                    text = textPart,
                    modelVersion = modelVersion,
                    finishReason = finishReason,
                    promptTokens = promptTokens,
                    outputTokens = outputTokens,
                    latencyMs = latencyMs
                )
            )
        } catch (e: Exception) {
            LlmResult.Failure(LlmError.ParseError(e.message ?: e.javaClass.simpleName))
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        const val MODEL_FLASH = "gemini-2.5-flash"
        const val MODEL_FLASH_LITE = "gemini-2.5-flash-lite"

        fun defaultFlashConfig(
            endpointId: String = "gemini_flash_k1",
            keySlotId: String = ApiKeyVault.SLOT_GEMINI_KEY_1,
            baseUrl: String = DEFAULT_BASE_URL
        ): LlmEndpointConfig = LlmEndpointConfig(
            endpointId = endpointId,
            providerType = ProviderType.GEMINI,
            baseUrl = baseUrl,
            model = MODEL_FLASH,
            keySlotId = keySlotId,
            disableThinkingBudget = true,
            supportsJsonSchema = true,
            requiresApiKey = true
        )

        fun defaultFlashLiteConfig(
            endpointId: String = "gemini_lite_k1",
            keySlotId: String = ApiKeyVault.SLOT_GEMINI_KEY_1,
            baseUrl: String = DEFAULT_BASE_URL
        ): LlmEndpointConfig = LlmEndpointConfig(
            endpointId = endpointId,
            providerType = ProviderType.GEMINI,
            baseUrl = baseUrl,
            model = MODEL_FLASH_LITE,
            keySlotId = keySlotId,
            disableThinkingBudget = false,
            supportsJsonSchema = true,
            requiresApiKey = true
        )
    }
}

/**
 * OpenAI-compatible `/v1/chat/completions` adapter (Ollama, vLLM, LM Studio, gateways).
 */
class OpenAiCompatibleProvider(
    private val baseClient: OkHttpClient = defaultOkHttpClient(),
    private val json: Json = defaultJson,
    private val clockMs: () -> Long = System::currentTimeMillis
) : LlmProvider {
    override val providerType: ProviderType = ProviderType.OPENAI_COMPATIBLE

    override suspend fun generate(
        config: LlmEndpointConfig,
        apiKey: String?,
        payload: LlmPromptPayload
    ): LlmResult {
        if (config.requiresApiKey && apiKey.isNullOrBlank()) {
            return LlmResult.Failure(LlmError.Unauthorized(code = 401))
        }

        val normalizedBase = config.baseUrl.trimEnd('/')
        val url = if (normalizedBase.endsWith("/v1")) {
            "$normalizedBase/chat/completions"
        } else {
            "$normalizedBase/v1/chat/completions"
        }

        val bodyJson = buildJsonObject {
            put("model", config.model)
            put("temperature", config.temperature)
            put("max_tokens", config.maxOutputTokens)
            if (config.supportsJsonSchema) {
                putJsonObject("response_format") {
                    put("type", "json_schema")
                    put("json_schema", CoachPromptBuilder.buildOpenAiJsonSchema())
                }
            } else {
                putJsonObject("response_format") {
                    put("type", "json_object")
                }
            }
            putJsonArray("messages") {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", payload.systemInstruction)
                    }
                )
                add(
                    buildJsonObject {
                        put("role", "user")
                        put("content", payload.userContent)
                    }
                )
            }
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json; charset=utf-8")
            .header("Accept", "application/json")
        if (!apiKey.isNullOrBlank()) {
            requestBuilder.header(RedactingHeaderInterceptor.HEADER_AUTH, "Bearer ${apiKey.trim()}")
        }

        val client = baseClient.forTimeouts(config, payload.isPrefetch)
        val startMs = clockMs()

        return try {
            val response = client.newCall(requestBuilder.build()).await()
            response.use { res ->
                val latency = (clockMs() - startMs).coerceAtLeast(0L)
                val bodyString = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return LlmResult.Failure(mapHttpFailure(res.code, res.header("Retry-After"), bodyString, config.model, clockMs()))
                }
                parseOpenAiResponse(bodyString, latency, config.model)
            }
        } catch (e: IOException) {
            LlmResult.Failure(mapIoException(e))
        } catch (e: Exception) {
            LlmResult.Failure(LlmError.ParseError(e.javaClass.simpleName))
        }
    }

    private fun parseOpenAiResponse(body: String, latencyMs: Long, fallbackModel: String): LlmResult {
        return try {
            val root = json.parseToJsonElement(body).jsonObject
            val choices = root["choices"]?.jsonArray
            if (choices == null || choices.isEmpty()) {
                return LlmResult.Failure(LlmError.ParseError("Empty choices array"))
            }
            val first = choices[0].jsonObject
            val finishReason = first["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { reason ->
                if (reason == "length") "MAX_TOKENS" else reason.uppercase()
            }
            val content = first["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                ?: return LlmResult.Failure(LlmError.ParseError("Missing message.content"))

            val usage = root["usage"]?.jsonObject
            val promptTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            val outputTokens = usage?.get("completion_tokens")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            val model = root["model"]?.jsonPrimitive?.contentOrNull ?: fallbackModel

            LlmResult.Success(
                LlmRawResponse(
                    text = content,
                    modelVersion = model,
                    finishReason = finishReason,
                    promptTokens = promptTokens,
                    outputTokens = outputTokens,
                    latencyMs = latencyMs
                )
            )
        } catch (e: Exception) {
            LlmResult.Failure(LlmError.ParseError(e.message ?: e.javaClass.simpleName))
        }
    }
}

internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

internal val defaultJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = false
}

internal fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .addInterceptor(RedactingHeaderInterceptor())
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(12, TimeUnit.SECONDS)
    .writeTimeout(5, TimeUnit.SECONDS)
    .callTimeout(15, TimeUnit.SECONDS)
    .build()

private fun OkHttpClient.forTimeouts(config: LlmEndpointConfig, isPrefetch: Boolean): OkHttpClient {
    val readMs = if (isPrefetch) config.prefetchReadTimeoutMs else config.readTimeoutMs
    val callMs = if (isPrefetch) config.prefetchCallTimeoutMs else config.callTimeoutMs
    return newBuilder()
        .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readMs, TimeUnit.MILLISECONDS)
        .callTimeout(callMs, TimeUnit.MILLISECONDS)
        .build()
}

internal fun mapHttpFailure(
    code: Int,
    retryAfterHeader: String?,
    body: String,
    model: String,
    nowMs: Long
): LlmError = when (code) {
    429 -> LlmError.RateLimited(
        retryAfterMs = parseRetryAfterMs(retryAfterHeader, nowMs),
        isQuotaExhausted = body.contains("QUOTA_EXCEEDED", ignoreCase = true) ||
            body.contains("insufficient_quota", ignoreCase = true) ||
            body.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
    )
    401, 403 -> LlmError.Unauthorized(code = code)
    404 -> LlmError.ModelNotFound(model = model)
    in 500..599 -> LlmError.ServerError(code = code, message = sanitizeErrorMessage(body))
    400 -> LlmError.BadRequest(code = code, errorCode = extractErrorCode(body))
    else -> LlmError.ServerError(code = code, message = sanitizeErrorMessage(body))
}

internal fun parseRetryAfterMs(header: String?, nowMs: Long): Long? {
    val value = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    value.toLongOrNull()?.let { seconds ->
        return (seconds.coerceAtLeast(0L)) * 1_000L
    }
    return try {
        val targetMs = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant()
            .toEpochMilli()
        (targetMs - nowMs).coerceAtLeast(0L)
    } catch (_: Exception) {
        null
    }
}

private fun mapIoException(e: IOException): LlmError {
    val isTimeout = e is SocketTimeoutException || e is InterruptedIOException
    return LlmError.NetworkError(
        causeClass = when (e) {
            is SocketTimeoutException,
            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is SSLHandshakeException -> e.javaClass.simpleName
            else -> e.javaClass.simpleName
        },
        isTimeout = isTimeout
    )
}

private fun sanitizeErrorMessage(body: String): String? {
    if (body.isBlank()) return null
    return body.take(180).replace(Regex("AIza[0-9A-Za-z_\\-]{10,}"), "[REDACTED]")
}

private fun extractErrorCode(body: String): String? = try {
    val root = defaultJson.parseToJsonElement(body).jsonObject
    val errObj = root["error"]?.jsonObject
    errObj?.get("status")?.jsonPrimitive?.contentOrNull
        ?: errObj?.get("code")?.jsonPrimitive?.contentOrNull
} catch (_: Exception) {
    null
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation {
        try {
            cancel()
        } catch (_: Throwable) {
            // Ignore cancellation race
        }
    }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) {
                cont.resumeWith(Result.failure(e))
            }
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) {
                cont.resume(response)
            } else {
                response.close()
            }
        }
    })
}
