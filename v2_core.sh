#!/data/data/com.termux/files/usr/bin/bash
set -e

PKG_DIR="app/src/main/java/ru/chezok/catchess"
mkdir -p "$PKG_DIR"

# 1. Models.kt
cat << 'INNER' > "$PKG_DIR/Models.kt"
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
INNER

# 2. SkinLoader.kt
cat << 'INNER' > "$PKG_DIR/SkinLoader.kt"
package ru.chezok.catchess

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.github.bhlangonijr.chesslib.Piece
import java.io.File

data class SkinBundle(
    val pieces: Map<Piece, ImageBitmap> = emptyMap(),
    val board: ImageBitmap? = null,
    val background: ImageBitmap? = null,
    val coachAvatar: ImageBitmap? = null,
    val badges: Map<MoveClass, ImageBitmap> = emptyMap(),
    val rootPath: String = "",
    val statusText: String = "Встроенная графика"
)

object SkinLoader {

    private val pieceNames = listOf(
        Piece.WHITE_PAWN to "wp",
        Piece.WHITE_KNIGHT to "wn",
        Piece.WHITE_BISHOP to "wb",
        Piece.WHITE_ROOK to "wr",
        Piece.WHITE_QUEEN to "wq",
        Piece.WHITE_KING to "wk",
        Piece.BLACK_PAWN to "bp",
        Piece.BLACK_KNIGHT to "bn",
        Piece.BLACK_BISHOP to "bb",
        Piece.BLACK_ROOK to "br",
        Piece.BLACK_QUEEN to "bq",
        Piece.BLACK_KING to "bk"
    )

    fun load(context: Context, enabled: Boolean, cropSquare: Boolean): SkinBundle {
        if (!enabled) return SkinBundle(statusText = "Внешний скин отключён")

        val candidates = listOfNotNull(
            File(context.filesDir, "skin"),
            context.getExternalFilesDir("skin")
        )
        val dir = candidates.firstOrNull { it.exists() && it.isDirectory }
            ?: return SkinBundle(statusText = "Папка скина не найдена (${File(context.filesDir, "skin").absolutePath})")

        val piecesMap = mutableMapOf<Piece, ImageBitmap>()
        val piecesDir = File(dir, "pieces")
        for ((piece, code) in pieceNames) {
            val file = listOf(
                File(piecesDir, "$code.png"),
                File(piecesDir, "$code-mipmap.png"),
                File(piecesDir, "$code.webp"),
                File(dir, "$code.png"),
                File(dir, "$code-mipmap.png")
            ).firstOrNull { it.exists() && it.canRead() } ?: continue

            decodeBitmap(file, cropTopSquare = cropSquare, maxSize = 512)?.let {
                piecesMap[piece] = it.asImageBitmap()
            }
        }

        val boardFile = listOf("board.png", "board.webp", "board.jpg")
            .map { File(dir, it) }
            .firstOrNull { it.exists() && it.canRead() }
        val boardBmp = boardFile?.let { decodeBitmap(it, cropTopSquare = false, maxSize = 1024)?.asImageBitmap() }

        val bgFile = listOf("background.jpg", "background.png", "background.webp", "bg.jpg", "bg.png")
            .map { File(dir, it) }
            .firstOrNull { it.exists() && it.canRead() }
        val bgBmp = bgFile?.let { decodeBitmap(it, cropTopSquare = false, maxSize = 1920)?.asImageBitmap() }

        val coachFile = listOf("coach_cat.png", "coach_cat.webp", "coach.png", "mittens.png")
            .map { File(dir, it) }
            .firstOrNull { it.exists() && it.canRead() }
        val coachBmp = coachFile?.let { decodeBitmap(it, cropTopSquare = false, maxSize = 512)?.asImageBitmap() }

        val badgesMap = mutableMapOf<MoveClass, ImageBitmap>()
        val badgesDir = File(dir, "badges")
        if (badgesDir.exists()) {
            for (mc in MoveClass.entries) {
                if (mc == MoveClass.NONE) continue
                val f = listOf("${mc.eventTag}.png", "${mc.eventTag}.webp", "${mc.code.lowercase()}.png")
                    .map { File(badgesDir, it) }
                    .firstOrNull { it.exists() && it.canRead() } ?: continue
                decodeBitmap(f, cropTopSquare = false, maxSize = 128)?.let {
                    badgesMap[mc] = it.asImageBitmap()
                }
            }
        }

        val summary = buildString {
            append("Фигуры: ${piecesMap.size}/12")
            append(" | Доска: ${if (boardBmp != null) "да" else "нет"}")
            append(" | Фон: ${if (bgBmp != null) "да" else "нет"}")
            append(" | Котик: ${if (coachBmp != null) "файл" else "вектор"}")
            if (badgesMap.isNotEmpty()) append(" | Значки: ${badgesMap.size}")
        }

        return SkinBundle(
            pieces = piecesMap,
            board = boardBmp,
            background = bgBmp,
            coachAvatar = coachBmp,
            badges = badgesMap,
            rootPath = dir.absolutePath,
            statusText = summary
        )
    }

    private fun decodeBitmap(file: File, cropTopSquare: Boolean, maxSize: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            while (longest / sample > maxSize) sample *= 2

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            if (cropTopSquare && raw.height > raw.width && raw.width > 0) {
                // Mipmap-листы Chess.com (например 150x225): верхний квадрат width x width
                val cropped = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.width)
                if (cropped !== raw) raw.recycle()
                cropped
            } else {
                raw
            }
        } catch (_: Exception) {
            null
        }
    }
}
INNER

# 3. OpeningBook.kt (расширенная книга + выбор случайных книжных ходов для бота)
cat << 'INNER' > "$PKG_DIR/OpeningBook.kt"
package ru.chezok.catchess

data class OpeningMatch(
    val eco: String,
    val nameRu: String
)

