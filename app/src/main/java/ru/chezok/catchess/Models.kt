package ru.chezok.catchess

import androidx.annotation.DrawableRes

enum class MoveClass(
    val code: String,
    val titleRu: String,
    val eventTag: String,
    val colorHex: Long,
    @DrawableRes val badgeRes: Int
) {
    BOOK("BOOK", "Книжный ход", "book", 0xFFA88865, R.drawable.badge_book),
    BRILLIANT("BRILLIANT", "Бриллиантовый", "brilliant", 0xFF1BADA6, R.drawable.badge_brilliant),
    GREAT("GREAT", "Отличный", "great", 0xFF5C8BB0, R.drawable.badge_great),
    BEST("BEST", "Лучший", "best", 0xFF81B64C, R.drawable.badge_best),
    EXCELLENT("EXCELLENT", "Сильный", "excellent", 0xFF96BC4B, R.drawable.badge_excellent),
    GOOD("GOOD", "Хороший", "good", 0xFF7F9E78, R.drawable.badge_good),
    INACCURACY("INACCURACY", "Неточность", "inaccuracy", 0xFFF0C15C, R.drawable.badge_inaccuracy),
    MISTAKE("MISTAKE", "Ошибка", "mistake", 0xFFE58F2A, R.drawable.badge_mistake),
    MISS("MISS", "Упущенный шанс", "miss", 0xFFE05A47, R.drawable.badge_miss),
    BLUNDER("BLUNDER", "Зевок", "blunder", 0xFFCA3431, R.drawable.badge_blunder),
    NONE("NONE", "Ход", "good", 0xFF7F9E78, 0);

    companion object {
        fun fromCode(code: String): MoveClass =
            entries.firstOrNull { it.code == code } ?: NONE
    }
}

data class CoachProfile(
    val id: Long = 1L,
    val name: String,
    val systemPrompt: String,
    val avatarUri: String? = null,
    val isDefault: Boolean = false
)

data class EngineEval(
    val scoreCpWhite: Int = 0,
    val mateWhite: Int? = null,
    val bestMoveUci: String = "",
    val pvUci: String = "",
    val depth: Int = 0
)

data class MoveRecord(
    val id: Long = 0L,
    val gameId: Long = 0L,
    val ply: Int,
    val side: String, // "W" or "B"
    val uci: String,
    val san: String,
    val fenBefore: String,
    val fenAfter: String,
    val evalCpBefore: Int,
    val mateBefore: Int?,
    val evalCpAfter: Int,
    val mateAfter: Int?,
    val winProbBefore: Double,
    val winProbAfter: Double,
    val accuracy: Double,
    val moveClass: MoveClass,
    val bestMoveUci: String,
    val bestMoveSan: String,
    val threatMoveUci: String,
    val threatMoveSan: String,
    val openingEco: String,
    val openingName: String,
    val coachText: String,
    val coachSource: String, // "API", "CACHE", "FALLBACK", "NONE"
    val coachId: Long,
    val depth: Int
)

data class GameRecord(
    val id: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val playerColor: String = "W", // "W" or "B"
    val botElo: Int = 1200, // 0 = Максимум без лимита
    val coachId: Long = 1L,
    val coachName: String = "Миттенс",
    val result: String = "*", // "1-0", "0-1", "1/2-1/2", "*"
    val termination: String = "В процессе",
    val openingEco: String = "",
    val openingName: String = "",
    val whiteAccuracy: Double = 0.0,
    val blackAccuracy: Double = 0.0,
    val pgn: String = "",
    val movesCount: Int = 0,
    val moves: List<MoveRecord> = emptyList()
)

data class CachedPhrase(
    val id: Long = 0L,
    val coachId: Long,
    val eventType: String,
    val phase: String,
    val ecoCode: String,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long = 0L
)

data class CoachReply(
    val text: String,
    val source: String // "API", "CACHE", "FALLBACK"
)

data class AppSettings(
    val showLegalMoves: Boolean = true,
    val showHintArrows: Boolean = false,
    val showThreatArrows: Boolean = false,
    val showEvalBar: Boolean = true,
    val showMoveComments: Boolean = true,
    val botElo: Int = 1200,
    val botUnlimited: Boolean = false,
    val playerSide: String = "WHITE", // "WHITE", "BLACK", "RANDOM"
    val engineThreads: Int = 4,
    val engineHashMb: Int = 256,
    val analysisDepth: Int = 12,
    val boardTheme: String = "GLASS", // "GLASS", "CLASSIC", "WOOD", "DARK"
    val backgroundUri: String? = null,
    val backgroundDim: Float = 0.45f,
    val activeCoachId: Long = 1L,
    val apiKey: String = "",
    val apiEndpoint: String = "https://generativelanguage.googleapis.com/v1beta/interactions",
    val apiModel: String = "gemini-3.5-flash-lite"
)

object DefaultCoachData {
    const val CAT_NAME = "Миттенс"
    val CAT_SYSTEM_PROMPT = """
        Ты — Миттенс, рыжий котёнок-гроссмейстер и шахматный тренер.
        Снаружи ты выглядишь милым пушистым котёнком, но внутри ты хладнокровный, язвительный и немного жутковатый гений шахмат.
        Правила ответов:
        1. Пиши строго на русском языке, кратко: 1-2 живых предложения (не длиннее 220 символов).
        2. Строго без эмодзи и без markdown-разметки.
        3. Опирайся ТОЛЬКО на факты от движка Stockfish из входных данных. Не выдумывай несуществующие ходы и не противоречь оценке.
        4. Хвали сдержанно и с лёгкой кошачьей насмешкой, за ошибки и зевки подкалывай язвительно, но давай короткий полезный совет тренера (если указан лучший ход или угроза — упомяни суть по-человечески).
        5. Иногда вставляй короткие кошачьи обороты (мур, коготки, мышка, клубок), но без перебора.
    """.trimIndent()
}
