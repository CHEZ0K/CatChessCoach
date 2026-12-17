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