object OpeningBook {
    private val entries: Map<String, OpeningMatch> = linkedMapOf(
        // 1. e4
        "e2e4" to OpeningMatch("B00", "Дебют королевской пешки"),
        "e2e4 e7e5" to OpeningMatch("C20", "Открытый дебют"),
        "e2e4 e7e5 g1f3" to OpeningMatch("C40", "Дебют королевского коня"),
        "e2e4 e7e5 g1f3 b8c6" to OpeningMatch("C44", "Партия коней"),
        "e2e4 e7e5 g1f3 b8c6 f1b5" to OpeningMatch("C60", "Испанская партия"),
        "e2e4 e7e5 g1f3 b8c6 f1b5 a7a6" to OpeningMatch("C70", "Испанская партия (защита Морфи)"),
        "e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6" to OpeningMatch("C78", "Испанская партия (Морфи)"),
        "e2e4 e7e5 g1f3 b8c6 f1b5 g8f6" to OpeningMatch("C65", "Испанская (Берлинская защита)"),
        "e2e4 e7e5 g1f3 b8c6 f1c4" to OpeningMatch("C50", "Итальянская партия"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5" to OpeningMatch("C50", "Итальянская (Тишайшая)"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5 c2c3" to OpeningMatch("C53", "Итальянская партия"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5 d2d3" to OpeningMatch("C50", "Итальянская (Giuoco Pianissimo)"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 g8f6" to OpeningMatch("C55", "Защита двух коней"),
        "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5 b2b4" to OpeningMatch("C51", "Гамбит Эванса"),
        "e2e4 e7e5 g1f3 b8c6 d2d4" to OpeningMatch("C45", "Шотландская партия"),
        "e2e4 e7e5 g1f3 b8c6 d2d4 e5d4 f3d4" to OpeningMatch("C45", "Шотландская партия"),
        "e2e4 e7e5 g1f3 b8c6 b1c3 g8f6" to OpeningMatch("C47", "Дебют четырёх коней"),
        "e2e4 e7e5 g1f3 g8f6" to OpeningMatch("C42", "Русская партия (Петрова)"),
        "e2e4 e7e5 g1f3 d7d6" to OpeningMatch("C41", "Защита Филидора"),
        "e2e4 e7e5 b1c3" to OpeningMatch("C25", "Венская партия"),
        "e2e4 e7e5 b1c3 g8f6" to OpeningMatch("C26", "Венская партия"),
        "e2e4 e7e5 f2f4" to OpeningMatch("C30", "Королевский гамбит"),
        "e2e4 e7e5 f2f4 e5f4" to OpeningMatch("C33", "Принятый королевский гамбит"),
        "e2e4 e7e5 f1c4" to OpeningMatch("C23", "Дебют слона"),
        "e2e4 e7e5 d2d4 e5d4 c2c3" to OpeningMatch("C21", "Северный гамбит"),

        // Сицилианская защита
        "e2e4 c7c5" to OpeningMatch("B20", "Сицилианская защита"),
        "e2e4 c7c5 g1f3" to OpeningMatch("B27", "Сицилианская защита"),
        "e2e4 c7c5 g1f3 d7d6" to OpeningMatch("B50", "Сицилианская защита"),
        "e2e4 c7c5 g1f3 d7d6 d2d4 c5d4 f3d4 g8f6 b1c3" to OpeningMatch("B56", "Открытая сицилианская"),
        "e2e4 c7c5 g1f3 d7d6 d2d4 c5d4 f3d4 g8f6 b1c3 a7a6" to OpeningMatch("B90", "Сицилианская (Найдорф)"),
        "e2e4 c7c5 g1f3 d7d6 d2d4 c5d4 f3d4 g8f6 b1c3 g7g6" to OpeningMatch("B70", "Сицилианская (Дракон)"),
        "e2e4 c7c5 g1f3 b8c6" to OpeningMatch("B30", "Сицилианская защита"),
        "e2e4 c7c5 g1f3 b8c6 d2d4 c5d4 f3d4" to OpeningMatch("B32", "Открытая сицилианская"),
        "e2e4 c7c5 g1f3 e7e6" to OpeningMatch("B40", "Сицилианская (Паульсен)"),
        "e2e4 c7c5 g1f3 e7e6 d2d4 c5d4 f3d4" to OpeningMatch("B40", "Открытая сицилианская"),
        "e2e4 c7c5 c2c3" to OpeningMatch("B22", "Сицилианская (Алапин)"),
        "e2e4 c7c5 b1c3" to OpeningMatch("B23", "Закрытая сицилианская"),
        "e2e4 c7c5 d2d4 c5d4 c2c3" to OpeningMatch("B21", "Гамбит Морра"),

        // Французская и Каро-Канн
        "e2e4 e7e6" to OpeningMatch("C00", "Французская защита"),
        "e2e4 e7e6 d2d4" to OpeningMatch("C00", "Французская защита"),
        "e2e4 e7e6 d2d4 d7d5" to OpeningMatch("C00", "Французская защита"),
        "e2e4 e7e6 d2d4 d7d5 e4e5" to OpeningMatch("C02", "Французская (закрытый вариант)"),
        "e2e4 e7e6 d2d4 d7d5 e4d5 e6d5" to OpeningMatch("C01", "Французская (разменный)"),
        "e2e4 e7e6 d2d4 d7d5 b1c3" to OpeningMatch("C10", "Французская (классика)"),
        "e2e4 e7e6 d2d4 d7d5 b1d2" to OpeningMatch("C03", "Французская (Тарраш)"),
        "e2e4 c7c6" to OpeningMatch("B10", "Защита Каро-Канн"),
        "e2e4 c7c6 d2d4" to OpeningMatch("B10", "Защита Каро-Канн"),
        "e2e4 c7c6 d2d4 d7d5" to OpeningMatch("B12", "Защита Каро-Канн"),
        "e2e4 c7c6 d2d4 d7d5 e4e5" to OpeningMatch("B12", "Каро-Канн (закрытый)"),
        "e2e4 c7c6 d2d4 d7d5 e4d5 c6d5" to OpeningMatch("B13", "Каро-Канн (разменный)"),
        "e2e4 c7c6 d2d4 d7d5 b1c3 d5e4 c3e4" to OpeningMatch("B15", "Каро-Канн (классический)"),
        "e2e4 c7c6 d2d4 d7d5 b1c3 d5e4 c3e4 c8f5" to OpeningMatch("B18", "Каро-Канн (классика)"),
        "e2e4 c7c6 b1c3 d7d5" to OpeningMatch("B10", "Защита Каро-Канн"),

        // Прочие ответы на 1. e4
        "e2e4 d7d5" to OpeningMatch("B01", "Скандинавская защита"),
        "e2e4 d7d5 e4d5 d8d5" to OpeningMatch("B01", "Скандинавская защита"),
        "e2e4 d7d5 e4d5 g8f6" to OpeningMatch("B01", "Скандинавская (современная)"),
        "e2e4 g8f6" to OpeningMatch("B02", "Защита Алехина"),
        "e2e4 d7d6" to OpeningMatch("B07", "Защита Пирца-Уфимцева"),
        "e2e4 d7d6 d2d4 g8f6 b1c3 g7g6" to OpeningMatch("B07", "Защита Пирца-Уфимцева"),
        "e2e4 g7g6" to OpeningMatch("B06", "Современная защита"),

        // 1. d4
        "d2d4" to OpeningMatch("A40", "Дебют ферзевой пешки"),
        "d2d4 d7d5" to OpeningMatch("D00", "Закрытый дебют"),
        "d2d4 d7d5 c2c4" to OpeningMatch("D06", "Ферзевый гамбит"),
        "d2d4 d7d5 c2c4 e7e6" to OpeningMatch("D30", "Отказанный ферзевый гамбит"),
        "d2d4 d7d5 c2c4 e7e6 b1c3 g8f6" to OpeningMatch("D35", "Отказанный ферзевый гамбит"),
        "d2d4 d7d5 c2c4 d5c4" to OpeningMatch("D20", "Принятый ферзевый гамбит"),
        "d2d4 d7d5 c2c4 c7c6" to OpeningMatch("D10", "Славянская защита"),
        "d2d4 d7d5 g1f3 g8f6 c1f4" to OpeningMatch("D02", "Лондонская система"),
        "d2d4 d7d5 c1f4" to OpeningMatch("D00", "Лондонская система"),
        "d2d4 g8f6 c1f4" to OpeningMatch("A45", "Лондонская система"),
        "d2d4 g8f6" to OpeningMatch("A45", "Индийская защита"),
        "d2d4 g8f6 c2c4" to OpeningMatch("A50", "Индийские начала"),
        "d2d4 g8f6 c2c4 g7g6" to OpeningMatch("E60", "Староиндийская защита"),
        "d2d4 g8f6 c2c4 g7g6 b1c3 f8g7" to OpeningMatch("E60", "Староиндийская защита"),
        "d2d4 g8f6 c2c4 g7g6 b1c3 d7d5" to OpeningMatch("D80", "Защита Грюнфельда"),
        "d2d4 g8f6 c2c4 e7e6" to OpeningMatch("E00", "Новоиндийская / Нимцович"),
        "d2d4 g8f6 c2c4 e7e6 b1c3 f8b4" to OpeningMatch("E20", "Защита Нимцовича"),
        "d2d4 g8f6 c2c4 e7e6 g1f3 b7b6" to OpeningMatch("E12", "Новоиндийская защита"),
        "d2d4 g8f6 c2c4 e7e6 g2g3" to OpeningMatch("E01", "Каталонское начало"),
        "d2d4 g8f6 c2c4 c7c5 d4d5" to OpeningMatch("A60", "Защита Бенони"),
        "d2d4 f7f5" to OpeningMatch("A80", "Голландская защита"),

        // Фланговые дебюты
        "c2c4" to OpeningMatch("A10", "Английское начало"),
        "c2c4 e7e5" to OpeningMatch("A20", "Английское начало"),
        "c2c4 c7c5" to OpeningMatch("A30", "Симметричное английское"),
        "g1f3" to OpeningMatch("A04", "Дебют Рети"),
        "g1f3 d7d5 c2c4" to OpeningMatch("A09", "Дебют Рети"),
        "f2f4" to OpeningMatch("A02", "Дебют Бёрда"),
        "b2b3" to OpeningMatch("A01", "Дебют Ларсена")
    )

    fun exactMatch(uciHistory: List<String>): OpeningMatch? {
        if (uciHistory.isEmpty() || uciHistory.size > 16) return null
        return entries[uciHistory.joinToString(" ")]
    }

    fun latestMatch(uciHistory: List<String>): OpeningMatch? {
        val maxLen = minOf(uciHistory.size, 16)
        for (len in maxLen downTo 1) {
            val hit = entries[uciHistory.subList(0, len).joinToString(" ")]
            if (hit != null) return hit
        }
        return null
    }

    fun bookCandidates(uciHistory: List<String>): List<String> {
        if (uciHistory.size >= 16) return emptyList()
        val prefix = if (uciHistory.isEmpty()) "" else uciHistory.joinToString(" ") + " "
        val targetCount = uciHistory.size + 1
        return entries.keys.mapNotNull { key ->
            if (prefix.isEmpty()) {
                val parts = key.split(" ")
                if (parts.size == 1) parts[0] else null
            } else if (key.startsWith(prefix)) {
                val parts = key.split(" ")
                if (parts.size == targetCount) parts.last() else null
            } else null
        }.distinct()
    }
}
INNER

# 4. MoveAnalyzer.kt (SEE + MultiPV-классификация + гармоническое среднее точности)
cat << 'INNER' > "$PKG_DIR/MoveAnalyzer.kt"
package ru.chezok.catchess

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import com.github.bhlangonijr.chesslib.PieceType
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.Square
import com.github.bhlangonijr.chesslib.move.Move
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp

data class ClassificationResult(
    val moveClass: MoveClass,
    val pv2DiffWin: Double,
    val seeSac: Int
)

object MoveAnalyzer {

    fun normalizeFen(fen: String): String {
        val parts = fen.trim().split(" ")
        return if (parts.size >= 4) parts.subList(0, 4).joinToString(" ") else fen.trim()
    }

    fun cpToWinPercentWhite(cpWhite: Int, mateWhite: Int?): Double {
        if (mateWhite != null) {
            return if (mateWhite > 0) 100.0 else 0.0
        }
        val clamped = cpWhite.coerceIn(-1200, 1200)
        val raw = 50.0 + 50.0 * (2.0 / (1.0 + exp(-0.00368208 * clamped)) - 1.0)
        return raw.coerceIn(0.0, 100.0)
    }

    fun winPercentForSide(cpWhite: Int, mateWhite: Int?, side: String): Double {
        val whitePct = cpToWinPercentWhite(cpWhite, mateWhite)
        return if (side == "W") whitePct else (100.0 - whitePct)
    }

    fun winPercentForClassification(cpWhite: Int, mateWhite: Int?, side: String): Double {
        if (mateWhite != null) {
            val isWhiteMate = mateWhite > 0
            val sideWinning = (side == "W" && isWhiteMate) || (side == "B" && !isWhiteMate)
            val dist = abs(mateWhite).coerceIn(1, 30)
            return if (sideWinning) 100.0 - dist * 0.05 else dist * 0.05
        }
        return winPercentForSide(cpWhite, null, side)
    }

    fun moveAccuracy(winBeforeMover: Double, winAfterMover: Double): Double {
        val loss = (winBeforeMover - winAfterMover).coerceAtLeast(0.0)
        val acc = 103.1668 * exp(-0.04354 * loss) - 3.1669
        return acc.coerceIn(0.0, 100.0)
    }

    /** Точность партии (среднее между арифметическим и гармоническим — ближе к Lichess) */
    fun computeGameAccuracy(accuracies: List<Double>): Double {
        if (accuracies.isEmpty()) return 0.0
        val safe = accuracies.map { it.coerceIn(1.0, 100.0) }
        val arith = safe.average()
        val harm = safe.size / safe.sumOf { 1.0 / it }
        return ((arith + harm) / 2.0).coerceIn(0.0, 100.0)
    }

    fun formatEval(cpWhite: Int, mateWhite: Int?): String {
        if (mateWhite != null) {
            return if (mateWhite > 0) "M$mateWhite" else "-M${abs(mateWhite)}"
        }
        val pawns = cpWhite / 100.0
        val sign = if (pawns >= 0) "+" else ""
        return String.format(Locale.US, "%s%.2f", sign, pawns)
    }

    fun formatEvalForSide(cpWhite: Int, mateWhite: Int?, perspectiveSide: String): String {
        val cp = if (perspectiveSide == "W") cpWhite else -cpWhite
        val mate = mateWhite?.let { if (perspectiveSide == "W") it else -it }
        return formatEval(cp, mate)
    }

    fun detectPhase(fen: String, ply: Int): String {
        if (ply <= 12) return "opening"
        val placement = fen.substringBefore(" ")
        var material = 0
        for (c in placement) {
            material += when (c.lowercaseChar()) {
                'q' -> 9
                'r' -> 5
                'b', 'n' -> 3
                else -> 0
            }
        }
        return if (material <= 24) "endgame" else "middlegame"
    }

    fun pieceValue(type: PieceType): Int = when (type) {
        PieceType.PAWN -> 1
        PieceType.KNIGHT, PieceType.BISHOP -> 3
        PieceType.ROOK -> 5
        PieceType.QUEEN -> 9
        PieceType.KING -> 100
        else -> 0
    }

    fun materialForSide(board: Board, side: Side): Int {
        var total = 0
        for (sq in Square.entries) {
            if (sq == Square.NONE) continue
            val p = board.getPiece(sq)
            if (p == Piece.NONE || p.pieceSide != side || p.pieceType == PieceType.KING) continue
            total += pieceValue(p.pieceType)
        }
        return total
    }

    /**
     * Static Exchange Evaluation (SEE) поверх легальных ходов chesslib:
     * считает чистый материальный выигрыш ходящей стороны при оптимальных взятиях на targetSq.
     */
    fun seeGain(board: Board, targetSq: Square, depth: Int = 6): Int {
        if (depth <= 0 || targetSq == Square.NONE) return 0
        val targetPiece = board.getPiece(targetSq)
        if (targetPiece == Piece.NONE || targetPiece.pieceType == PieceType.KING) return 0

        val captures = try {
            board.legalMoves().filter { it.to == targetSq }
        } catch (_: Exception) {
            return 0
        }
        if (captures.isEmpty()) return 0

        val lva = captures.minByOrNull { pieceValue(board.getPiece(it.from).pieceType) } ?: return 0
        val gain = pieceValue(targetPiece.pieceType)

        val promoBonus = if (lva.promotion != Piece.NONE) {
            pieceValue(lva.promotion.pieceType) - 1
        } else 0

        val next = board.clone()
        return try {
            next.doMove(lva)
            val replyGain = seeGain(next, targetSq, depth - 1)
            (gain + promoBonus - replyGain).coerceAtLeast(0)
        } catch (_: Exception) {
            0
        }
    }

    /** Вычисляет SEE на клетке с точки зрения соперника на произвольной доске */
    private fun opponentSeeOnSquareIfTheirTurn(board: Board, targetSq: Square): Int {
        val parts = board.fen.split(" ").toMutableList()
        if (parts.size < 4) return 0
        parts[1] = if (parts[1] == "w") "b" else "w"
        parts[3] = "-"
        val flipped = Board()
        return try {
            flipped.loadFromFen(parts.joinToString(" "))
            if (flipped.isKingAttacked) 0 else seeGain(flipped, targetSq)
        } catch (_: Exception) {
            0
        }
    }

    fun classifyMoveDetailed(
        isBook: Boolean,
        playedUci: String,
        evalBefore: EngineEval,
        evalAfter: EngineEval,
        boardBefore: Board,
        boardAfter: Board,
        moverSide: Side
    ): ClassificationResult {
        val sideStr = if (moverSide == Side.WHITE) "W" else "B"
        val bestUci = evalBefore.bestMoveUci
        val winBefore = winPercentForClassification(evalBefore.scoreCpWhite, evalBefore.mateWhite, sideStr)
        val winAfter = winPercentForClassification(evalAfter.scoreCpWhite, evalAfter.mateWhite, sideStr)
        val loss = (winBefore - winAfter).coerceAtLeast(0.0)

        val secondLine = evalBefore.secondLine
        val pv2DiffWin = if (secondLine != null) {
            val pv1Win = winPercentForClassification(evalBefore.scoreCpWhite, evalBefore.mateWhite, sideStr)
            val pv2Win = winPercentForClassification(secondLine.cpWhite, secondLine.mateWhite, sideStr)
            (pv1Win - pv2Win).coerceAtLeast(0.0)
        } else 0.0

        val legalCount = try { boardBefore.legalMoves().size } catch (_: Exception) { 2 }

        if (isBook && loss <= 5.5) {
            return ClassificationResult(MoveClass.BOOK, pv2DiffWin, 0)
        }
        if (legalCount <= 1) {
            return ClassificationResult(MoveClass.FORCED, pv2DiffWin, 0)
        }

        val isBest = bestUci.isNotBlank() && playedUci.equals(bestUci, ignoreCase = true)

        // Расчёт реальной жертвы через SEE
        val destSq = runCatching { Square.valueOf(playedUci.substring(2, 4).uppercase()) }.getOrDefault(Square.NONE)
        val movedPieceAfter = if (destSq != Square.NONE) boardAfter.getPiece(destSq) else Piece.NONE

        val matDiffBefore = materialForSide(boardBefore, moverSide) - materialForSide(boardBefore, moverSide.flip())
        val matDiffAfter = materialForSide(boardAfter, moverSide) - materialForSide(boardAfter, moverSide.flip())
        val capturedImmediate = matDiffAfter - matDiffBefore

        // 1) Прямая жертва фигуры на клетке назначения
        val oppSeeAtDest = if (destSq != Square.NONE) seeGain(boardAfter, destSq) else 0
        val netDestSac = (matDiffAfter - oppSeeAtDest) - matDiffBefore

        // 2) Косвенная жертва (оставление другой своей фигуры >= 3 под чистым боем)
        var worstOtherNewSac = 0
        if (netDestSac > -2 && (isBest || loss <= 1.2) && winBefore in 25.0..82.0) {
            for (sq in Square.entries) {
                if (sq == Square.NONE || sq == destSq) continue
                val pAfter = boardAfter.getPiece(sq)
                if (pAfter == Piece.NONE || pAfter.pieceSide != moverSide) continue
                if (pieceValue(pAfter.pieceType) < 3) continue
                val gainAfter = seeGain(boardAfter, sq)
                if (gainAfter >= 3) {
                    val gainBefore = if (boardBefore.getPiece(sq) == pAfter) {
                        opponentSeeOnSquareIfTheirTurn(boardBefore, sq)
                    } else 0
                    val extraHanging = gainAfter - gainBefore
                    if (extraHanging >= 2) {
                        worstOtherNewSac = maxOf(worstOtherNewSac, extraHanging)
                    }
                }
            }
        }

        val seeSacDelta = if (netDestSac <= -2) netDestSac else -worstOtherNewSac
        val isRealPieceSac = (netDestSac <= -2 && pieceValue(movedPieceAfter.pieceType) >= 3) ||
            (worstOtherNewSac >= 2)

        // Бриллиантовый: ТОЛЬКО реальная жертва (SEE <= -2), топовый ход, не в уже выигранной/проигранной позиции
        if (isRealPieceSac &&
            (isBest || loss <= 0.9) &&
            capturedImmediate <= 1 &&
            winBefore in 25.0..82.0 &&
            winAfter >= 52.0 &&
            !boardBefore.isKingAttacked
        ) {
            return ClassificationResult(MoveClass.BRILLIANT, pv2DiffWin, seeSacDelta)
        }

        // Отличный (!): единственный сильный ход (большой отрыв PV1 от PV2)
        if ((isBest || loss <= 1.2) && pv2DiffWin >= 12.0 && winAfter >= 40.0) {
            return ClassificationResult(MoveClass.GREAT, pv2DiffWin, seeSacDelta)
        }

        if (isBest || loss <= 0.6) {
            return ClassificationResult(MoveClass.BEST, pv2DiffWin, seeSacDelta)
        }
        if (loss <= 2.2) {
            return ClassificationResult(MoveClass.EXCELLENT, pv2DiffWin, seeSacDelta)
        }
        if (loss <= 5.2) {
            return ClassificationResult(MoveClass.GOOD, pv2DiffWin, seeSacDelta)
        }

        // Упущенный шанс (Miss): был явный выигрыш, но упустил его без падения в проигрыш
        if (winBefore >= 75.0 && loss >= 15.0 && winAfter >= 45.0) {
            return ClassificationResult(MoveClass.MISS, pv2DiffWin, seeSacDelta)
        }

        if (loss <= 10.5) return ClassificationResult(MoveClass.INACCURACY, pv2DiffWin, seeSacDelta)
        if (loss <= 20.0) return ClassificationResult(MoveClass.MISTAKE, pv2DiffWin, seeSacDelta)
        return ClassificationResult(MoveClass.BLUNDER, pv2DiffWin, seeSacDelta)
    }

    fun uciToMove(board: Board, uci: String): Move? {
        if (uci.length < 4) return null
        return try {
            val from = Square.valueOf(uci.substring(0, 2).uppercase())
            val to = Square.valueOf(uci.substring(2, 4).uppercase())
            val promo = if (uci.length >= 5) {
                val isWhite = board.sideToMove == Side.WHITE
                when (uci[4].lowercaseChar()) {
                    'q' -> if (isWhite) Piece.WHITE_QUEEN else Piece.BLACK_QUEEN
                    'r' -> if (isWhite) Piece.WHITE_ROOK else Piece.BLACK_ROOK
                    'b' -> if (isWhite) Piece.WHITE_BISHOP else Piece.BLACK_BISHOP
                    'n' -> if (isWhite) Piece.WHITE_KNIGHT else Piece.BLACK_KNIGHT
                    else -> Piece.NONE
                }
            } else Piece.NONE

            val candidate = if (promo == Piece.NONE) Move(from, to) else Move(from, to, promo)
            board.legalMoves().firstOrNull { it == candidate }
        } catch (_: Exception) {
            null
        }
    }

    fun uciToSan(fenBefore: String, uci: String): String {
        if (uci.length < 4) return ""
        val board = Board()
        return try {
            board.loadFromFen(fenBefore)
            val move = uciToMove(board, uci) ?: return uci
            moveToSan(board, move)
        } catch (_: Exception) {
            uci
        }
    }

    fun moveToSan(boardBefore: Board, move: Move): String {
        val piece = boardBefore.getPiece(move.from)
        val target = boardBefore.getPiece(move.to)
        val fromStr = move.from.name.lowercase()
        val toStr = move.to.name.lowercase()
        val sb = StringBuilder()

        if (piece.pieceType == PieceType.KING && abs(move.from.file.ordinal - move.to.file.ordinal) == 2) {
            sb.append(if (move.to.file.ordinal > move.from.file.ordinal) "O-O" else "O-O-O")
        } else {
            val isCapture = target != Piece.NONE ||
                (piece.pieceType == PieceType.PAWN && move.from.file != move.to.file)
            val letter = when (piece.pieceType) {
                PieceType.KING -> "K"
                PieceType.QUEEN -> "Q"
                PieceType.ROOK -> "R"
                PieceType.BISHOP -> "B"
                PieceType.KNIGHT -> "N"
                else -> ""
            }
            if (letter.isNotEmpty()) {
                sb.append(letter)
                val others = boardBefore.legalMoves().filter { other ->
                    other != move && other.to == move.to && boardBefore.getPiece(other.from) == piece
                }
                if (others.isNotEmpty()) {
                    val sameFile = others.any { it.from.file == move.from.file }
                    val sameRank = others.any { it.from.rank == move.from.rank }
                    when {
                        !sameFile -> sb.append(fromStr[0])
                        !sameRank -> sb.append(fromStr[1])
                        else -> sb.append(fromStr)
                    }
                }
            } else if (isCapture) {
                sb.append(fromStr[0])
            }
            if (isCapture) sb.append("x")
            sb.append(toStr)
            if (move.promotion != Piece.NONE) {
                val promoChar = when (move.promotion.pieceType) {
                    PieceType.QUEEN -> "Q"
                    PieceType.ROOK -> "R"
                    PieceType.BISHOP -> "B"
                    PieceType.KNIGHT -> "N"
                    else -> "Q"
                }
                sb.append("=").append(promoChar)
            }
        }

        val after = boardBefore.clone()
        after.doMove(move)
        when {
            after.isMated -> sb.append("#")
            after.isKingAttacked -> sb.append("+")
        }
        return sb.toString()
    }

    fun buildPgn(game: GameRecord): String {
        val dateStr = SimpleDateFormat("yyyy.MM.dd", Locale.US).format(Date(game.createdAt))
        val whiteName = if (game.playerColor == "W") "Player" else "${game.coachName} (${if (game.botElo == 0) "MAX" else game.botElo})"
        val blackName = if (game.playerColor == "B") "Player" else "${game.coachName} (${if (game.botElo == 0) "MAX" else game.botElo})"

        val header = StringBuilder()
        header.append("[Event \"CatChess Coach Game\"]\n")
        header.append("[Date \"$dateStr\"]\n")
        header.append("[White \"$whiteName\"]\n")
        header.append("[Black \"$blackName\"]\n")
        header.append("[Result \"${game.result}\"]\n")
        if (game.openingEco.isNotBlank()) header.append("[ECO \"${game.openingEco}\"]\n")
        if (game.openingName.isNotBlank()) header.append("[Opening \"${game.openingName}\"]\n")
        header.append("\n")

        val movesPart = StringBuilder()
        game.moves.forEachIndexed { idx, rec ->
            if (idx % 2 == 0) movesPart.append("${idx / 2 + 1}. ")
            movesPart.append(rec.san)
            if (rec.coachText.isNotBlank()) {
                movesPart.append(" { ${rec.coachText.replace("{", "(").replace("}", ")")} }")
            }
            movesPart.append(" ")
        }
        movesPart.append(game.result)
        return header.append(movesPart).toString().trim()
    }
}
INNER

# 5. StockfishEngine.kt (детерминированный MultiPV + FEN LRU-кэш + Humanized bot + все UCI опции)
cat << 'INNER' > "$PKG_DIR/StockfishEngine.kt"
package ru.chezok.catchess

import android.content.Context
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import com.github.bhlangonijr.chesslib.PieceType
import com.github.bhlangonijr.chesslib.Square
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random

class StockfishEngine(private val context: Context) {

    private val mutex = Mutex()
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null

    private var appliedThreads = -1
    private var appliedHash = -1
    private var appliedOverhead = -1
    private var appliedSlowMover = -1
    private var appliedPonder = false
    private var appliedShowWdl = false
    private var appliedSyzygy = ""
    private var appliedCustomUci = ""

    // LRU-кэш по нормализованному FEN: гарантирует одинаковые подсказки и оценки
    private val evalCache = object : LinkedHashMap<String, EngineEval>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EngineEval>?): Boolean =
            size > 256
    }

