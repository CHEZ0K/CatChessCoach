package ru.chezok.catchess

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import com.github.bhlangonijr.chesslib.PieceType
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.Square
import com.github.bhlangonijr.chesslib.move.Move
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.random.Random

enum class AppScreen {
    GAME, SETTINGS, HISTORY, REVIEW
}

data class PendingPromotion(
    val from: Square,
    val to: Square,
    val isWhite: Boolean
)

data class GameUiState(
    val screen: AppScreen = AppScreen.GAME,
    val settings: AppSettings = AppSettings(),
    val coaches: List<CoachProfile> = emptyList(),
    val activeCoach: CoachProfile = CoachProfile(
        id = 1L,
        name = DefaultCoachData.CAT_NAME,
        systemPrompt = DefaultCoachData.CAT_SYSTEM_PROMPT,
        isDefault = true
    ),
    val currentGameId: Long = 0L,
    val playerSide: Side = Side.WHITE,
    val currentFen: String = Board().fen,
    val displayFen: String = Board().fen,
    val moves: List<MoveRecord> = emptyList(),
    val viewPlyIndex: Int = -1, // -1 = стартовая позиция, 0..N-1 = индекс в moves
    val selectedSquare: Square? = null,
    val legalTargets: Set<Square> = emptySet(),
    val pendingPromotion: PendingPromotion? = null,
    val evalCpWhite: Int = 20,
    val evalMateWhite: Int? = null,
    val hintArrowUci: String = "",
    val threatArrowUci: String = "",
    val manualHintArrowUci: String = "",
    val coachMessage: String = "Мур... Снова за доской. Делай первый ход, посмотрим, чему ты научился.",
    val coachSource: String = "FALLBACK",
    val isCoachThinking: Boolean = false,
    val isBotThinking: Boolean = false,
    val isEngineReady: Boolean = false,
    val engineStatus: String = "Запуск Stockfish...",
    val gameResult: String = "*",
    val gameTermination: String = "",
    val openingEco: String = "",
    val openingName: String = "",
    val whiteAccuracy: Double = 0.0,
    val blackAccuracy: Double = 0.0,
    val showQuickSettings: Boolean = false,
    val showResignDialog: Boolean = false,
    val apiTestResult: String = "",
    val isTestingApi: Boolean = false,
    val cacheCount: Int = 0,
    val savedGames: List<GameRecord> = emptyList(),
    val reviewGame: GameRecord? = null,
    val reviewPlyIndex: Int = -1
)

class ChessViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = SettingsStore(application)
    private val db = DatabaseHelper(application)
    private val engine = StockfishEngine(application)
    private val coachClient = GeminiCoachClient(application, db)

    private val _ui = MutableStateFlow(GameUiState())
    val ui: StateFlow<GameUiState> = _ui.asStateFlow()

    private var board = Board()
    private var lastPositionEval = EngineEval(scoreCpWhite = 20)
    private var activeJob: Job? = null
    private var coachJob: Job? = null

    init {
        viewModelScope.launch {
            val loadedSettings = settingsStore.load()
            val coaches = withContext(Dispatchers.IO) { db.getAllCoaches() }
            val activeCoach = coaches.firstOrNull { it.id == loadedSettings.activeCoachId } ?: coaches.first()
            val cacheCnt = withContext(Dispatchers.IO) { db.getCacheCount() }
            val history = withContext(Dispatchers.IO) { db.getAllGamesSummary() }

            _ui.update {
                it.copy(
                    settings = loadedSettings,
                    coaches = coaches,
                    activeCoach = activeCoach,
                    cacheCount = cacheCnt,
                    savedGames = history
                )
            }

            val ok = engine.ensureStarted(loadedSettings.engineThreads, loadedSettings.engineHashMb)
            _ui.update {
                it.copy(
                    isEngineReady = ok,
                    engineStatus = engine.engineStatus
                )
            }
            startNewGame()
        }
    }

    // --- Навигация ---

    fun openScreen(screen: AppScreen) {
        if (screen == AppScreen.HISTORY) {
            refreshHistory()
        }
        if (screen == AppScreen.SETTINGS) {
            refreshCacheCount()
        }
        _ui.update { it.copy(screen = screen, showQuickSettings = false) }
    }

    fun toggleQuickSettings(show: Boolean) {
        _ui.update { it.copy(showQuickSettings = show) }
    }

    fun toggleResignDialog(show: Boolean) {
        _ui.update { it.copy(showResignDialog = show) }
    }

    // --- Настройки ---

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_ui.value.settings)
        settingsStore.save(next)
        val coaches = _ui.value.coaches
        val activeCoach = coaches.firstOrNull { it.id == next.activeCoachId } ?: _ui.value.activeCoach
        _ui.update { it.copy(settings = next, activeCoach = activeCoach) }

        viewModelScope.launch {
            engine.ensureStarted(next.engineThreads, next.engineHashMb)
        }
    }

    fun saveCoachProfile(coach: CoachProfile) {
        viewModelScope.launch {
            val savedId = withContext(Dispatchers.IO) { db.saveCoach(coach) }
            val all = withContext(Dispatchers.IO) { db.getAllCoaches() }
            val selected = all.firstOrNull { it.id == savedId } ?: all.first()
            val updatedSettings = _ui.value.settings.copy(activeCoachId = selected.id)
            settingsStore.save(updatedSettings)
            _ui.update {
                it.copy(
                    coaches = all,
                    activeCoach = selected,
                    settings = updatedSettings
                )
            }
        }
    }

    fun deleteCoachProfile(coachId: Long) {
        if (coachId == 1L) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.deleteCoach(coachId) }
            val all = withContext(Dispatchers.IO) { db.getAllCoaches() }
            val fallbackCoach = all.first()
            val updatedSettings = if (_ui.value.settings.activeCoachId == coachId) {
                _ui.value.settings.copy(activeCoachId = fallbackCoach.id).also { settingsStore.save(it) }
            } else {
                _ui.value.settings
            }
            _ui.update {
                it.copy(
                    coaches = all,
                    activeCoach = all.firstOrNull { c -> c.id == updatedSettings.activeCoachId } ?: fallbackCoach,
                    settings = updatedSettings
                )
            }
            refreshCacheCount()
        }
    }

    fun copyImageToInternalStorage(uri: Uri, prefix: String): String? {
        return try {
            val ctx = getApplication<Application>()
            val input = ctx.contentResolver.openInputStream(uri) ?: return null
            val outFile = File(ctx.filesDir, "${prefix}_${System.currentTimeMillis()}.jpg")
            input.use { inp ->
                FileOutputStream(outFile).use { out ->
                    inp.copyTo(out)
                }
            }
            outFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    fun testApi() {
        val s = _ui.value.settings
        _ui.update { it.copy(isTestingApi = true, apiTestResult = "Проверка соединения...") }
        viewModelScope.launch {
            val (ok, msg) = coachClient.testConnection(s.apiEndpoint, s.apiModel, s.apiKey)
            _ui.update {
                it.copy(
                    isTestingApi = false,
                    apiTestResult = if (ok) "Успешно: $msg" else "Ошибка: $msg"
                )
            }
        }
    }

    fun clearPhraseCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.clearPhraseCache() }
            refreshCacheCount()
        }
    }

    fun exportCacheJson(): String = db.exportCacheToJson()

    fun importCacheJson(json: String): String {
        return try {
            val count = db.importCacheFromJson(json)
            refreshCacheCount()
            "Импортировано фраз: $count"
        } catch (e: Exception) {
            "Ошибка JSON: ${e.message}"
        }
    }

    private fun refreshCacheCount() {
        viewModelScope.launch {
            val cnt = withContext(Dispatchers.IO) { db.getCacheCount() }
            _ui.update { it.copy(cacheCount = cnt) }
        }
    }

    // --- Новая партия ---

    fun startNewGame() {
        activeJob?.cancel()
        coachJob?.cancel()

        board = Board()
        lastPositionEval = EngineEval(scoreCpWhite = 20)
        val s = _ui.value.settings
        val side = when (s.playerSide) {
            "BLACK" -> Side.BLACK
            "RANDOM" -> if (Random.nextBoolean()) Side.WHITE else Side.BLACK
            else -> Side.WHITE
        }

        _ui.update {
            it.copy(
                screen = AppScreen.GAME,
                currentGameId = 0L,
                playerSide = side,
                currentFen = board.fen,
                displayFen = board.fen,
                moves = emptyList(),
                viewPlyIndex = -1,
                selectedSquare = null,
                legalTargets = emptySet(),
                pendingPromotion = null,
                evalCpWhite = 20,
                evalMateWhite = null,
                hintArrowUci = "",
                threatArrowUci = "",
                manualHintArrowUci = "",
                isBotThinking = false,
                gameResult = "*",
                gameTermination = "",
                openingEco = "",
                openingName = "",
                whiteAccuracy = 0.0,
                blackAccuracy = 0.0,
                showResignDialog = false
            )
        }

        activeJob = viewModelScope.launch {
            engine.newGame()
            // Стартовая реплика тренера
            val sideRu = if (side == Side.WHITE) "белыми" else "чёрными"
            val eloLabel = if (s.botUnlimited) "максимальной силе" else "${s.botElo} Эло"
            requestCoachComment(
                eventType = "start",
                phase = "opening",
                ecoCode = "",
                factSummary = "Началась новая партия. Игрок играет $sideRu против бота на $eloLabel. Поприветствуй игрока перед первым ходом.",
                attachToMoveIndex = null
            )

            // Базовая оценка стартовой позиции для стрелки подсказки
            if (side == Side.WHITE) {
                val initEval = engine.analyzePosition(board.fen, depth = 10, moveTimeMs = 250L)
                lastPositionEval = initEval
                _ui.update { it.copy(hintArrowUci = initEval.bestMoveUci) }
            } else {
                // Игрок играет чёрными — бот ходит первым
                performBotTurn()
            }
        }
    }

    // --- Взаимодействие с доской ---

    fun onSquareTap(sq: Square) {
        val state = _ui.value
        if (state.gameResult != "*" || state.isBotThinking) return

        // Если смотрим старый ход — возвращаемся в актуальную позицию
        if (state.viewPlyIndex != state.moves.size - 1) {
            jumpToPly(state.moves.size - 1)
            return
        }

        if (board.sideToMove != state.playerSide) return

        val selected = state.selectedSquare
        if (selected != null) {
            if (selected == sq) {
                _ui.update { it.copy(selectedSquare = null, legalTargets = emptySet()) }
                return
            }
            if (sq in state.legalTargets) {
                tryPlayerMove(selected, sq)
                return
            }
        }

        val piece = board.getPiece(sq)
        if (piece != Piece.NONE && piece.pieceSide == state.playerSide) {
            val targets = board.legalMoves()
                .filter { it.from == sq }
                .map { it.to }
                .toSet()
            _ui.update { it.copy(selectedSquare = sq, legalTargets = targets) }
        } else {
            _ui.update { it.copy(selectedSquare = null, legalTargets = emptySet()) }
        }
    }

    fun onPieceDrop(from: Square, to: Square) {
        val state = _ui.value
        if (state.gameResult != "*" || state.isBotThinking) return
        if (state.viewPlyIndex != state.moves.size - 1) return
        if (board.sideToMove != state.playerSide) return
        if (from == to) return

        val legal = board.legalMoves().any { it.from == from && it.to == to }
        if (legal) {
            tryPlayerMove(from, to)
        } else {
            _ui.update { it.copy(selectedSquare = null, legalTargets = emptySet()) }
        }
    }

    private fun tryPlayerMove(from: Square, to: Square) {
        val matching = board.legalMoves().filter { it.from == from && it.to == to }
        if (matching.isEmpty()) return

        // Проверка на превращение пешки
        if (matching.size > 1 && matching.any { it.promotion != Piece.NONE }) {
            _ui.update {
                it.copy(
                    selectedSquare = null,
                    legalTargets = emptySet(),
                    pendingPromotion = PendingPromotion(from, to, board.sideToMove == Side.WHITE)
                )
            }
            return
        }

        executePlayerMove(matching.first())
    }

    fun confirmPromotion(pieceType: PieceType) {
        val pending = _ui.value.pendingPromotion ?: return
        val promoPiece = when (pieceType) {
            PieceType.QUEEN -> if (pending.isWhite) Piece.WHITE_QUEEN else Piece.BLACK_QUEEN
            PieceType.ROOK -> if (pending.isWhite) Piece.WHITE_ROOK else Piece.BLACK_ROOK
            PieceType.BISHOP -> if (pending.isWhite) Piece.WHITE_BISHOP else Piece.BLACK_BISHOP
            PieceType.KNIGHT -> if (pending.isWhite) Piece.WHITE_KNIGHT else Piece.BLACK_KNIGHT
            else -> if (pending.isWhite) Piece.WHITE_QUEEN else Piece.BLACK_QUEEN
        }
        val move = board.legalMoves().firstOrNull {
            it.from == pending.from && it.to == pending.to && it.promotion == promoPiece
        }
        _ui.update { it.copy(pendingPromotion = null) }
        if (move != null) executePlayerMove(move)
    }

    fun dismissPromotion() {
        _ui.update { it.copy(pendingPromotion = null) }
    }

    private fun executePlayerMove(move: Move) {
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            val s = _ui.value.settings
            val boardBefore = board.clone()
            val fenBefore = boardBefore.fen
            val moverSide = boardBefore.sideToMove
            val sideStr = if (moverSide == Side.WHITE) "W" else "B"
            val san = MoveAnalyzer.moveToSan(boardBefore, move)
            val uci = move.toString()

            // Убеждаемся, что у нас есть оценка позиции ДО хода
            val evalBefore = if (lastPositionEval.bestMoveUci.isNotBlank() || _ui.value.moves.isNotEmpty()) {
                lastPositionEval
            } else {
                engine.analyzePosition(fenBefore, depth = s.analysisDepth.coerceAtMost(12), moveTimeMs = 300L)
            }

            board.doMove(move)
            val fenAfter = board.fen
            val ply = _ui.value.moves.size + 1

            _ui.update {
                it.copy(
                    currentFen = fenAfter,
                    displayFen = fenAfter,
                    selectedSquare = null,
                    legalTargets = emptySet(),
                    manualHintArrowUci = "",
                    isBotThinking = !isGameOver(board)
                )
            }

            // Анализируем позицию ПОСЛЕ хода игрока
            val evalAfter = if (board.isMated) {
                val mateVal = if (moverSide == Side.WHITE) 1 else -1
                EngineEval(scoreCpWhite = mateVal * 10000, mateWhite = mateVal, depth = s.analysisDepth)
            } else if (board.isDraw) {
                EngineEval(scoreCpWhite = 0, mateWhite = null, depth = s.analysisDepth)
            } else {
                engine.analyzePosition(fenAfter, depth = s.analysisDepth, moveTimeMs = 420L)
            }
            lastPositionEval = evalAfter

            val uciList = _ui.value.moves.map { it.uci } + uci
            val exactOpening = OpeningBook.exactMatch(uciList)
            val latestOpening = OpeningBook.latestMatch(uciList)

            val winBefore = MoveAnalyzer.winPercentForSide(evalBefore.scoreCpWhite, evalBefore.mateWhite, sideStr)
            val winAfter = MoveAnalyzer.winPercentForSide(evalAfter.scoreCpWhite, evalAfter.mateWhite, sideStr)
            val acc = if (exactOpening != null) 100.0 else MoveAnalyzer.moveAccuracy(winBefore, winAfter)

            val moveClass = MoveAnalyzer.classifyMove(
                isBook = exactOpening != null,
                playedUci = uci,
                bestMoveUci = evalBefore.bestMoveUci,
                winBeforeMover = winBefore,
                winAfterMover = winAfter,
                boardBefore = boardBefore,
                boardAfter = board,
                moverSide = moverSide
            )

            val bestBeforeSan = MoveAnalyzer.uciToSan(fenBefore, evalBefore.bestMoveUci)

            val record = MoveRecord(
                ply = ply,
                side = sideStr,
                uci = uci,
                san = san,
                fenBefore = fenBefore,
                fenAfter = fenAfter,
                evalCpBefore = evalBefore.scoreCpWhite,
                mateBefore = evalBefore.mateWhite,
                evalCpAfter = evalAfter.scoreCpWhite,
                mateAfter = evalAfter.mateWhite,
                winProbBefore = winBefore,
                winProbAfter = winAfter,
                accuracy = acc,
                moveClass = moveClass,
                bestMoveUci = evalBefore.bestMoveUci,
                bestMoveSan = bestBeforeSan,
                threatMoveUci = "",
                threatMoveSan = "",
                openingEco = latestOpening?.eco.orEmpty(),
                openingName = latestOpening?.nameRu.orEmpty(),
                coachText = "",
                coachSource = "NONE",
                coachId = _ui.value.activeCoach.id,
                depth = evalAfter.depth
            )

            val updatedMoves = _ui.value.moves + record
            val moveIdx = updatedMoves.lastIndex
            val (wAcc, bAcc) = computeAccuracies(updatedMoves)

            _ui.update {
                it.copy(
                    moves = updatedMoves,
                    viewPlyIndex = moveIdx,
                    evalCpWhite = evalAfter.scoreCpWhite,
                    evalMateWhite = evalAfter.mateWhite,
                    openingEco = latestOpening?.eco ?: it.openingEco,
                    openingName = latestOpening?.nameRu ?: it.openingName,
                    whiteAccuracy = wAcc,
                    blackAccuracy = bAcc
                )
            }

            // Проверяем окончание партии после хода игрока
            val endInfo = detectGameEnd(board)
            if (endInfo != null) {
                finishGame(endInfo.first, endInfo.second, moveIdx)
                return@launch
            }

            // Комментарий тренера по ходу игрока (в фоне, не тормозит бота)
            val phase = MoveAnalyzer.detectPhase(fenAfter, ply)
            val evalFormatted = MoveAnalyzer.formatEval(evalAfter.scoreCpWhite, evalAfter.mateWhite)
            val fact = buildString {
                append("Игрок сделал ход $san. ")
                append("Классификация Stockfish: ${moveClass.titleRu}. ")
                if (exactOpening != null) append("Дебют: ${exactOpening.nameRu} (${exactOpening.eco}). ")
                append("Оценка позиции: $evalFormatted (положительная в пользу белых). ")
                if (moveClass in listOf(MoveClass.INACCURACY, MoveClass.MISTAKE, MoveClass.MISS, MoveClass.BLUNDER) && bestBeforeSan.isNotBlank()) {
                    append("Сильнее было пойти $bestBeforeSan. ")
                }
                if (board.isKingAttacked) append("Объявлен шах. ")
            }
            requestCoachComment(
                eventType = moveClass.eventTag,
                phase = phase,
                ecoCode = exactOpening?.eco.orEmpty(),
                factSummary = fact,
                attachToMoveIndex = moveIdx
            )

            persistCurrentGame()

            // Небольшая пауза для естественного ритма и ход бота
            delay(260)
            performBotTurn()
        }
    }

    private suspend fun performBotTurn() {
        val s = _ui.value.settings
        if (isGameOver(board)) {
            _ui.update { it.copy(isBotThinking = false) }
            return
        }

        _ui.update { it.copy(isBotThinking = true) }

        val boardBefore = board.clone()
        val fenBefore = boardBefore.fen
        val evalBefore = lastPositionEval
        val botSide = boardBefore.sideToMove
        val sideStr = if (botSide == Side.WHITE) "W" else "B"

        var botUci = engine.getBotMove(fenBefore, s.botElo, s.botUnlimited)
        var move = MoveAnalyzer.uciToMove(board, botUci)
        if (move == null) {
            val legal = board.legalMoves()
            if (legal.isEmpty()) {
                _ui.update { it.copy(isBotThinking = false) }
                return
            }
            move = legal.first()
            botUci = move.toString()
        }

        val san = MoveAnalyzer.moveToSan(boardBefore, move)
        board.doMove(move)
        val fenAfter = board.fen
        val ply = _ui.value.moves.size + 1

        // Оценка после хода бота + лучший ответ игрока + главная угроза бота
        val evalAfter = if (board.isMated) {
            val mateVal = if (botSide == Side.WHITE) 1 else -1
            EngineEval(scoreCpWhite = mateVal * 10000, mateWhite = mateVal, depth = s.analysisDepth)
        } else if (board.isDraw) {
            EngineEval(scoreCpWhite = 0, mateWhite = null, depth = s.analysisDepth)
        } else {
            engine.analyzePosition(fenAfter, depth = s.analysisDepth, moveTimeMs = 420L)
        }
        lastPositionEval = evalAfter

        val threatUci = if (!isGameOver(board)) engine.findOpponentThreat(fenAfter) else ""
        val threatSan = if (threatUci.isNotBlank()) MoveAnalyzer.uciToSan(fenAfter, threatUci) else ""

        val uciList = _ui.value.moves.map { it.uci } + botUci
        val exactOpening = OpeningBook.exactMatch(uciList)
        val latestOpening = OpeningBook.latestMatch(uciList)

        val winBefore = MoveAnalyzer.winPercentForSide(evalBefore.scoreCpWhite, evalBefore.mateWhite, sideStr)
        val winAfter = MoveAnalyzer.winPercentForSide(evalAfter.scoreCpWhite, evalAfter.mateWhite, sideStr)
        val acc = if (exactOpening != null) 100.0 else MoveAnalyzer.moveAccuracy(winBefore, winAfter)

        val moveClass = MoveAnalyzer.classifyMove(
            isBook = exactOpening != null,
            playedUci = botUci,
            bestMoveUci = evalBefore.bestMoveUci,
            winBeforeMover = winBefore,
            winAfterMover = winAfter,
            boardBefore = boardBefore,
            boardAfter = board,
            moverSide = botSide
        )

        val bestReplySan = MoveAnalyzer.uciToSan(fenAfter, evalAfter.bestMoveUci)

        val record = MoveRecord(
            ply = ply,
            side = sideStr,
            uci = botUci,
            san = san,
            fenBefore = fenBefore,
            fenAfter = fenAfter,
            evalCpBefore = evalBefore.scoreCpWhite,
            mateBefore = evalBefore.mateWhite,
            evalCpAfter = evalAfter.scoreCpWhite,
            mateAfter = evalAfter.mateWhite,
            winProbBefore = winBefore,
            winProbAfter = winAfter,
            accuracy = acc,
            moveClass = moveClass,
            bestMoveUci = evalAfter.bestMoveUci,
            bestMoveSan = bestReplySan,
            threatMoveUci = threatUci,
            threatMoveSan = threatSan,
            openingEco = latestOpening?.eco.orEmpty(),
            openingName = latestOpening?.nameRu.orEmpty(),
            coachText = "",
            coachSource = "NONE",
            coachId = _ui.value.activeCoach.id,
            depth = evalAfter.depth
        )

        val updatedMoves = _ui.value.moves + record
        val moveIdx = updatedMoves.lastIndex
        val (wAcc, bAcc) = computeAccuracies(updatedMoves)

        _ui.update {
            it.copy(
                currentFen = fenAfter,
                displayFen = fenAfter,
                moves = updatedMoves,
                viewPlyIndex = moveIdx,
                evalCpWhite = evalAfter.scoreCpWhite,
                evalMateWhite = evalAfter.mateWhite,
                hintArrowUci = evalAfter.bestMoveUci,
                threatArrowUci = threatUci,
                openingEco = latestOpening?.eco ?: it.openingEco,
                openingName = latestOpening?.nameRu ?: it.openingName,
                whiteAccuracy = wAcc,
                blackAccuracy = bAcc,
                isBotThinking = false
            )
        }

        val endInfo = detectGameEnd(board)
        if (endInfo != null) {
            finishGame(endInfo.first, endInfo.second, moveIdx)
            return
        }

        // Если бот зевнул или создал острую угрозу/дебют — тренер комментирует и ответ бота
        if (exactOpening != null || moveClass in listOf(MoveClass.BLUNDER, MoveClass.MISTAKE) || threatUci.isNotBlank() || ply == 1) {
            val phase = MoveAnalyzer.detectPhase(fenAfter, ply)
            val evalFormatted = MoveAnalyzer.formatEval(evalAfter.scoreCpWhite, evalAfter.mateWhite)
            val fact = buildString {
                append("Соперник (бот) ответил ходом $san (${moveClass.titleRu}). ")
                if (exactOpening != null) append("Дебют: ${exactOpening.nameRu} (${exactOpening.eco}). ")
                append("Текущая оценка: $evalFormatted. ")
                if (threatSan.isNotBlank()) append("Главная угроза соперника: $threatSan. ")
                if (bestReplySan.isNotBlank()) append("Лучший ответ для игрока: $bestReplySan. ")
            }
            requestCoachComment(
                eventType = if (exactOpening != null) "book" else moveClass.eventTag,
                phase = phase,
                ecoCode = exactOpening?.eco.orEmpty(),
                factSummary = fact,
                attachToMoveIndex = moveIdx
            )
        }

        persistCurrentGame()
    }

    // --- Подсказка, Отмена, Сдача, Навигация по ходам ---

    fun requestHint() {
        val state = _ui.value
        if (state.gameResult != "*" || state.isBotThinking) return
        if (state.viewPlyIndex != state.moves.size - 1) {
            jumpToPly(state.moves.size - 1)
        }
        viewModelScope.launch {
            val eval = engine.analyzePosition(board.fen, depth = state.settings.analysisDepth, moveTimeMs = 450L)
            val bestUci = eval.bestMoveUci
            if (bestUci.length < 4) return@launch
            val bestSan = MoveAnalyzer.uciToSan(board.fen, bestUci)
            _ui.update { it.copy(manualHintArrowUci = bestUci, hintArrowUci = bestUci) }

            val phase = MoveAnalyzer.detectPhase(board.fen, state.moves.size)
            val evalFmt = MoveAnalyzer.formatEval(eval.scoreCpWhite, eval.mateWhite)
            requestCoachComment(
                eventType = "hint",
                phase = phase,
                ecoCode = "",
                factSummary = "Игрок нажал Подсказку. Stockfish советует ход $bestSan (оценка $evalFmt). Коротко и в образе объясни, зачем этот ход.",
                attachToMoveIndex = null
            )
        }
    }

    fun undoLastTurn() {
        val state = _ui.value
        if (state.moves.isEmpty() || state.isBotThinking) return
        activeJob?.cancel()
        coachJob?.cancel()

        val playerSideStr = if (state.playerSide == Side.WHITE) "W" else "B"
        val mutableMoves = state.moves.toMutableList()
        if (mutableMoves.isEmpty()) return

        // Откатываем ответ бота + последний ход игрока
        if (mutableMoves.last().side != playerSideStr) {
            mutableMoves.removeAt(mutableMoves.lastIndex)
        }
        if (mutableMoves.isNotEmpty() && mutableMoves.last().side == playerSideStr) {
            mutableMoves.removeAt(mutableMoves.lastIndex)
        }

        val newFen = mutableMoves.lastOrNull()?.fenAfter ?: Board().fen
        board = Board()
        board.loadFromFen(newFen)

        val lastRec = mutableMoves.lastOrNull()
        val (wAcc, bAcc) = computeAccuracies(mutableMoves)

        _ui.update {
            it.copy(
                currentFen = newFen,
                displayFen = newFen,
                moves = mutableMoves,
                viewPlyIndex = mutableMoves.lastIndex,
                selectedSquare = null,
                legalTargets = emptySet(),
                manualHintArrowUci = "",
                hintArrowUci = lastRec?.bestMoveUci.orEmpty(),
                threatArrowUci = lastRec?.threatMoveUci.orEmpty(),
                evalCpWhite = lastRec?.evalCpAfter ?: 20,
                evalMateWhite = lastRec?.mateAfter,
                whiteAccuracy = wAcc,
                blackAccuracy = bAcc,
                gameResult = "*",
                gameTermination = "",
                coachMessage = lastRec?.coachText?.ifBlank { "Ход отменён. Попробуй сыграть точнее." }
                    ?: "Вернулись в начало. Твой ход."
            )
        }

        viewModelScope.launch {
            lastPositionEval = engine.analyzePosition(board.fen, depth = 10, moveTimeMs = 250L)
            persistCurrentGame()
        }
    }

    fun resignGame() {
        val state = _ui.value
        if (state.gameResult != "*") return
        activeJob?.cancel()
        val result = if (state.playerSide == Side.WHITE) "0-1" else "1-0"
        _ui.update { it.copy(showResignDialog = false, isBotThinking = false) }
        viewModelScope.launch {
            finishGame(result, "Сдача", state.moves.lastIndex.takeIf { it >= 0 })
        }
    }

    fun jumpToPly(index: Int) {
        val moves = _ui.value.moves
        val clamped = index.coerceIn(-1, moves.lastIndex)
        val rec = if (clamped >= 0) moves[clamped] else null
        val fen = rec?.fenAfter ?: Board().fen

        _ui.update {
            it.copy(
                viewPlyIndex = clamped,
                displayFen = fen,
                selectedSquare = null,
                legalTargets = emptySet(),
                evalCpWhite = rec?.evalCpAfter ?: 20,
                evalMateWhite = rec?.mateAfter,
                coachMessage = rec?.coachText?.takeIf { t -> t.isNotBlank() } ?: it.coachMessage,
                coachSource = rec?.coachSource?.takeIf { s -> s != "NONE" } ?: it.coachSource
            )
        }
    }

    fun stepPrev() = jumpToPly(_ui.value.viewPlyIndex - 1)
    fun stepNext() = jumpToPly(_ui.value.viewPlyIndex + 1)

    // --- Завершение и сохранение партии ---

    private suspend fun finishGame(result: String, termination: String, attachMoveIndex: Int?) {
        val state = _ui.value
        val playerWon = (result == "1-0" && state.playerSide == Side.WHITE) ||
            (result == "0-1" && state.playerSide == Side.BLACK)
        val isDraw = result == "1/2-1/2"
        val eventTag = when {
            termination == "Сдача" -> "resign"
            isDraw -> "draw"
            playerWon -> "win"
            else -> "loss"
        }

        _ui.update {
            it.copy(
                gameResult = result,
                gameTermination = termination,
                isBotThinking = false
            )
        }

        val fact = "Партия завершена. Результат: $result ($termination). " +
            "Точность белых: ${state.whiteAccuracy.toInt()}%, чёрных: ${state.blackAccuracy.toInt()}%. " +
            "Подведи короткий итог в своём характере."

        requestCoachComment(
            eventType = eventTag,
            phase = "endgame",
            ecoCode = "",
            factSummary = fact,
            attachToMoveIndex = attachMoveIndex
        )
        persistCurrentGame()
        refreshHistory()
    }

    private fun requestCoachComment(
        eventType: String,
        phase: String,
        ecoCode: String,
        factSummary: String,
        attachToMoveIndex: Int?
    ) {
        coachJob?.cancel()
        coachJob = viewModelScope.launch {
            _ui.update { it.copy(isCoachThinking = true) }
            val state = _ui.value
            val recent = state.moves.mapNotNull { it.coachText.takeIf(String::isNotBlank) }.takeLast(3)
            val reply = coachClient.requestCommentary(
                settings = state.settings,
                coach = state.activeCoach,
                eventType = eventType,
                phase = phase,
                ecoCode = ecoCode,
                factSummary = factSummary,
                recentDialogue = recent
            )

            _ui.update { current ->
                val updatedMoves = if (attachToMoveIndex != null && attachToMoveIndex in current.moves.indices) {
                    current.moves.toMutableList().apply {
                        this[attachToMoveIndex] = this[attachToMoveIndex].copy(
                            coachText = reply.text,
                            coachSource = reply.source
                        )
                    }
                } else {
                    current.moves
                }
                current.copy(
                    moves = updatedMoves,
                    coachMessage = reply.text,
                    coachSource = reply.source,
                    isCoachThinking = false
                )
            }

            if (attachToMoveIndex != null) {
                persistCurrentGame()
            }
            refreshCacheCount()
        }
    }

    private suspend fun persistCurrentGame() {
        val state = _ui.value
        if (state.moves.isEmpty()) return
        val record = GameRecord(
            id = state.currentGameId,
            playerColor = if (state.playerSide == Side.WHITE) "W" else "B",
            botElo = if (state.settings.botUnlimited) 0 else state.settings.botElo,
            coachId = state.activeCoach.id,
            coachName = state.activeCoach.name,
            result = state.gameResult,
            termination = state.gameTermination.ifBlank { "В процессе" },
            openingEco = state.openingEco,
            openingName = state.openingName,
            whiteAccuracy = state.whiteAccuracy,
            blackAccuracy = state.blackAccuracy,
            movesCount = state.moves.size,
            moves = state.moves
        )
        val withPgn = record.copy(pgn = MoveAnalyzer.buildPgn(record))
        val savedId = withContext(Dispatchers.IO) { db.saveFullGame(withPgn) }
        if (state.currentGameId == 0L) {
            _ui.update { it.copy(currentGameId = savedId) }
        }
    }

    // --- Журнал старых партий и разбор ---

    fun refreshHistory() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { db.getAllGamesSummary() }
            _ui.update { it.copy(savedGames = list) }
        }
    }

    fun openGameReview(gameId: Long) {
        viewModelScope.launch {
            val full = withContext(Dispatchers.IO) { db.getGameWithMoves(gameId) } ?: return@launch
            _ui.update {
                it.copy(
                    reviewGame = full,
                    reviewPlyIndex = full.moves.lastIndex,
                    screen = AppScreen.REVIEW
                )
            }
        }
    }

    fun setReviewPly(index: Int) {
        val game = _ui.value.reviewGame ?: return
        val clamped = index.coerceIn(-1, game.moves.lastIndex)
        _ui.update { it.copy(reviewPlyIndex = clamped) }
    }

    fun deleteSavedGame(gameId: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { db.deleteGame(gameId) }
            refreshHistory()
            if (_ui.value.reviewGame?.id == gameId) {
                _ui.update { it.copy(reviewGame = null, screen = AppScreen.HISTORY) }
            }
        }
    }

    fun exportReviewGameJson(): String {
        val g = _ui.value.reviewGame ?: return ""
        return db.exportGameToJson(g)
    }

    // --- Вспомогательные ---

    private fun isGameOver(b: Board): Boolean = b.isMated || b.isDraw

    private fun detectGameEnd(b: Board): Pair<String, String>? {
        return when {
            b.isMated -> {
                val winner = if (b.sideToMove == Side.WHITE) "0-1" else "1-0"
                winner to "Мат"
            }
            b.isStaleMate -> "1/2-1/2" to "Пат"
            b.isInsufficientMaterial -> "1/2-1/2" to "Недостаточно материала"
            b.isRepetition -> "1/2-1/2" to "Троекратное повторение"
            b.isDraw -> "1/2-1/2" to "Ничья"
            else -> null
        }
    }

    private fun computeAccuracies(moves: List<MoveRecord>): Pair<Double, Double> {
        val w = moves.filter { it.side == "W" }
        val b = moves.filter { it.side == "B" }
        val wAvg = if (w.isEmpty()) 0.0 else w.map { it.accuracy }.average()
        val bAvg = if (b.isEmpty()) 0.0 else b.map { it.accuracy }.average()
        return wAvg to bAvg
    }

    override fun onCleared() {
        super.onCleared()
        engine.destroy()
    }
}
