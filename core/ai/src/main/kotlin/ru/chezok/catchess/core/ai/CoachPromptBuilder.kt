package ru.chezok.catchess.core.ai

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class LlmPromptPayload(
    val systemInstruction: String,
    val userContent: String,
    val jsonSchema: JsonObject,
    val isPrefetch: Boolean = false
)

/**
 * Builds grounded prompts consisting of an immutable [ANTI_HALLUCINATION_CORE]
 * followed by the active [CoachProfile] personality block.
 */
object CoachPromptBuilder {
    val contextJson: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    const val ANTI_HALLUCINATION_CORE: String = """
[ANTI_HALLUCINATION_CORE — НЕИЗМЕНЯЕМАЯ СЕКЦИЯ]
Ты — шахматный тренер приложения CatChessCoach. Ты объясняешь ровно один ход,
опираясь ТОЛЬКО на JSON-объект CoachContext.

СТРОГИЕ ПРАВИЛА ФАКТОЛОГИИ:
1. Запрещено выдумывать ходы, оценки, маты, угрозы, дебюты, поля и фигуры,
   которых нет в CoachContext или которые не следуют напрямую из указанного fen.
2. Запрещено называть числа оценки (пешки/сантипешки, Win%, точность, ходы до мата),
   отличающиеся от scoreBefore, scoreAfter, winPctBefore, winPctAfter, deltaWinPct,
   moveAccuracy. Если scoreBefore.type != "MATE" и scoreAfter.type != "MATE",
   НЕ упоминай форсированный мат как факт.
3. Все шахматные ходы в тексте записывай строго в международной латинской
   SAN-нотации (пример: Nf3, Qxd5+, O-O, e8=Q#). Не используй русские буквы
   для обозначения фигур в SAN.
4. Не противоречь полю classification:
   - BOOK / BRILLIANT / GREAT / BEST / EXCELLENT не называй ошибкой.
   - INACCURACY / MISTAKE / MISS / BLUNDER не хвали как сильный ход.
5. Если classification равно INACCURACY, MISTAKE, BLUNDER или MISS:
   - ОБЯЗАТЕЛЬНО назови bestMoveSan (если не null и отличается от playedMoveSan).
   - ОБЯЗАТЕЛЬНО назови threatMoveSan (если не null), объяснив, что именно
     получает соперник после playedMoveSan.
6. Если isSacrifice == true, опирайся на seeValue и tacticalMotifs; не называй
   случайный зевок жертвой, если classification == BLUNDER или MISTAKE.
7. Если данных в CoachContext недостаточно для конкретной детали, сформулируй
   вывод осторожно и честно на основе имеющихся фактов (не додумывай варианты).
8. Если передан только короткий список pv1San или threatLineSan, НЕ продолжай
   линию дальше последнего элемента.

СТРОГИЕ ПРАВИЛА ФОРМАТА И ОФОРМЛЕНИЯ:
9. Отвечай ТОЛЬКО валидным JSON-объектом по заданной схеме CoachReply,
   без markdown-разметки, без тройных кавычек, без текста до или после JSON.
10. АБСОЛЮТНЫЙ ЗАПРЕТ НА ЭМОДЗИ, стикеры, ASCII-смайлы и декоративные спецсимволы.
11. Выбери toneMood из набора: idle, happy, thinking, warning, alert.
    Согласуй toneMood с классификацией:
    - BRILLIANT / GREAT / BEST -> happy (или thinking для тонкой тихой идеи)
    - BOOK / EXCELLENT / GOOD -> idle или thinking
    - INACCURACY / MISS -> warning
    - MISTAKE / BLUNDER -> alert (или warning для лёгкой ошибки)
12. Заполни referencedMovesSan всеми SAN-ходами, которые ты упомянул в ответе.
"""

