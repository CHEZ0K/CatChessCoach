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

object MoveAnalyzer {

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

    fun moveAccuracy(winBeforeMover: Double, winAfterMover: Double): Double {
        val loss = (winBeforeMover - winAfterMover).coerceAtLeast(0.0)
        val acc = 103.1668 * exp(-0.04354 * loss) - 3.1669
        return acc.coerceIn(0.0, 100.0)
    }

    fun formatEval(cpWhite: Int, mateWhite: Int?): String {
        if (mateWhite != null) {
            return if (mateWhite > 0) "M$mateWhite" else "-M${abs(mateWhite)}"
        }
        val pawns = cpWhite / 100.0
        val sign = if (pawns >= 0) "+" else ""
        return String.format(Locale.US, "%s%.2f", sign, pawns)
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

    fun materialBalanceForSide(board: Board, side: Side): Int {
        var total = 0
        for (sq in Square.entries) {
            if (sq == Square.NONE) continue
            val p = board.getPiece(sq)
            if (p == Piece.NONE || p.pieceSide != side) continue
            total += pieceValue(p.pieceType)
        }
        return total
    }

    private fun pieceValue(type: PieceType): Int = when (type) {
        PieceType.PAWN -> 1
        PieceType.KNIGHT, PieceType.BISHOP -> 3
        PieceType.ROOK -> 5
        PieceType.QUEEN -> 9
        else -> 0
    }

    fun classifyMove(
        isBook: Boolean,
        playedUci: String,
        bestMoveUci: String,
        winBeforeMover: Double,
        winAfterMover: Double,
        boardBefore: Board,
        boardAfter: Board,
        moverSide: Side
    ): MoveClass {
        if (isBook) return MoveClass.BOOK

        val loss = (winBeforeMover - winAfterMover).coerceAtLeast(0.0)
        val isBest = playedUci.equals(bestMoveUci, ignoreCase = true)

        // Проверка на Бриллиант (сильная жертва материала без потери перевеса)
        val matDiffBefore = materialBalanceForSide(boardBefore, moverSide) -
            materialBalanceForSide(boardBefore, moverSide.flip())
        val matDiffAfter = materialBalanceForSide(boardAfter, moverSide) -
            materialBalanceForSide(boardAfter, moverSide.flip())

        val destSquare = try {
            Square.valueOf(playedUci.substring(2, 4).uppercase())
        } catch (_: Exception) {
            Square.NONE
        }
        val movedPiece = if (destSquare != Square.NONE) boardAfter.getPiece(destSquare) else Piece.NONE
        val isSacrificeSquare = destSquare != Square.NONE &&
            pieceValue(movedPiece.pieceType) >= 3 &&
            boardAfter.isSquareAttackedBy(listOf(destSquare), moverSide.flip()) &&
            matDiffAfter <= matDiffBefore

        if (isSacrificeSquare && loss <= 1.8 && winBeforeMover in 28.0..86.0 && winAfterMover >= 50.0) {
            return MoveClass.BRILLIANT
        }

        // Отличный (Great) — единственный спасительный или переломный ход
        if (isBest && winBeforeMover in 35.0..70.0 && winAfterMover - winBeforeMover >= 6.0) {
            return MoveClass.GREAT
        }

        if (isBest || loss <= 0.9) return MoveClass.BEST
        if (loss <= 2.5) return MoveClass.EXCELLENT
        if (loss <= 5.5) return MoveClass.GOOD

        // Упущенный шанс (Miss) — была явная победа, упустил, но ещё не проиграл
        if (winBeforeMover >= 76.0 && loss >= 16.0 && winAfterMover >= 45.0) {
            return MoveClass.MISS
        }

        if (loss <= 11.0) return MoveClass.INACCURACY
        if (loss <= 20.0) return MoveClass.MISTAKE
        return MoveClass.BLUNDER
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
            val legal = board.legalMoves()
            legal.firstOrNull { it == candidate }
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

        // Рокировка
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
                // Разрешение неоднозначности
                val others = boardBefore.legalMoves().filter { other ->
                    other != move &&
                        other.to == move.to &&
                        boardBefore.getPiece(other.from) == piece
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

        // Проверяем шах или мат на копии доски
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
            if (idx % 2 == 0) {
                movesPart.append("${idx / 2 + 1}. ")
            }
            movesPart.append(rec.san)
            if (rec.coachText.isNotBlank()) {
                val cleanComment = rec.coachText.replace("{", "(").replace("}", ")")
                movesPart.append(" { [$cleanComment] }")
            }
            movesPart.append(" ")
        }
        movesPart.append(game.result)
        return header.append(movesPart).toString().trim()
    }
}
