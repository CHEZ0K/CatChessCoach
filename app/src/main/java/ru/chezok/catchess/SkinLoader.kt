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
