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

    // Цепочка запасных рабочих моделей (modelName to useInteractions)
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
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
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
                    appendLine("Твои прошлые реплики (не повторяйся дословно):")
                    recentDialogue.takeLast(3).forEach { appendLine("- $it") }
                    appendLine()
                }
                appendLine("Факты от шахматного движка Stockfish:")
                appendLine(factSummary)
                appendLine()
                append("Ответь в образе тренера (1-2 коротких предложения на русском, строго без эмодзи и без звёздочек):")
            }

            val apiText = callWithFallbackChain(
                primaryEndpoint = settings.apiEndpoint,
                primaryModel = settings.apiModel,
                apiKey = settings.apiKey,
                inputPrompt = prompt
            )

            if (!apiText.isNullOrBlank()) {
                val cleaned = sanitizeNoEmoji(apiText)
                if (cleaned.isNotBlank()) {
                    db.savePhraseToCache(
                        coachId = coach.id,
                        eventType = eventType,
                        phase = phase,
                        ecoCode = ecoCode,
                        text = cleaned
                    )
                    rememberShown(cleaned)
                    return@withContext CoachReply(cleaned, "API")
                }
            }
        }

        val cached = db.pickCachedPhrase(
            coachId = coach.id,
            eventType = eventType,
            phase = phase,
            ecoCode = ecoCode,
            recentTexts = recentShown.toList()
        )
        if (!cached.isNullOrBlank()) {
            rememberShown(cached)
            return@withContext CoachReply(cached, "CACHE")
        }

        val fb = pickFallbackPhrase(eventType)
        rememberShown(fb)
        CoachReply(fb, "FALLBACK")
    }

    suspend fun testConnection(
        endpoint: String,
        model: String,
        apiKey: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext (false to "Введите API-ключ")
        if (!isNetworkAvailable()) return@withContext (false to "Нет подключения к интернету")

        val testPrompt = "Ответь одной короткой фразой на русском от лица саркастичного котёнка-шахматиста без эмодзи."
        val targetModel = model.trim().ifBlank { "gemini-3.5-flash-lite" }

        val first = if (endpoint.contains("interactions", ignoreCase = true) && !targetModel.startsWith("gemma")) {
            callInteractions(endpoint, targetModel, apiKey, testPrompt)
        } else {
            callGenerateContent(targetModel, apiKey, testPrompt)
        }

        if (first.first && !first.second.isNullOrBlank()) {
            return@withContext (true to "[$targetModel] ${sanitizeNoEmoji(first.second!!)}")
        }

        // Пробуем второй формат для той же модели
        val second = if (endpoint.contains("interactions", ignoreCase = true) && !targetModel.startsWith("gemma")) {
            callGenerateContent(targetModel, apiKey, testPrompt)
        } else {
            callInteractions("https://generativelanguage.googleapis.com/v1beta/interactions", targetModel, apiKey, testPrompt)
        }

        if (second.first && !second.second.isNullOrBlank()) {
            return@withContext (true to "[$targetModel] ${sanitizeNoEmoji(second.second!!)}")
        }

        false to (first.second ?: second.second ?: "Не удалось получить ответ от API")
    }

    private fun callWithFallbackChain(
        primaryEndpoint: String,
        primaryModel: String,
        apiKey: String,
        inputPrompt: String
    ): String? {
        val tried = mutableSetOf<String>()
        val primary = primaryModel.trim().ifBlank { "gemini-3.5-flash-lite" }

        // 1. Пробуем основную модель
        tried.add(primary)
        val preferInteractions = primaryEndpoint.contains("interactions", ignoreCase = true) && !primary.startsWith("gemma")
        val p1 = if (preferInteractions) {
            callInteractions(primaryEndpoint, primary, apiKey, inputPrompt)
        } else {
            callGenerateContent(primary, apiKey, inputPrompt)
        }
        if (p1.first && !p1.second.isNullOrBlank()) return p1.second

        // 2. Проходим по цепочке проверенных запасных моделей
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

    private fun callInteractions(
        endpoint: String,
        model: String,
        apiKey: String,
        inputPrompt: String
    ): Pair<Boolean, String?> {
        val payload = JSONObject().apply {
            put("model", model)
            put("input", inputPrompt)
        }
        return executeJsonPost(endpoint.trim(), apiKey.trim(), payload.toString())
    }

    private fun callGenerateContent(
        model: String,
        apiKey: String,
        inputPrompt: String
    ): Pair<Boolean, String?> {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", inputPrompt))
                    )
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.85)
                    put("maxOutputTokens", 140)
                }
            )
        }
        return executeJsonPost(url, apiKey.trim(), payload.toString())
    }

    private fun executeJsonPost(url: String, apiKey: String, jsonBody: String): Pair<Boolean, String?> {
        return try {
            val req = Request.Builder()
                .url(url)
                .addHeader("Content-Type", "application/json")
                .addHeader("x-goog-api-key", apiKey)
                .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    false to "HTTP ${resp.code}: ${body.take(180)}"
                } else {
                    val extracted = extractTextFromJson(body)
                    if (!extracted.isNullOrBlank()) {
                        true to extracted
                    } else {
                        false to "Пустой ответ JSON"
                    }
                }
            }
        } catch (e: Exception) {
            false to "Сбой сети: ${e.message}"
        }
    }

    private fun extractTextFromJson(raw: String): String? {
        return try {
            val root = JSONObject(raw)

            root.optJSONArray("outputs")?.let { arr ->
                val texts = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val t = item.optString("text", "")
                    if (t.isNotBlank()) texts.add(t)
                    item.optJSONArray("content")?.let { cArr ->
                        for (j in 0 until cArr.length()) {
                            val ct = cArr.optJSONObject(j)?.optString("text", "").orEmpty()
                            if (ct.isNotBlank()) texts.add(ct)
                        }
                    }
                }
                if (texts.isNotEmpty()) return texts.joinToString(" ").trim()
            }

            root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.takeIf { it.isNotBlank() }
                ?.let { return it.trim() }

            root.optString("output_text").takeIf { it.isNotBlank() }?.let { return it.trim() }
            root.optString("text").takeIf { it.isNotBlank() }?.let { return it.trim() }

            findFirstTextRecursive(root)
        } catch (_: Exception) {
            null
        }
    }

    private fun findFirstTextRecursive(node: Any?): String? {
        when (node) {
            is JSONObject -> {
                val direct = node.optString("text", "")
                if (direct.isNotBlank()) return direct.trim()
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findFirstTextRecursive(node.opt(keys.next()))
                    if (!found.isNullOrBlank()) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findFirstTextRecursive(node.opt(i))
                    if (!found.isNullOrBlank()) return found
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
            val isEmojiOrSymbol = (cp in 0x1F000..0x1FAFF) ||
                (cp in 0x2600..0x27BF) ||
                (cp in 0xFE00..0xFE0F) ||
                cp == 0x200D
            if (!isEmojiOrSymbol) {
                sb.appendCodePoint(cp)
            }
            i += charCount
        }
        return sb.toString()
            .replace("**", "")
            .replace("*", "")
            .replace("`", "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(280)
    }

    private fun pickFallbackPhrase(eventType: String): String {
        val list = when (eventType) {
            "start" -> listOf(
                "Мур... Снова за доской. Посмотрим, чему ты научился с прошлого раза.",
                "Коготки наточены, фигуры расставлены. Делай первый ход, мышка."
            )
            "book" -> listOf(
                "Книжная теория. Зубрёжка похвальна, но скоро учебник закончится.",
                "Знакомый дебют. Посмотрим, что ты сделаешь, когда начнётся настоящая игра."
            )
            "brilliant" -> listOf(
                "Ого... Смелая жертва. Даже я на секунду перестал точить когти.",
                "Бриллиантовый ход. Признаю, это было красиво."
            )
            "great", "best" -> listOf(
                "Точно в цель. Почти так же чисто, как сходил бы я.",
                "Сильнейшее продолжение. Держишь напряжение, молодец."
            )
            "excellent", "good" -> listOf(
                "Неплохо. Ничего гениального, но позицию не испортил.",
                "Приемлемый ход. Продолжай следить за центром."
            )
            "inaccuracy" -> listOf(
                "Мелкая неточность. Противник сильнее уже бы этим воспользовался.",
                "Можно было точнее. Не расслабляй лапы."
            )
            "mistake" -> listOf(
                "Ошибка. Ты только что подарил инициативу на блюдечке.",
                "Мяу... Не туда. Посмотри на доску внимательнее, пока не поздно."
            )
            "miss" -> listOf(
                "Ты упустил отличный шанс закрыть партию. Обидно, правда?",
                "Рыбка сама плыла в лапы, а ты отвернулся."
            )
            "blunder" -> listOf(
                "Зевок. Больно смотреть на такую щедрость к сопернику.",
                "Мур-ха-ха... Вот это подарок. Проверь, какие фигуры остались без защиты."
            )
            "hint" -> listOf(
                "Подсказка на доске. Зелёная стрелка покажет выход, если сам не видишь.",
                "Ладно, покажу сильнейший ход. Но в следующий раз думай сам."
            )
            "win" -> listOf(
                "Победа за тобой. Неплохо, но в реванше я так просто не уступлю.",
                "Ты выиграл. Признаю, сегодня мышка оказалась хитрее кота."
            )
            "loss", "resign" -> listOf(
                "Партия окончена. Загляни в журнал разбора и найди, где всё пошло не так.",
                "Мур... Поражение — лучший учитель. Готов к реваншу?"
            )
            "draw" -> listOf(
                "Ничья. Боевой мир, но в следующий раз дожимай до мата.",
                "Равный исход. Никто не захотел ошибиться последним."
            )
            else -> listOf("Интересный ход. Продолжай следить за угрозами.")
        }
        return list.firstOrNull { it !in recentShown } ?: list.random()
    }
}
