package ru.chezok.catchess

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiCoachClient(
    private val context: Context,
    private val db: DatabaseHelper
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    private val recentShown = ArrayDeque<String>()

    private val fallbackModels = listOf(
        "gemini-3.5-flash-lite" to true,
        "gemma-4-26b-a4b-it" to false,
        "gemma-4-31b-it" to false,
        "gemini-3.8-flash" to true,
        "gemini-4-hydrogen" to true
    )

    private fun rememberShown(text: String) {
        if (recentShown.size >= 6) recentShown.removeFirst()
        recentShown.addLast(text)
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun requestCommentary(
        settings: AppSettings,
        coach: CoachProfile,
        eventType: String,
        phase: String,
        ecoCode: String,
        factSummary: String,
        recentDialogue: List<String>
    ): CoachReply = withContext(Dispatchers.IO) {
        if (settings.apiKey.isNotBlank() && isNetworkAvailable()) {
            val prompt = buildString {
                appendLine(coach.systemPrompt.trim())
                appendLine()
                if (recentDialogue.isNotEmpty()) {
                    appendLine("Не повторяй эти фразы:")
                    recentDialogue.takeLast(2).forEach { appendLine("- $it") }
                    appendLine()
                }
                appendLine("Факты от Stockfish (НЕ путай роли!):")
                appendLine(factSummary)
                appendLine()
                append("Ответ: СТРОГО 1 короткое предложение до 105 символов на русском, без эмодзи.")
            }

            val apiText = callWithFallbackChain(settings.apiEndpoint, settings.apiModel, settings.apiKey, prompt)
            if (!apiText.isNullOrBlank()) {
                val cleaned = trimToShortBubble(sanitizeNoEmoji(apiText))
                if (cleaned.isNotBlank()) {
                    db.savePhraseToCache(coach.id, eventType, phase, ecoCode, cleaned)
                    rememberShown(cleaned)
                    return@withContext CoachReply(cleaned, "API")
                }
            }
        }

        val cached = db.pickCachedPhrase(coach.id, eventType, phase, ecoCode, recentShown.toList())
        if (!cached.isNullOrBlank()) {
            rememberShown(cached)
            return@withContext CoachReply(trimToShortBubble(cached), "CACHE")
        }

        val fb = pickFallbackPhrase(eventType)
        rememberShown(fb)
        CoachReply(fb, "FALLBACK")
    }

    suspend fun testConnection(endpoint: String, model: String, apiKey: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) return@withContext (false to "Введите API-ключ")
            if (!isNetworkAvailable()) return@withContext (false to "Нет подключения к интернету")
            val testPrompt = "Одно короткое предложение (до 80 символов) по-русски от саркастичного котёнка-шахматиста, без эмодзи."
            val targetModel = model.trim().ifBlank { "gemini-3.5-flash-lite" }

            val first = if (endpoint.contains("interactions", ignoreCase = true) && !targetModel.startsWith("gemma")) {
                callInteractions(endpoint, targetModel, apiKey, testPrompt)
            } else {
                callGenerateContent(targetModel, apiKey, testPrompt)
            }
            if (first.first && !first.second.isNullOrBlank()) {
                return@withContext (true to "[$targetModel] ${trimToShortBubble(sanitizeNoEmoji(first.second!!))}")
            }

            val second = if (endpoint.contains("interactions", ignoreCase = true) && !targetModel.startsWith("gemma")) {
                callGenerateContent(targetModel, apiKey, testPrompt)
            } else {
                callInteractions("https://generativelanguage.googleapis.com/v1beta/interactions", targetModel, apiKey, testPrompt)
            }
            if (second.first && !second.second.isNullOrBlank()) {
                return@withContext (true to "[$targetModel] ${trimToShortBubble(sanitizeNoEmoji(second.second!!))}")
            }
            false to (first.second ?: second.second ?: "Не удалось получить ответ от API")
        }

    private fun callWithFallbackChain(primaryEndpoint: String, primaryModel: String, apiKey: String, inputPrompt: String): String? {
        val tried = mutableSetOf<String>()
        val primary = primaryModel.trim().ifBlank { "gemini-3.5-flash-lite" }
        tried.add(primary)
        val preferInteractions = primaryEndpoint.contains("interactions", ignoreCase = true) && !primary.startsWith("gemma")
        val p1 = if (preferInteractions) callInteractions(primaryEndpoint, primary, apiKey, inputPrompt)
        else callGenerateContent(primary, apiKey, inputPrompt)
        if (p1.first && !p1.second.isNullOrBlank()) return p1.second

        for ((modelName, useInteractions) in fallbackModels) {
            if (!tried.add(modelName)) continue
            val res = if (useInteractions) {
                callInteractions("https://generativelanguage.googleapis.com/v1beta/interactions", modelName, apiKey, inputPrompt)
            } else {
                callGenerateContent(modelName, apiKey, inputPrompt)
            }
            if (res.first && !res.second.isNullOrBlank()) return res.second
        }
        return null
    }

    private fun callInteractions(endpoint: String, model: String, apiKey: String, inputPrompt: String): Pair<Boolean, String?> {
        val payload = JSONObject().apply {
            put("model", model)
            put("input", inputPrompt)
        }
        return executeJsonPost(endpoint.trim(), apiKey.trim(), payload.toString())
    }

    private fun callGenerateContent(model: String, apiKey: String, inputPrompt: String): Pair<Boolean, String?> {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", inputPrompt)))))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.75)
                put("maxOutputTokens", 75)
            })
        }
        return executeJsonPost(url, apiKey.trim(), payload.toString())
    }

    private fun executeJsonPost(url: String, apiKey: String, jsonBody: String): Pair<Boolean, String?> = try {
        val req = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .addHeader("x-goog-api-key", apiKey)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) false to "HTTP ${resp.code}: ${body.take(150)}"
            else extractTextFromJson(body)?.takeIf(String::isNotBlank)?.let { true to it } ?: (false to "Пустой JSON")
        }
    } catch (e: Exception) {
        false to "Сеть: ${e.message}"
    }

    private fun extractTextFromJson(raw: String): String? = try {
        val root = JSONObject(raw)
        root.optJSONArray("outputs")?.let { arr ->
            val texts = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                item.optString("text", "").takeIf(String::isNotBlank)?.let { texts.add(it) }
                item.optJSONArray("content")?.let { cArr ->
                    for (j in 0 until cArr.length()) {
                        cArr.optJSONObject(j)?.optString("text", "")?.takeIf(String::isNotBlank)?.let { texts.add(it) }
                    }
                }
            }
            if (texts.isNotEmpty()) return texts.joinToString(" ").trim()
        }
        root.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
            ?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")?.takeIf(String::isNotBlank)?.let { return it.trim() }
        root.optString("output_text").takeIf(String::isNotBlank)?.let { return it.trim() }
        root.optString("text").takeIf(String::isNotBlank)?.let { return it.trim() }
        findFirstTextRecursive(root)
    } catch (_: Exception) {
        null
    }

    private fun findFirstTextRecursive(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val direct = node.optString("text", "")
                if (direct.isNotBlank()) return direct.trim()
                val keys = node.keys()
                while (keys.hasNext()) {
                    findFirstTextRecursive(node.opt(keys.next()))?.let { return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findFirstTextRecursive(node.opt(i))?.let { return it }
                }
            }
        }
        return null
    }

    private fun sanitizeNoEmoji(text: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val skip = (cp in 0x1F000..0x1FAFF) || (cp in 0x2600..0x27BF) || (cp in 0xFE00..0xFE0F) || cp == 0x200D
            if (!skip) sb.appendCodePoint(cp)
            i += charCount
        }
        return sb.toString()
            .replace("**", "").replace("*", "").replace("`", "")
            .replace("\"", "").replace(Regex("\\s+"), " ").trim()
    }

    private fun trimToShortBubble(text: String, maxLen: Int = 135): String {
        if (text.length <= maxLen) return text
        // Режем по границе первого-второго предложения
        val cutAtDot = text.substring(0, maxLen).lastIndexOfAny(charArrayOf('.', '!', '?'))
        if (cutAtDot >= 36) return text.substring(0, cutAtDot + 1).trim()
        val cutAtSpace = text.substring(0, maxLen - 3).lastIndexOf(' ')
        return if (cutAtSpace > 20) text.substring(0, cutAtSpace).trimEnd(',', ';', ':') + "..." else text.take(maxLen - 3) + "..."
    }

    private fun pickFallbackPhrase(eventType: String): String {
        val list = when (eventType) {
            "start" -> listOf("Мур... Снова за доской. Твой ход.", "Фигуры на месте. Посмотрим, чему ты научился.")
            "book" -> listOf("Книжный ход. Посмотрим, что будет дальше.", "Знакомая теория. Доставай собственные идеи.")
            "brilliant" -> listOf("Ого, настоящая жертва. Неплохо.", "Бриллиантовый расчёт. Признаю.")
            "great", "best" -> listOf("Точно в цель. Сильное продолжение.", "Лучший ход, держишь напряжение.")
            "excellent", "good" -> listOf("Аккуратный ход. Позиция в порядке.", "Годится. Следи за угрозами.")
            "inaccuracy" -> listOf("Неточность. Можно было сыграть строже.", "Чуть мимо. Я уже точу коготки.")
            "mistake" -> listOf("Ошибка. Инициатива уплывает.", "Не туда. Проверь висячие фигуры.")
            "miss" -> listOf("Шанс был прямо под носом.", "Рыбка уплыла. В следующий раз не зевай.")
            "blunder" -> listOf("Зевок. Подарок принят с удовольствием.", "Ой-ой, крупная потеря.")
            "hint" -> listOf("Зелёная стрелка покажет лучший вариант.", "Подсказка на доске, смотри внимательнее.")
            "win" -> listOf("Ты выиграл. Реванш будет жёстче.", "Победа твоя, мышка сегодня хитра.")
            "loss", "resign" -> listOf("Партия окончена. Загляни в разбор.", "Мур... Поражение учит лучше побед.")
            "draw" -> listOf("Ничья. В следующий раз дожимай.", "Боевой мир на доске.")
            else -> listOf("Продолжай, следи за центром.")
        }
        return list.firstOrNull { it !in recentShown } ?: list.random()
    }
}