    @Volatile
    var engineStatus: String = "Не запущен"
        private set

    private fun binaryPath(): File = File(context.applicationInfo.nativeLibraryDir, "libstockfish.so")

    suspend fun ensureStarted(settings: AppSettings): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (process?.isAlive == true) {
                applyOptionsLocked(settings)
                return@withLock true
            }
            startLocked(settings)
        }
    }

    private fun startLocked(settings: AppSettings): Boolean {
        val bin = binaryPath()
        if (!bin.exists()) {
            engineStatus = "Бинарник Stockfish не найден"
            return false
        }
        return try {
            val pb = ProcessBuilder(bin.absolutePath)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            process = proc
            writer = BufferedWriter(OutputStreamWriter(proc.outputStream))
            reader = BufferedReader(InputStreamReader(proc.inputStream))

            sendLocked("uci")
            readUntilLocked("uciok")
            resetAppliedTracking()
            applyOptionsLocked(settings)
            engineStatus = "Stockfish готов"
            true
        } catch (e: Exception) {
            engineStatus = "Ошибка запуска: ${e.message}"
            destroyLocked()
            false
        }
    }

    private fun resetAppliedTracking() {
        appliedThreads = -1
        appliedHash = -1
        appliedOverhead = -1
        appliedSlowMover = -1
        appliedSyzygy = "__INIT__"
        appliedCustomUci = "__INIT__"
    }

    private fun applyOptionsLocked(s: AppSettings, overrideThreads: Int? = null) {
        var changed = false
        val threads = (overrideThreads ?: s.engineThreads).coerceIn(1, 8)
        val hash = s.engineHashMb.coerceIn(16, 2048)
        val overhead = s.moveOverheadMs.coerceIn(0, 500)
        val slowMover = s.slowMover.coerceIn(10, 1000)

        if (threads != appliedThreads) {
            sendLocked("setoption name Threads value $threads")
            appliedThreads = threads
            changed = true
        }
        if (hash != appliedHash) {
            sendLocked("setoption name Hash value $hash")
            appliedHash = hash
            changed = true
        }
        if (overhead != appliedOverhead) {
            sendLocked("setoption name Move Overhead value $overhead")
            appliedOverhead = overhead
            changed = true
        }
        if (slowMover != appliedSlowMover) {
            sendLocked("setoption name Slow Mover value $slowMover")
            appliedSlowMover = slowMover
            changed = true
        }
        if (s.ponderEnabled != appliedPonder) {
            sendLocked("setoption name Ponder value ${if (s.ponderEnabled) "true" else "false"}")
            appliedPonder = s.ponderEnabled
            changed = true
        }
        if (s.showWdl != appliedShowWdl) {
            sendLocked("setoption name UCI_ShowWDL value ${if (s.showWdl) "true" else "false"}")
            appliedShowWdl = s.showWdl
            changed = true
        }
        val syz = s.syzygyPath.trim()
        if (syz != appliedSyzygy) {
            if (syz.isNotBlank() && File(syz).exists()) {
                sendLocked("setoption name SyzygyPath value $syz")
                sendLocked("setoption name SyzygyProbeDepth value ${s.syzygyProbeDepth.coerceIn(1, 100)}")
                sendLocked("setoption name SyzygyProbeLimit value ${s.syzygyProbeLimit.coerceIn(0, 7)}")
            }
            appliedSyzygy = syz
            changed = true
        }
        val custom = s.customUciCommands.trim()
        if (custom != appliedCustomUci) {
            custom.lines()
                .map { it.trim() }
                .filter { it.startsWith("setoption ", ignoreCase = true) }
                .forEach { sendLocked(it) }
            appliedCustomUci = custom
            changed = true
        }
        if (changed) {
            sendLocked("isready")
            readUntilLocked("readyok")
        }
    }

    suspend fun newGame() = withContext(Dispatchers.IO) {
        mutex.withLock {
            evalCache.clear()
            if (process?.isAlive == true) {
                sendLocked("ucinewgame")
                sendLocked("isready")
                readUntilLocked("readyok")
            }
        }
    }

    suspend fun analyzePosition(
        fen: String,
        settings: AppSettings,
        depthOverride: Int? = null,
        multiPvOverride: Int? = null,
        bypassCache: Boolean = false
    ): EngineEval = withContext(Dispatchers.IO) {
        val targetDepth = (depthOverride ?: settings.analysisDepth).coerceIn(6, 24)
        val mpv = (multiPvOverride ?: settings.analysisMultiPv).coerceIn(2, 5)
        val normFen = MoveAnalyzer.normalizeFen(fen)
        val cacheKey = "$normFen|d$targetDepth|m$mpv"

        mutex.withLock {
            if (!bypassCache) {
                evalCache[cacheKey]?.let { return@withLock it }
            }
            if (process?.isAlive != true && !startLocked(settings)) {
                return@withLock EngineEval()
            }

            val threadsForAnalysis = if (settings.deterministicAnalysis) 1 else settings.engineThreads
            applyOptionsLocked(settings, overrideThreads = threadsForAnalysis)

            sendLocked("setoption name UCI_LimitStrength value false")
            sendLocked("setoption name Skill Level value 20")
            sendLocked("setoption name MultiPV value $mpv")
            sendLocked("isready")
            readUntilLocked("readyok")

            val sideIsBlack = fen.split(" ").getOrNull(1) == "b"
            sendLocked("position fen $fen")
            if (settings.deterministicAnalysis) {
                // Чистый depth-поиск даёт одинаковый результат при каждом запросе на той же позиции
                sendLocked("go depth $targetDepth")
            } else {
                sendLocked("go depth $targetDepth movetime ${settings.analysisMoveTimeMs.coerceIn(250, 6000)}")
            }

            val result = readMultiPvResultLocked(sideIsBlack)
            if (result.bestMoveUci.isNotBlank()) {
                evalCache[cacheKey] = result
            }
            result
        }
    }

    suspend fun getBotMove(
        fen: String,
        uciHistory: List<String>,
        settings: AppSettings
    ): String = withContext(Dispatchers.IO) {
        // 1. Дебютная книга для реалистичных начал (глубина зависит от режима и Эло)
        val maxBookPly = when {
            settings.botMode == "MAX" || settings.botUnlimited -> settings.botBookMaxPly
            settings.botElo < 700 -> minOf(settings.botBookMaxPly, 2)
            settings.botElo < 1000 -> minOf(settings.botBookMaxPly, 4)
            settings.botElo < 1400 -> minOf(settings.botBookMaxPly, 6)
            else -> settings.botBookMaxPly
        }
        if (uciHistory.size < maxBookPly) {
            val bookMoves = OpeningBook.bookCandidates(uciHistory)
            if (bookMoves.isNotEmpty()) {
                val board = Board()
                runCatching { board.loadFromFen(fen) }
                val legalBook = bookMoves.filter { MoveAnalyzer.uciToMove(board, it) != null }
                if (legalBook.isNotEmpty()) {
                    return@withContext legalBook.random()
                }
            }
        }

        val mode = if (settings.botUnlimited) BotMode.MAX else BotMode.fromCode(settings.botMode)

        mutex.withLock {
            if (process?.isAlive != true && !startLocked(settings)) return@withLock ""
            applyOptionsLocked(settings, overrideThreads = settings.engineThreads)

            val sideIsBlack = fen.split(" ").getOrNull(1) == "b"

            when (mode) {
                BotMode.MAX -> {
                    sendLocked("setoption name UCI_LimitStrength value false")
                    sendLocked("setoption name Skill Level value 20")
                    sendLocked("setoption name MultiPV value 1")
                    sendLocked("isready")
                    readUntilLocked("readyok")
                    sendLocked("position fen $fen")
                    sendLocked("go movetime ${settings.botMoveTimeMs.coerceIn(300, 6000)}")
                    return@withLock readMultiPvResultLocked(sideIsBlack).bestMoveUci
                }

                BotMode.UCI_ELO -> {
                    val clampedElo = settings.botElo.coerceIn(1320, 3190)
                    sendLocked("setoption name UCI_LimitStrength value true")
                    sendLocked("setoption name UCI_Elo value $clampedElo")
                    sendLocked("setoption name MultiPV value 1")
                    sendLocked("isready")
                    readUntilLocked("readyok")
                    sendLocked("position fen $fen")
                    sendLocked("go movetime ${settings.botMoveTimeMs.coerceIn(300, 5000)}")
                    return@withLock readMultiPvResultLocked(sideIsBlack).bestMoveUci
                }

                BotMode.SKILL_LEVEL -> {
                    sendLocked("setoption name UCI_LimitStrength value false")
                    sendLocked("setoption name Skill Level value ${settings.botSkillLevel.coerceIn(0, 20)}")
                    sendLocked("setoption name MultiPV value 1")
                    sendLocked("isready")
                    readUntilLocked("readyok")
                    sendLocked("position fen $fen")
                    sendLocked("go depth ${settings.botDepth.coerceIn(4, 20)} movetime ${settings.botMoveTimeMs.coerceIn(250, 5000)}")
                    return@withLock readMultiPvResultLocked(sideIsBlack).bestMoveUci
                }

                BotMode.HUMANIZED -> {
                    // Считаем позицию на нормальной глубине с MultiPV=8 и выбираем ход по человеческому распределению
                    val searchDepth = when {
                        settings.botElo < 800 -> 7
                        settings.botElo < 1300 -> 9
                        settings.botElo < 1800 -> 10
                        else -> settings.botDepth.coerceIn(10, 16)
                    }
                    sendLocked("setoption name UCI_LimitStrength value false")
                    sendLocked("setoption name Skill Level value 20")
                    sendLocked("setoption name MultiPV value 8")
                    sendLocked("isready")
                    readUntilLocked("readyok")
                    sendLocked("position fen $fen")
                    sendLocked("go depth $searchDepth movetime ${settings.botMoveTimeMs.coerceIn(350, 3500)}")

                    val res = readMultiPvResultLocked(sideIsBlack)
                    sendLocked("setoption name MultiPV value 1")
                    return@withLock pickHumanizedMove(fen, res.lines, settings.botElo, settings.botHumanNoise, sideIsBlack)
                        .ifBlank { res.bestMoveUci }
                }
            }
        }
    }

    private fun pickHumanizedMove(
        fen: String,
        lines: List<PvLine>,
        elo: Int,
        noiseScale: Float,
        sideIsBlack: Boolean
    ): String {
        val valid = lines.filter { it.firstMoveUci.length >= 4 }
        if (valid.isEmpty()) return ""
        if (valid.size == 1 || elo >= 2500) return valid.first().firstMoveUci

        val sideStr = if (sideIsBlack) "B" else "W"
        val bestWin = MoveAnalyzer.winPercentForClassification(valid.first().cpWhite, valid.first().mateWhite, sideStr)

        // Калибровка температуры и целевой средней потери Win% под реальный рейтинг
        val targetLoss = when {
            elo <= 500 -> 16.0
            elo <= 800 -> 10.5
            elo <= 1100 -> 6.8
            elo <= 1400 -> 4.2
            elo <= 1700 -> 2.4
            elo <= 2000 -> 1.3
            else -> 0.6
        } * noiseScale.coerceIn(0.25f, 2.0f)

        val temp = when {
            elo <= 600 -> 8.5
            elo <= 1000 -> 5.8
            elo <= 1400 -> 3.6
            elo <= 1800 -> 2.1
            else -> 1.1
        } * noiseScale.coerceIn(0.25f, 2.0f)

        val board = Board()
        val ply = fen.split(" ").getOrNull(5)?.toIntOrNull()?.let { (it - 1) * 2 + (if (sideIsBlack) 1 else 0) } ?: 0
        runCatching { board.loadFromFen(fen) }

        // Отсекаем совсем неадекватные зевки (выше разумного порога) для рейтингов 900+
        val maxAllowedLoss = when {
            elo <= 600 -> 42.0
            elo <= 900 -> 28.0
            elo <= 1300 -> 18.0
            elo <= 1700 -> 10.0
            else -> 5.5
        }

        val scored = valid.map { line ->
            val win = MoveAnalyzer.winPercentForClassification(line.cpWhite, line.mateWhite, sideStr)
            val loss = (bestWin - win).coerceAtLeast(0.0)
            var penalty = abs(loss - (targetLoss * 0.45)) / temp

            // Штраф за бессмысленные движения королём в дебюте (если это не рокировка и не уход из-под шаха)
            val uci = line.firstMoveUci
            val mv = MoveAnalyzer.uciToMove(board, uci)
            if (mv != null && ply < 20 && !board.isKingAttacked) {
                val p = board.getPiece(mv.from)
                val isCastle = p.pieceType == PieceType.KING && abs(mv.from.file.ordinal - mv.to.file.ordinal) == 2
                if (p.pieceType == PieceType.KING && !isCastle) {
                    penalty += 2.2
                }
            }
            if (loss > maxAllowedLoss) penalty += 5.0
            line to exp(-penalty)
        }

        val totalWeight = scored.sumOf { it.second }
        if (totalWeight <= 0.0) return valid.first().firstMoveUci
        var pick = Random.nextDouble(totalWeight)
        for ((line, w) in scored) {
            pick -= w
            if (pick <= 0.0) return line.firstMoveUci
        }
        return valid.first().firstMoveUci
    }

    /** Умная красная стрелка угрозы (null-move + проверка реального SEE) */
    suspend fun findOpponentThreat(fenCurrentTurn: String, currentEval: EngineEval, settings: AppSettings): String =
        withContext(Dispatchers.IO) {
            if (!settings.computeThreats) return@withContext ""
            val board = Board()
            try { board.loadFromFen(fenCurrentTurn) } catch (_: Exception) { return@withContext "" }
            if (board.isKingAttacked || board.isMated || board.isDraw) return@withContext ""

            val parts = fenCurrentTurn.split(" ").toMutableList()
            if (parts.size < 4) return@withContext ""
            parts[1] = if (parts[1] == "w") "b" else "w"
            parts[3] = "-"
            val nullMoveFen = parts.joinToString(" ")

            val nullBoard = Board()
            try {
                nullBoard.loadFromFen(nullMoveFen)
                if (nullBoard.isKingAttacked) return@withContext ""
            } catch (_: Exception) {
                return@withContext ""
            }

            val threatEval = analyzePosition(nullMoveFen, settings, depthOverride = 8, multiPvOverride = 2)
            val threatUci = threatEval.bestMoveUci
            if (threatUci.length < 4) return@withContext ""

            val toSq = runCatching { Square.valueOf(threatUci.substring(2, 4).uppercase()) }.getOrDefault(Square.NONE)
            val isCapture = toSq != Square.NONE && nullBoard.getPiece(toSq) != Piece.NONE
            val moveObj = MoveAnalyzer.uciToMove(nullBoard, threatUci)
            val positiveCapture = if (isCapture && moveObj != null) {
                val targetVal = MoveAnalyzer.pieceValue(nullBoard.getPiece(toSq).pieceType)
                val next = nullBoard.clone()
                runCatching { next.doMove(moveObj) }
                val recaptureGain = MoveAnalyzer.seeGain(next, toSq)
                (targetVal - recaptureGain) >= 1
            } else false

            val currentSide = fenCurrentTurn.split(" ").getOrNull(1) ?: "w"
            val evalJumpCp = if (currentSide == "w") {
                currentEval.scoreCpWhite - threatEval.scoreCpWhite
            } else {
                threatEval.scoreCpWhite - currentEval.scoreCpWhite
            }

            val realThreat = (threatEval.mateWhite != null && currentEval.mateWhite == null) ||
                positiveCapture ||
                evalJumpCp >= 180

            if (realThreat) threatUci else ""
        }

    private fun readMultiPvResultLocked(sideIsBlack: Boolean): EngineEval {
        val r = reader ?: return EngineEval()
        val linesByDepthAndMpv = mutableMapOf<Int, MutableMap<Int, PvLine>>()
        var maxStableDepth = 0
        var bestMoveFromEnd = ""

        while (true) {
            val line = r.readLine() ?: break
            if (line.startsWith("info ") && line.contains(" score ")) {
                // Игнорируем нестабильные aspiration fail-low / fail-high оценки
                if (line.contains(" lowerbound ") || line.contains(" upperbound ")) continue
                val parsed = parseInfoLine(line, sideIsBlack) ?: continue
                if (parsed.depth >= maxStableDepth) {
                    maxStableDepth = parsed.depth
                }
                linesByDepthAndMpv.getOrPut(parsed.depth) { mutableMapOf() }[parsed.multiPv] = parsed
            } else if (line.startsWith("bestmove ")) {
                val mv = line.split(" ").getOrNull(1).orEmpty().trim()
                if (mv != "(none)") bestMoveFromEnd = mv
                break
            }
        }

        val bestDepthMap = linesByDepthAndMpv.entries
            .sortedByDescending { it.key }
            .firstOrNull { it.value.containsKey(1) }
            ?.value

        val sortedLines = bestDepthMap?.values?.sortedBy { it.multiPv } ?: emptyList()
        val pv1 = sortedLines.firstOrNull()
        val finalBest = bestMoveFromEnd.ifBlank { pv1?.firstMoveUci.orEmpty() }

        return EngineEval(
            scoreCpWhite = pv1?.cpWhite ?: 0,
            mateWhite = pv1?.mateWhite,
            bestMoveUci = finalBest,
            pvUci = pv1?.pvUci.orEmpty(),
            depth = pv1?.depth ?: maxStableDepth,
            wdl = pv1?.wdl.orEmpty(),
            lines = sortedLines
        )
    }

    private fun parseInfoLine(line: String, sideIsBlack: Boolean): PvLine? {
        val tokens = line.split(" ")
        var depth = 0
        var multiPv = 1
        var cpSide = 0
        var mateSide: Int? = null
        var wdl = ""
        var pv = ""

        var i = 0
        while (i < tokens.size) {
            when (tokens[i]) {
                "depth" -> if (i + 1 < tokens.size) depth = tokens[i + 1].toIntOrNull() ?: depth
                "multipv" -> if (i + 1 < tokens.size) multiPv = tokens[i + 1].toIntOrNull() ?: 1
                "wdl" -> {
                    if (i + 3 < tokens.size) {
                        val w = tokens[i + 1].toIntOrNull() ?: 0
                        val d = tokens[i + 2].toIntOrNull() ?: 0
                        val l = tokens[i + 3].toIntOrNull() ?: 0
                        wdl = if (sideIsBlack) {
                            "${l / 10}% / ${d / 10}% / ${w / 10}%"
                        } else {
                            "${w / 10}% / ${d / 10}% / ${l / 10}%"
                        }
                        i += 3
                    }
                }
                "score" -> {
                    if (i + 2 < tokens.size) {
                        when (tokens[i + 1]) {
                            "cp" -> {
                                cpSide = tokens[i + 2].toIntOrNull() ?: 0
                                mateSide = null
                            }
                            "mate" -> {
                                mateSide = tokens[i + 2].toIntOrNull()
                                cpSide = if ((mateSide ?: 0) >= 0) 10000 else -10000
                            }
                        }
                    }
                }
                "pv" -> {
                    if (i + 1 < tokens.size) {
                        pv = tokens.subList(i + 1, tokens.size).joinToString(" ")
                    }
                    break
                }
            }
            i++
        }
        if (depth <= 0 || pv.isBlank()) return null
        val cpWhite = if (sideIsBlack) -cpSide else cpSide
        val mateWhite = mateSide?.let { if (sideIsBlack) -it else it }
        return PvLine(multiPv = multiPv, cpWhite = cpWhite, mateWhite = mateWhite, wdl = wdl, pvUci = pv, depth = depth)
    }

    private fun sendLocked(cmd: String) {
        try {
            writer?.write(cmd)
            writer?.newLine()
            writer?.flush()
        } catch (_: Exception) {
        }
    }

    private fun readUntilLocked(token: String) {
        val r = reader ?: return
        while (true) {
            val line = r.readLine() ?: break
            if (line.trim() == token) break
        }
    }

    fun destroy() = destroyLocked()

    private fun destroyLocked() {
        try { writer?.write("quit\n"); writer?.flush() } catch (_: Exception) {}
        try { process?.destroy() } catch (_: Exception) {}
        process = null
        writer = null
        reader = null
    }
}
INNER

