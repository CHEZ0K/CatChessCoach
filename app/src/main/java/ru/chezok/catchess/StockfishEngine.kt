package ru.chezok.catchess

import android.content.Context
import com.github.bhlangonijr.chesslib.Board
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import kotlin.random.Random

class StockfishEngine(private val context: Context) {

    private val mutex = Mutex()
    private var process: Process? = null
    private var writer: BufferedWriter? = null
    private var reader: BufferedReader? = null
    private var currentThreads = 4
    private var currentHash = 256

    @Volatile
    var engineStatus: String = "Не запущен"
        private set

    private fun binaryPath(): File {
        val libDir = context.applicationInfo.nativeLibraryDir
        return File(libDir, "libstockfish.so")
    }

    suspend fun ensureStarted(threads: Int = currentThreads, hashMb: Int = currentHash): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (process != null && process!!.isAlive) {
                    if (threads != currentThreads || hashMb != currentHash) {
                        applyBaseOptionsLocked(threads, hashMb)
                    }
                    return@withLock true
                }
                startLocked(threads, hashMb)
            }
        }

    private fun startLocked(threads: Int, hashMb: Int): Boolean {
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
            applyBaseOptionsLocked(threads, hashMb)
            engineStatus = "Stockfish готов"
            true
        } catch (e: Exception) {
            engineStatus = "Ошибка запуска: ${e.message}"
            destroyLocked()
            false
        }
    }

    private fun applyBaseOptionsLocked(threads: Int, hashMb: Int) {
        currentThreads = threads.coerceIn(1, 8)
        currentHash = hashMb.coerceIn(16, 1024)
        sendLocked("setoption name Threads value $currentThreads")
        sendLocked("setoption name Hash value $currentHash")
        sendLocked("isready")
        readUntilLocked("readyok")
    }

    suspend fun newGame() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (process?.isAlive == true) {
                sendLocked("ucinewgame")
                sendLocked("isready")
                readUntilLocked("readyok")
            }
        }
    }

    suspend fun analyzePosition(
        fen: String,
        depth: Int = 12,
        moveTimeMs: Long = 550L
    ): EngineEval = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (process?.isAlive != true && !startLocked(currentThreads, currentHash)) {
                return@withLock EngineEval()
            }
            val sideIsBlack = fen.split(" ").getOrNull(1) == "b"

            sendLocked("setoption name UCI_LimitStrength value false")
            sendLocked("setoption name Skill Level value 20")
            sendLocked("setoption name MultiPV value 1")
            sendLocked("isready")
            readUntilLocked("readyok")

            sendLocked("position fen $fen")
            sendLocked("go depth ${depth.coerceIn(6, 20)} movetime ${moveTimeMs.coerceIn(150L, 4000L)}")

            var bestMove = ""
            var scoreCpSide = 0
            var mateSide: Int? = null
            var pv = ""
            var reachedDepth = 0

            val r = reader ?: return@withLock EngineEval()
            while (true) {
                val line = r.readLine() ?: break
                if (line.startsWith("info ") && line.contains(" score ")) {
                    parseInfoLine(line)?.let { parsed ->
                        if (parsed.depth >= reachedDepth) {
                            reachedDepth = parsed.depth
                            scoreCpSide = parsed.cp
                            mateSide = parsed.mate
                            if (parsed.pv.isNotBlank()) pv = parsed.pv
                        }
                    }
                } else if (line.startsWith("bestmove ")) {
                    val parts = line.split(" ")
                    if (parts.size >= 2 && parts[1] != "(none)") {
                        bestMove = parts[1].trim()
                    }
                    break
                }
            }

            if (bestMove.isBlank() && pv.isNotBlank()) {
                bestMove = pv.split(" ").firstOrNull().orEmpty()
            }

            val cpWhite = if (sideIsBlack) -scoreCpSide else scoreCpSide
            val mateWhite = mateSide?.let { if (sideIsBlack) -it else it }

            EngineEval(
                scoreCpWhite = cpWhite,
                mateWhite = mateWhite,
                bestMoveUci = bestMove,
                pvUci = pv,
                depth = reachedDepth
            )
        }
    }

    suspend fun getBotMove(
        fen: String,
        elo: Int,
        unlimited: Boolean
    ): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (process?.isAlive != true && !startLocked(currentThreads, currentHash)) {
                return@withLock ""
            }

            if (unlimited) {
                sendLocked("setoption name UCI_LimitStrength value false")
                sendLocked("setoption name Skill Level value 20")
                sendLocked("setoption name MultiPV value 1")
                sendLocked("isready")
                readUntilLocked("readyok")
                sendLocked("position fen $fen")
                sendLocked("go movetime 850")
                return@withLock readBestMoveLocked()
            }

            if (elo >= 1320) {
                val clampedElo = elo.coerceIn(1320, 3190)
                sendLocked("setoption name UCI_LimitStrength value true")
                sendLocked("setoption name UCI_Elo value $clampedElo")
                sendLocked("setoption name MultiPV value 1")
                sendLocked("isready")
                readUntilLocked("readyok")
                sendLocked("position fen $fen")
                sendLocked("go movetime 450")
                return@withLock readBestMoveLocked()
            }

            // Для рейтингов 400..1319 имитируем живые ошибки через Skill Level + малую глубину + MultiPV
            val skill = ((elo - 400) / 220).coerceIn(0, 4)
            val depth = when {
                elo < 650 -> 1
                elo < 900 -> 2
                elo < 1150 -> 3
                else -> 5
            }
            sendLocked("setoption name UCI_LimitStrength value false")
            sendLocked("setoption name Skill Level value $skill")
            sendLocked("setoption name MultiPV value 3")
            sendLocked("isready")
            readUntilLocked("readyok")
            sendLocked("position fen $fen")
            sendLocked("go depth $depth movetime 250")

            val candidates = linkedMapOf<Int, String>()
            var fallbackBest = ""
            val r = reader ?: return@withLock ""
            while (true) {
                val line = r.readLine() ?: break
                if (line.startsWith("info ") && line.contains(" multipv ") && line.contains(" pv ")) {
                    val mpv = Regex("multipv (\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull()
                    val firstMove = line.substringAfter(" pv ").trim().split(" ").firstOrNull()
                    if (mpv != null && !firstMove.isNullOrBlank()) {
                        candidates[mpv] = firstMove
                    }
                } else if (line.startsWith("bestmove ")) {
                    fallbackBest = line.split(" ").getOrNull(1).orEmpty()
                    break
                }
            }
            sendLocked("setoption name MultiPV value 1")

            if (candidates.size >= 2) {
                val roll = Random.nextInt(100)
                val secondChance = ((1320 - elo) / 14).coerceIn(10, 55)
                val thirdChance = ((1320 - elo) / 28).coerceIn(0, 25)
                when {
                    roll < thirdChance && candidates.containsKey(3) -> return@withLock candidates[3]!!
                    roll < thirdChance + secondChance && candidates.containsKey(2) -> return@withLock candidates[2]!!
                }
            }
            fallbackBest.ifBlank { candidates[1].orEmpty() }
        }
    }

    /**
     * Вычисляет главную угрозу соперника (красная стрелка):
     * временно передаёт ход сопернику (null-move) и смотрит его сильнейшее нападение.
     */
    suspend fun findOpponentThreat(fenCurrentTurn: String): String = withContext(Dispatchers.IO) {
        val board = Board()
        try {
            board.loadFromFen(fenCurrentTurn)
        } catch (_: Exception) {
            return@withContext ""
        }
        // Если король уже под шахом, null-move нелегален
        if (board.isKingAttacked || board.isMated || board.isDraw) return@withContext ""

        val parts = fenCurrentTurn.split(" ").toMutableList()
        if (parts.size < 4) return@withContext ""
        parts[1] = if (parts[1] == "w") "b" else "w"
        parts[3] = "-" // сброс en passant при передаче хода
        val nullMoveFen = parts.joinToString(" ")

        // Проверяем валидность FEN после смены очереди хода
        val checkBoard = Board()
        try {
            checkBoard.loadFromFen(nullMoveFen)
            if (checkBoard.isKingAttacked) return@withContext ""
        } catch (_: Exception) {
            return@withContext ""
        }

        val threatEval = analyzePosition(nullMoveFen, depth = 8, moveTimeMs = 200L)
        val threatMove = threatEval.bestMoveUci
        if (threatMove.length < 4) return@withContext ""

        // Показываем стрелку угрозы только если это реальное взятие, мат или резкий перевес
        val toSq = threatMove.substring(2, 4).uppercase()
        val isCapture = try {
            val sq = com.github.bhlangonijr.chesslib.Square.valueOf(toSq)
            checkBoard.getPiece(sq) != com.github.bhlangonijr.chesslib.Piece.NONE
        } catch (_: Exception) {
            false
        }

        val significant = isCapture ||
            threatEval.mateWhite != null ||
            kotlin.math.abs(threatEval.scoreCpWhite) >= 130

        if (significant) threatMove else ""
    }

    private fun readBestMoveLocked(): String {
        val r = reader ?: return ""
        while (true) {
            val line = r.readLine() ?: return ""
            if (line.startsWith("bestmove ")) {
                val mv = line.split(" ").getOrNull(1).orEmpty().trim()
                return if (mv == "(none)") "" else mv
            }
        }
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

    private data class ParsedInfo(val depth: Int, val cp: Int, val mate: Int?, val pv: String)

    private fun parseInfoLine(line: String): ParsedInfo? {
        val tokens = line.split(" ")
        var depth = 0
        var cp = 0
        var mate: Int? = null
        var pv = ""

        var i = 0
        while (i < tokens.size) {
            when (tokens[i]) {
                "depth" -> if (i + 1 < tokens.size) depth = tokens[i + 1].toIntOrNull() ?: depth
                "score" -> {
                    if (i + 2 < tokens.size) {
                        when (tokens[i + 1]) {
                            "cp" -> {
                                cp = tokens[i + 2].toIntOrNull() ?: 0
                                mate = null
                            }
                            "mate" -> {
                                mate = tokens[i + 2].toIntOrNull()
                                cp = if ((mate ?: 0) >= 0) 10000 else -10000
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
        return if (depth > 0) ParsedInfo(depth, cp, mate, pv) else null
    }

    fun destroy() {
        destroyLocked()
    }

    private fun destroyLocked() {
        try {
            writer?.write("quit\n")
            writer?.flush()
        } catch (_: Exception) {
        }
        try {
            process?.destroy()
        } catch (_: Exception) {
        }
        process = null
        writer = null
        reader = null
    }
}
