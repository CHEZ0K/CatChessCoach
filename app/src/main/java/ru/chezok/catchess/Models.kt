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
    FORCED("FORCED", "Единственный", "good", 0xFF7F9E78, R.drawable.badge_good),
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

enum class BotMode(val code: String, val titleRu: String) {
    HUMANIZED("HUMANIZED", "Человечный (MultiPV)"),
    UCI_ELO("UCI_ELO", "Родной UCI_Elo"),
    SKILL_LEVEL("SKILL_LEVEL", "Skill Level (0-20)"),
    MAX("MAX", "Максимум (MAX)");

    companion object {
        fun fromCode(code: String): BotMode =
            entries.firstOrNull { it.code == code } ?: HUMANIZED
    }
}

data class CoachProfile(
    val id: Long = 1L,
    val name: String,
    val systemPrompt: String,
    val avatarUri: String? = null,
    val isDefault: Boolean = false
)

data class PvLine(
    val multiPv: Int = 1,
    val cpWhite: Int = 0,
    val mateWhite: Int? = null,
    val wdl: String = "",
    val pvUci: String = "",
    val depth: Int = 0
) {
    val firstMoveUci: String
        get() = pvUci.trim().split(" ").firstOrNull().orEmpty()
}

data class EngineEval(
    val scoreCpWhite: Int = 0,
    val mateWhite: Int? = null,
    val bestMoveUci: String = "",
    val pvUci: String = "",
    val depth: Int = 0,
    val wdl: String = "",
    val lines: List<PvLine> = emptyList()
) {
    val secondLine: PvLine?
        get() = lines.firstOrNull { it.multiPv == 2 }
}

data class MoveRecord(
    val id: Long = 0L,
    val gameId: Long = 0L,
    val ply: Int,
    val side: String,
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
    val coachSource: String,
    val coachId: Long,
    val depth: Int,
    val wdl: String = "",
    val pv2DiffWin: Double = 0.0,
    val seeSac: Int = 0
)

data class GameRecord(
    val id: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val playerColor: String = "W",
    val botElo: Int = 1200,
    val coachId: Long = 1L,
    val coachName: String = "Миттенс",
    val result: String = "*",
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
    val source: String
)

data class AppSettings(
    val showLegalMoves: Boolean = true,
    val showHintArrows: Boolean = false,
    val showThreatArrows: Boolean = false,
    val showEvalBar: Boolean = true,
    val showMoveComments: Boolean = true,
    val botMode: String = "HUMANIZED",
    val botElo: Int = 1200,
    val botUnlimited: Boolean = false,
    val botSkillLevel: Int = 6,
    val botDepth: Int = 10,
    val botMoveTimeMs: Int = 900,
    val botBookMaxPly: Int = 8,
    val botHumanNoise: Float = 1.0f,
    val playerSide: String = "WHITE",
    val engineThreads: Int = 4,
    val engineHashMb: Int = 256,
    val analysisDepth: Int = 13,
    val analysisMoveTimeMs: Int = 1200,
    val analysisMultiPv: Int = 2,
    val deterministicAnalysis: Boolean = true,
    val computeThreats: Boolean = true,
    val moveOverheadMs: Int = 30,
    val slowMover: Int = 100,
    val ponderEnabled: Boolean = false,
    val showWdl: Boolean = true,
    val syzygyPath: String = "",
    val syzygyProbeDepth: Int = 1,
    val syzygyProbeLimit: Int = 5,
    val customUciCommands: String = "",
    val boardTheme: String = "GLASS",
    val useExternalSkin: Boolean = true,
    val skinPieceCropSquare: Boolean = true,
    val coordLightHex: String = "#B9B9B9",
    val coordDarkHex: String = "#636363",
    val highlightHex: String = "#6D90A6",
    val backgroundUri: String? = null,
    val backgroundDim: Float = 0.25f,
    val activeCoachId: Long = 1L,
    val apiKey: String = "",
    val apiEndpoint: String = "https://generativelanguage.googleapis.com/v1beta/interactions",
    val apiModel: String = "gemini-3.5-flash-lite"
)

object DefaultCoachData {
    const val CAT_NAME = "Миттенс"
    val CAT_SYSTEM_PROMPT = """
        Ты — Миттенс, рыжий котёнок-гроссмейстер и шахматный тренер.
        Снаружи милый, внутри хладнокровный и язвительный гений.
        Жёсткие правила:
        1. Пиши строго на русском, ОДНО короткое предложение (не длиннее 105 символов).
        2. Строго без эмодзи, звёздочек и markdown.
        3. Никогда не путай игрока и себя: опирайся только на метки "ИГРОК" и "ТЫ (бот)" из фактов Stockfish.
        4. Хвали сухо и с кошачьей иронией, на ошибках коротко подкалывай и намекай на суть угрозы или лучшего хода.
    """.trimIndent()
}