# 6. DatabaseHelper.kt (v2 — сохраняет старые партии и добавляет Stockfish Pro настройки)
cat << 'INNER' > "$PKG_DIR/DatabaseHelper.kt"
package ru.chezok.catchess

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("catchess_settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        showLegalMoves = prefs.getBoolean("showLegalMoves", true),
        showHintArrows = prefs.getBoolean("showHintArrows", false),
        showThreatArrows = prefs.getBoolean("showThreatArrows", false),
        showEvalBar = prefs.getBoolean("showEvalBar", true),
        showMoveComments = prefs.getBoolean("showMoveComments", true),
        botMode = prefs.getString("botMode", "HUMANIZED") ?: "HUMANIZED",
        botElo = prefs.getInt("botElo", 1200),
        botUnlimited = prefs.getBoolean("botUnlimited", false),
        botSkillLevel = prefs.getInt("botSkillLevel", 6),
        botDepth = prefs.getInt("botDepth", 10),
        botMoveTimeMs = prefs.getInt("botMoveTimeMs", 900),
        botBookMaxPly = prefs.getInt("botBookMaxPly", 8),
        botHumanNoise = prefs.getFloat("botHumanNoise", 1.0f),
        playerSide = prefs.getString("playerSide", "WHITE") ?: "WHITE",
        engineThreads = prefs.getInt("engineThreads", 4),
        engineHashMb = prefs.getInt("engineHashMb", 256),
        analysisDepth = prefs.getInt("analysisDepth", 13),
        analysisMoveTimeMs = prefs.getInt("analysisMoveTimeMs", 1200),
        analysisMultiPv = prefs.getInt("analysisMultiPv", 2),
        deterministicAnalysis = prefs.getBoolean("deterministicAnalysis", true),
        computeThreats = prefs.getBoolean("computeThreats", true),
        moveOverheadMs = prefs.getInt("moveOverheadMs", 30),
        slowMover = prefs.getInt("slowMover", 100),
        ponderEnabled = prefs.getBoolean("ponderEnabled", false),
        showWdl = prefs.getBoolean("showWdl", true),
        syzygyPath = prefs.getString("syzygyPath", "") ?: "",
        syzygyProbeDepth = prefs.getInt("syzygyProbeDepth", 1),
        syzygyProbeLimit = prefs.getInt("syzygyProbeLimit", 5),
        customUciCommands = prefs.getString("customUciCommands", "") ?: "",
        boardTheme = prefs.getString("boardTheme", "GLASS") ?: "GLASS",
        useExternalSkin = prefs.getBoolean("useExternalSkin", true),
        skinPieceCropSquare = prefs.getBoolean("skinPieceCropSquare", true),
        coordLightHex = prefs.getString("coordLightHex", "#B9B9B9") ?: "#B9B9B9",
        coordDarkHex = prefs.getString("coordDarkHex", "#636363") ?: "#636363",
        highlightHex = prefs.getString("highlightHex", "#6D90A6") ?: "#6D90A6",
        backgroundUri = prefs.getString("backgroundUri", null),
        backgroundDim = prefs.getFloat("backgroundDim", 0.25f),
        activeCoachId = prefs.getLong("activeCoachId", 1L),
        apiKey = prefs.getString("apiKey", "") ?: "",
        apiEndpoint = prefs.getString(
            "apiEndpoint",
            "https://generativelanguage.googleapis.com/v1beta/interactions"
        ) ?: "https://generativelanguage.googleapis.com/v1beta/interactions",
        apiModel = prefs.getString("apiModel", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
    )

    fun save(s: AppSettings) {
        prefs.edit()
            .putBoolean("showLegalMoves", s.showLegalMoves)
            .putBoolean("showHintArrows", s.showHintArrows)
            .putBoolean("showThreatArrows", s.showThreatArrows)
            .putBoolean("showEvalBar", s.showEvalBar)
            .putBoolean("showMoveComments", s.showMoveComments)
            .putString("botMode", s.botMode)
            .putInt("botElo", s.botElo)
            .putBoolean("botUnlimited", s.botUnlimited)
            .putInt("botSkillLevel", s.botSkillLevel)
            .putInt("botDepth", s.botDepth)
            .putInt("botMoveTimeMs", s.botMoveTimeMs)
            .putInt("botBookMaxPly", s.botBookMaxPly)
            .putFloat("botHumanNoise", s.botHumanNoise)
            .putString("playerSide", s.playerSide)
            .putInt("engineThreads", s.engineThreads)
            .putInt("engineHashMb", s.engineHashMb)
            .putInt("analysisDepth", s.analysisDepth)
            .putInt("analysisMoveTimeMs", s.analysisMoveTimeMs)
            .putInt("analysisMultiPv", s.analysisMultiPv)
            .putBoolean("deterministicAnalysis", s.deterministicAnalysis)
            .putBoolean("computeThreats", s.computeThreats)
            .putInt("moveOverheadMs", s.moveOverheadMs)
            .putInt("slowMover", s.slowMover)
            .putBoolean("ponderEnabled", s.ponderEnabled)
            .putBoolean("showWdl", s.showWdl)
            .putString("syzygyPath", s.syzygyPath)
            .putInt("syzygyProbeDepth", s.syzygyProbeDepth)
            .putInt("syzygyProbeLimit", s.syzygyProbeLimit)
            .putString("customUciCommands", s.customUciCommands)
            .putString("boardTheme", s.boardTheme)
            .putBoolean("useExternalSkin", s.useExternalSkin)
            .putBoolean("skinPieceCropSquare", s.skinPieceCropSquare)
            .putString("coordLightHex", s.coordLightHex)
            .putString("coordDarkHex", s.coordDarkHex)
            .putString("highlightHex", s.highlightHex)
            .putString("backgroundUri", s.backgroundUri)
            .putFloat("backgroundDim", s.backgroundDim)
            .putLong("activeCoachId", s.activeCoachId)
            .putString("apiKey", s.apiKey)
            .putString("apiEndpoint", s.apiEndpoint)
            .putString("apiModel", s.apiModel)
            .apply()
    }
}

