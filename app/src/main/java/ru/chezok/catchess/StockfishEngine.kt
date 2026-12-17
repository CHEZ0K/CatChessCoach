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