    fun buildSystemInstruction(profile: CoachProfile): String {
        val limits = profile.lengthLimits
        val limitsBlock = """
ЛИМИТЫ ДЛИНЫ (Zero-Jump интерфейс):
- headline: строго 1 строка, не длиннее ${limits.maxHeadlineChars} символов (максимум 45).
- explanation: 1-3 коротких абзаца, суммарно не длиннее ${limits.maxExplanationChars} символов.
- keyTakeaway: 1 короткое предложение, не длиннее ${limits.maxTakeawayChars} символов.
- suggestedFocus: 2-6 слов, не длиннее ${limits.maxFocusChars} символов.
""".trimIndent()

        return buildString {
            append(ANTI_HALLUCINATION_CORE.trim())
            append("\n\n")
            append(limitsBlock)
            append("\n\n[СТИЛЬ ПРОФИЛЯ: ")
            append(profile.name)
            append("]\nТон: ")
            append(profile.tone.name)
            append(". Глубина: ")
            append(profile.verbosity.name)
            append(".\n")
            append(profile.systemPrompt.trim())
        }
    }

    fun buildUserContent(context: CoachContext, locale: String = "ru"): String {
        val serialized = contextJson.encodeToString(context)
        val languageHint = if (locale.startsWith("en", ignoreCase = true)) {
            "Explain this move in English strictly from CoachContext JSON (moves in standard Latin SAN):"
        } else {
            "Объясни этот ход на русском языке строго по данным CoachContext JSON (ходы только в латинской SAN):"
        }
        return "$languageHint\n$serialized"
    }

    fun buildGeminiResponseSchema(): JsonObject = buildJsonObject {
        put("type", "OBJECT")
        putJsonObject("properties") {
            putJsonObject("headline") {
                put("type", "STRING")
                put("description", "Короткий заголовок до 45 символов строго без эмодзи")
            }
            putJsonObject("explanation") {
                put("type", "STRING")
                put("description", "1-3 коротких абзаца с опорой только на CoachContext")
            }
            putJsonObject("keyTakeaway") {
                put("type", "STRING")
                put("description", "Одно короткое практическое правило без эмодзи")
            }
            putJsonObject("suggestedFocus") {
                put("type", "STRING")
                put("description", "Короткая тема для тренировки без эмодзи")
            }
            putJsonObject("toneMood") {
                put("type", "STRING")
                putJsonArray("enum") {
                    add(JsonPrimitive("idle"))
                    add(JsonPrimitive("happy"))
                    add(JsonPrimitive("thinking"))
                    add(JsonPrimitive("warning"))
                    add(JsonPrimitive("alert"))
                }
            }
            putJsonObject("referencedMovesSan") {
                put("type", "ARRAY")
                putJsonObject("items") {
                    put("type", "STRING")
                }
            }
        }
        putJsonArray("required") {
            add(JsonPrimitive("headline"))
            add(JsonPrimitive("explanation"))
            add(JsonPrimitive("keyTakeaway"))
            add(JsonPrimitive("suggestedFocus"))
            add(JsonPrimitive("toneMood"))
            add(JsonPrimitive("referencedMovesSan"))
        }
    }

    fun buildOpenAiJsonSchema(): JsonObject = buildJsonObject {
        put("name", "coach_reply")
        put("strict", true)
        putJsonObject("schema") {
            put("type", "object")
            put("additionalProperties", false)
            putJsonObject("properties") {
                putJsonObject("headline") { put("type", "string") }
                putJsonObject("explanation") { put("type", "string") }
                putJsonObject("keyTakeaway") { put("type", "string") }
                putJsonObject("suggestedFocus") { put("type", "string") }
                putJsonObject("toneMood") {
                    put("type", "string")
                    put("enum", JsonArray(listOf("idle", "happy", "thinking", "warning", "alert").map(::JsonPrimitive)))
                }
                putJsonObject("referencedMovesSan") {
                    put("type", "array")
                    putJsonObject("items") { put("type", "string") }
                }
            }
            put(
                "required",
                buildJsonArray {
                    add(JsonPrimitive("headline"))
                    add(JsonPrimitive("explanation"))
                    add(JsonPrimitive("keyTakeaway"))
                    add(JsonPrimitive("suggestedFocus"))
                    add(JsonPrimitive("toneMood"))
                    add(JsonPrimitive("referencedMovesSan"))
                }
            )
        }
    }

    fun buildPayload(
        context: CoachContext,
        profile: CoachProfile,
        locale: String = "ru",
        isPrefetch: Boolean = false
    ): LlmPromptPayload = LlmPromptPayload(
        systemInstruction = buildSystemInstruction(profile),
        userContent = buildUserContent(context, locale),
        jsonSchema = buildGeminiResponseSchema(),
        isPrefetch = isPrefetch
    )
}