class DatabaseHelper(context: Context) : SQLiteOpenHelper(context, "catchess.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE coaches (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                system_prompt TEXT NOT NULL,
                avatar_uri TEXT,
                is_default INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE phrase_cache (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                coach_id INTEGER NOT NULL,
                event_type TEXT NOT NULL,
                phase TEXT NOT NULL,
                eco_code TEXT NOT NULL DEFAULT '',
                text TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_used_at INTEGER NOT NULL DEFAULT 0,
                UNIQUE(coach_id, text) ON CONFLICT IGNORE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE games (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                created_at INTEGER NOT NULL,
                player_color TEXT NOT NULL,
                bot_elo INTEGER NOT NULL,
                coach_id INTEGER NOT NULL,
                coach_name TEXT NOT NULL,
                result TEXT NOT NULL,
                termination TEXT NOT NULL,
                opening_eco TEXT NOT NULL DEFAULT '',
                opening_name TEXT NOT NULL DEFAULT '',
                white_accuracy REAL NOT NULL DEFAULT 0,
                black_accuracy REAL NOT NULL DEFAULT 0,
                pgn TEXT NOT NULL DEFAULT '',
                moves_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE game_moves (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                game_id INTEGER NOT NULL,
                ply INTEGER NOT NULL,
                side TEXT NOT NULL,
                uci TEXT NOT NULL,
                san TEXT NOT NULL,
                fen_before TEXT NOT NULL,
                fen_after TEXT NOT NULL,
                eval_cp_before INTEGER NOT NULL,
                mate_before INTEGER,
                eval_cp_after INTEGER NOT NULL,
                mate_after INTEGER,
                win_prob_before REAL NOT NULL,
                win_prob_after REAL NOT NULL,
                accuracy REAL NOT NULL,
                move_class TEXT NOT NULL,
                best_move_uci TEXT NOT NULL DEFAULT '',
                best_move_san TEXT NOT NULL DEFAULT '',
                threat_move_uci TEXT NOT NULL DEFAULT '',
                threat_move_san TEXT NOT NULL DEFAULT '',
                opening_eco TEXT NOT NULL DEFAULT '',
                opening_name TEXT NOT NULL DEFAULT '',
                coach_text TEXT NOT NULL DEFAULT '',
                coach_source TEXT NOT NULL DEFAULT 'NONE',
                coach_id INTEGER NOT NULL DEFAULT 1,
                depth INTEGER NOT NULL DEFAULT 0,
                wdl TEXT NOT NULL DEFAULT '',
                pv2_diff_win REAL NOT NULL DEFAULT 0,
                see_sac INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_moves_game ON game_moves(game_id, ply)")
        db.execSQL("CREATE INDEX idx_cache_lookup ON phrase_cache(coach_id, event_type, phase)")

        val catValues = ContentValues().apply {
            put("name", DefaultCoachData.CAT_NAME)
            put("system_prompt", DefaultCoachData.CAT_SYSTEM_PROMPT)
            putNull("avatar_uri")
            put("is_default", 1)
        }
        db.insert("coaches", null, catValues)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE game_moves ADD COLUMN wdl TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE game_moves ADD COLUMN pv2_diff_win REAL NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE game_moves ADD COLUMN see_sac INTEGER NOT NULL DEFAULT 0") }
        }
    }

    fun getAllCoaches(): List<CoachProfile> {
        val list = mutableListOf<CoachProfile>()
        readableDatabase.rawQuery("SELECT id, name, system_prompt, avatar_uri, is_default FROM coaches ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CoachProfile(
                        id = c.getLong(0),
                        name = c.getString(1),
                        systemPrompt = c.getString(2),
                        avatarUri = if (c.isNull(3)) null else c.getString(3),
                        isDefault = c.getInt(4) == 1
                    )
                )
            }
        }
        return list
    }

    fun getCoachById(id: Long): CoachProfile =
        getAllCoaches().firstOrNull { it.id == id } ?: getAllCoaches().first()

    fun saveCoach(coach: CoachProfile): Long {
        val cv = ContentValues().apply {
            put("name", coach.name.ifBlank { "Тренер" })
            put("system_prompt", coach.systemPrompt)
            if (coach.avatarUri != null) put("avatar_uri", coach.avatarUri) else putNull("avatar_uri")
            put("is_default", if (coach.isDefault) 1 else 0)
        }
        return if (coach.id > 0L) {
            writableDatabase.update("coaches", cv, "id = ?", arrayOf(coach.id.toString()))
            coach.id
        } else {
            writableDatabase.insert("coaches", null, cv)
        }
    }

    fun deleteCoach(id: Long) {
        if (id == 1L) return
        writableDatabase.delete("coaches", "id = ?", arrayOf(id.toString()))
        writableDatabase.delete("phrase_cache", "coach_id = ?", arrayOf(id.toString()))
    }

    fun savePhraseToCache(coachId: Long, eventType: String, phase: String, ecoCode: String, text: String) {
        val clean = text.trim()
        if (clean.length < 4) return
        val cv = ContentValues().apply {
            put("coach_id", coachId)
            put("event_type", eventType)
            put("phase", phase)
            put("eco_code", ecoCode)
            put("text", clean)
            put("created_at", System.currentTimeMillis())
            put("last_used_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("phrase_cache", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun pickCachedPhrase(coachId: Long, eventType: String, phase: String, ecoCode: String, recentTexts: List<String>): String? {
        fun queryCandidates(where: String, args: Array<String>): List<Pair<Long, String>> {
            val res = mutableListOf<Pair<Long, String>>()
            readableDatabase.rawQuery(
                "SELECT id, text FROM phrase_cache WHERE $where ORDER BY last_used_at ASC, RANDOM() LIMIT 15",
                args
            ).use { c ->
                while (c.moveToNext()) res.add(c.getLong(0) to c.getString(1))
            }
            return res
        }

        val pools = mutableListOf<List<Pair<Long, String>>>()
        if (ecoCode.isNotBlank()) pools.add(queryCandidates("coach_id = ? AND eco_code = ?", arrayOf(coachId.toString(), ecoCode)))
        pools.add(queryCandidates("coach_id = ? AND event_type = ? AND phase = ?", arrayOf(coachId.toString(), eventType, phase)))
        pools.add(queryCandidates("coach_id = ? AND event_type = ?", arrayOf(coachId.toString(), eventType)))
        pools.add(queryCandidates("coach_id = ?", arrayOf(coachId.toString())))

        for (pool in pools) {
            if (pool.isEmpty()) continue
            val fresh = pool.firstOrNull { it.second !in recentTexts } ?: pool.first()
            val cv = ContentValues().apply { put("last_used_at", System.currentTimeMillis()) }
            writableDatabase.update("phrase_cache", cv, "id = ?", arrayOf(fresh.first.toString()))
            return fresh.second
        }
        return null
    }

    fun getCacheCount(coachId: Long? = null): Int {
        val sql = if (coachId != null) "SELECT COUNT(*) FROM phrase_cache WHERE coach_id = $coachId" else "SELECT COUNT(*) FROM phrase_cache"
        readableDatabase.rawQuery(sql, null).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun getAllCachedPhrases(coachId: Long? = null): List<CachedPhrase> {
        val list = mutableListOf<CachedPhrase>()
        val sql = if (coachId != null) {
            "SELECT id, coach_id, event_type, phase, eco_code, text, created_at, last_used_at FROM phrase_cache WHERE coach_id = ? ORDER BY created_at DESC LIMIT 300"
        } else {
            "SELECT id, coach_id, event_type, phase, eco_code, text, created_at, last_used_at FROM phrase_cache ORDER BY created_at DESC LIMIT 300"
        }
        val args = if (coachId != null) arrayOf(coachId.toString()) else null
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CachedPhrase(
                        id = c.getLong(0),
                        coachId = c.getLong(1),
                        eventType = c.getString(2),
                        phase = c.getString(3),
                        ecoCode = c.getString(4),
                        text = c.getString(5),
                        createdAt = c.getLong(6),
                        lastUsedAt = c.getLong(7)
                    )
                )
            }
        }
        return list
    }

    fun clearPhraseCache(coachId: Long? = null) {
        if (coachId != null) writableDatabase.delete("phrase_cache", "coach_id = ?", arrayOf(coachId.toString()))
        else writableDatabase.delete("phrase_cache", null, null)
    }

    fun exportCacheToJson(): String {
        val arr = JSONArray()
        getAllCachedPhrases().forEach { p ->
            arr.put(JSONObject().apply {
                put("coachId", p.coachId)
                put("eventType", p.eventType)
                put("phase", p.phase)
                put("ecoCode", p.ecoCode)
                put("text", p.text)
            })
        }
        return arr.toString(2)
    }

    fun importCacheFromJson(jsonText: String): Int {
        var imported = 0
        val arr = JSONArray(jsonText)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            savePhraseToCache(
                coachId = obj.optLong("coachId", 1L),
                eventType = obj.optString("eventType", "good"),
                phase = obj.optString("phase", "middlegame"),
                ecoCode = obj.optString("ecoCode", ""),
                text = obj.optString("text", "")
            )
            imported++
        }
        return imported
    }

    fun createGame(game: GameRecord): Long {
        val cv = ContentValues().apply {
            put("created_at", game.createdAt)
            put("player_color", game.playerColor)
            put("bot_elo", game.botElo)
            put("coach_id", game.coachId)
            put("coach_name", game.coachName)
            put("result", game.result)
            put("termination", game.termination)
            put("opening_eco", game.openingEco)
            put("opening_name", game.openingName)
            put("white_accuracy", game.whiteAccuracy)
            put("black_accuracy", game.blackAccuracy)
            put("pgn", game.pgn)
            put("moves_count", game.movesCount)
        }
        return writableDatabase.insert("games", null, cv)
    }

    fun saveFullGame(game: GameRecord): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val gameId = if (game.id > 0L) {
                val cv = ContentValues().apply {
                    put("result", game.result)
                    put("termination", game.termination)
                    put("opening_eco", game.openingEco)
                    put("opening_name", game.openingName)
                    put("white_accuracy", game.whiteAccuracy)
                    put("black_accuracy", game.blackAccuracy)
                    put("pgn", game.pgn)
                    put("moves_count", game.moves.size)
                }
                db.update("games", cv, "id = ?", arrayOf(game.id.toString()))
                game.id
            } else {
                createGame(game.copy(movesCount = game.moves.size))
            }

            db.delete("game_moves", "game_id = ?", arrayOf(gameId.toString()))
            for (m in game.moves) {
                val mcv = ContentValues().apply {
                    put("game_id", gameId)
                    put("ply", m.ply)
                    put("side", m.side)
                    put("uci", m.uci)
                    put("san", m.san)
                    put("fen_before", m.fenBefore)
                    put("fen_after", m.fenAfter)
                    put("eval_cp_before", m.evalCpBefore)
                    if (m.mateBefore != null) put("mate_before", m.mateBefore) else putNull("mate_before")
                    put("eval_cp_after", m.evalCpAfter)
                    if (m.mateAfter != null) put("mate_after", m.mateAfter) else putNull("mate_after")
                    put("win_prob_before", m.winProbBefore)
                    put("win_prob_after", m.winProbAfter)
                    put("accuracy", m.accuracy)
                    put("move_class", m.moveClass.code)
                    put("best_move_uci", m.bestMoveUci)
                    put("best_move_san", m.bestMoveSan)
                    put("threat_move_uci", m.threatMoveUci)
                    put("threat_move_san", m.threatMoveSan)
                    put("opening_eco", m.openingEco)
                    put("opening_name", m.openingName)
                    put("coach_text", m.coachText)
                    put("coach_source", m.coachSource)
                    put("coach_id", m.coachId)
                    put("depth", m.depth)
                    put("wdl", m.wdl)
                    put("pv2_diff_win", m.pv2DiffWin)
                    put("see_sac", m.seeSac)
                }
                db.insert("game_moves", null, mcv)
            }
            db.setTransactionSuccessful()
            return gameId
        } finally {
            db.endTransaction()
        }
    }

    fun getAllGamesSummary(): List<GameRecord> {
        val list = mutableListOf<GameRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, created_at, player_color, bot_elo, coach_id, coach_name,
                   result, termination, opening_eco, opening_name,
                   white_accuracy, black_accuracy, pgn, moves_count
            FROM games WHERE moves_count > 0 ORDER BY created_at DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    GameRecord(
                        id = c.getLong(0),
                        createdAt = c.getLong(1),
                        playerColor = c.getString(2),
                        botElo = c.getInt(3),
                        coachId = c.getLong(4),
                        coachName = c.getString(5),
                        result = c.getString(6),
                        termination = c.getString(7),
                        openingEco = c.getString(8),
                        openingName = c.getString(9),
                        whiteAccuracy = c.getDouble(10),
                        blackAccuracy = c.getDouble(11),
                        pgn = c.getString(12),
                        movesCount = c.getInt(13)
                    )
                )
            }
        }
        return list
    }

    fun getGameWithMoves(gameId: Long): GameRecord? {
        val summary = getAllGamesSummary().firstOrNull { it.id == gameId } ?: return null
        val moves = mutableListOf<MoveRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, game_id, ply, side, uci, san, fen_before, fen_after,
                   eval_cp_before, mate_before, eval_cp_after, mate_after,
                   win_prob_before, win_prob_after, accuracy, move_class,
                   best_move_uci, best_move_san, threat_move_uci, threat_move_san,
                   opening_eco, opening_name, coach_text, coach_source, coach_id, depth,
                   wdl, pv2_diff_win, see_sac
            FROM game_moves WHERE game_id = ? ORDER BY ply ASC
            """.trimIndent(),
            arrayOf(gameId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                moves.add(
                    MoveRecord(
                        id = c.getLong(0),
                        gameId = c.getLong(1),
                        ply = c.getInt(2),
                        side = c.getString(3),
                        uci = c.getString(4),
                        san = c.getString(5),
                        fenBefore = c.getString(6),
                        fenAfter = c.getString(7),
                        evalCpBefore = c.getInt(8),
                        mateBefore = if (c.isNull(9)) null else c.getInt(9),
                        evalCpAfter = c.getInt(10),
                        mateAfter = if (c.isNull(11)) null else c.getInt(11),
                        winProbBefore = c.getDouble(12),
                        winProbAfter = c.getDouble(13),
                        accuracy = c.getDouble(14),
                        moveClass = MoveClass.fromCode(c.getString(15)),
                        bestMoveUci = c.getString(16),
                        bestMoveSan = c.getString(17),
                        threatMoveUci = c.getString(18),
                        threatMoveSan = c.getString(19),
                        openingEco = c.getString(20),
                        openingName = c.getString(21),
                        coachText = c.getString(22),
                        coachSource = c.getString(23),
                        coachId = c.getLong(24),
                        depth = c.getInt(25),
                        wdl = if (c.isNull(26)) "" else c.getString(26),
                        pv2DiffWin = if (c.isNull(27)) 0.0 else c.getDouble(27),
                        seeSac = if (c.isNull(28)) 0 else c.getInt(28)
                    )
                )
            }
        }
        return summary.copy(moves = moves)
    }

    fun deleteGame(gameId: Long) {
        writableDatabase.delete("game_moves", "game_id = ?", arrayOf(gameId.toString()))
        writableDatabase.delete("games", "id = ?", arrayOf(gameId.toString()))
    }

    fun exportGameToJson(game: GameRecord): String {
        val obj = JSONObject().apply {
            put("id", game.id)
            put("createdAt", game.createdAt)
            put("playerColor", game.playerColor)
            put("botElo", game.botElo)
            put("coachName", game.coachName)
            put("result", game.result)
            put("termination", game.termination)
            put("openingEco", game.openingEco)
            put("openingName", game.openingName)
            put("whiteAccuracy", game.whiteAccuracy)
            put("blackAccuracy", game.blackAccuracy)
            put("pgn", game.pgn)
            val arr = JSONArray()
            game.moves.forEach { m ->
                arr.put(JSONObject().apply {
                    put("ply", m.ply)
                    put("side", m.side)
                    put("san", m.san)
                    put("uci", m.uci)
                    put("moveClass", m.moveClass.code)
                    put("evalAfter", MoveAnalyzer.formatEval(m.evalCpAfter, m.mateAfter))
                    put("accuracy", m.accuracy)
                    put("depth", m.depth)
                    put("wdl", m.wdl)
                    put("pv2GapWin", m.pv2DiffWin)
                    put("seeSac", m.seeSac)
                    put("bestMove", m.bestMoveSan)
                    put("threat", m.threatMoveSan)
                    put("coachText", m.coachText)
                    put("coachSource", m.coachSource)
                })
            }
            put("moves", arr)
        }
        return obj.toString(2)
    }
}
INNER

# 7. GeminiCoachClient.kt (жёстко короткие ответы + строгий анти-эмодзи)
cat << 'INNER' > "$PKG_DIR/GeminiCoachClient.kt"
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
INNER

echo "V2 CORE DONE"
