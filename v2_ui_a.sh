#!/data/data/com.termux/files/usr/bin/bash
set -e
PKG_DIR="app/src/main/java/ru/chezok/catchess"

cat << 'INNER' > "$PKG_DIR/ChessViewModel.kt"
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

data class MoveAnimationState(
    val from: Square,
    val to: Square,
    val piece: Piece,
    val nonce: Long
)

data class GameUiState(
    val screen: AppScreen = AppScreen.GAME,
    val settings: AppSettings = AppSettings(),
    val skin: SkinBundle = SkinBundle(),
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
    val viewPlyIndex: Int = -1,
    val selectedSquare: Square? = null,
    val legalTargets: Set<Square> = emptySet(),
    val pendingPromotion: PendingPromotion? = null,
    val moveAnim: MoveAnimationState? = null,
    val evalCpWhite: Int = 20,
    val evalMateWhite: Int? = null,
    val currentWdl: String = "",
    val hintArrowUci: String = "",
    val threatArrowUci: String = "",
    val manualHintArrowUci: String = "",
    val coachMessage: String = "Мур... Снова за доской. Делай первый ход, посмотрим, чему ты научился.",
    val coachSource: String = "FALLBACK",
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
    private var lastEvalFen = ""
    private var lastHintFen = ""
    private var lastHintDepth = 0
    private var animCounter = 1L
    private var gameSessionId = 1L

    private var activeJob: Job? = null
    private val coachMutex = Mutex()

    init {
        viewModelScope.launch {
            val loadedSettings = settingsStore.load()
            val skin = withContext(Dispatchers.IO) {
                SkinLoader.load(application, loadedSettings.useExternalSkin, loadedSettings.skinPieceCropSquare)
            }
            val coaches = withContext(Dispatchers.IO) { db.getAllCoaches() }
            val activeCoach = coaches.firstOrNull { it.id == loadedSettings.activeCoachId } ?: coaches.first()
            val cacheCnt = withContext(Dispatchers.IO) { db.getCacheCount() }
            val history = withContext(Dispatchers.IO) { db.getAllGamesSummary() }

            _ui.update {
                it.copy(
                    settings = loadedSettings,
                    skin = skin,
                    coaches = coaches,
                    activeCoach = activeCoach,
                    cacheCount = cacheCnt,
                    savedGames = history
                )
            }

            val ok = engine.ensureStarted(loadedSettings)
            _ui.update {
                it.copy(isEngineReady = ok, engineStatus = engine.engineStatus)
            }
            startNewGame()
        }
    }

    fun openScreen(screen: AppScreen) {
        if (screen == AppScreen.HISTORY) refreshHistory()
        if (screen == AppScreen.SETTINGS) refreshCacheCount()
        _ui.update { it.copy(screen = screen, showQuickSettings = false) }
    }

    fun toggleQuickSettings(show: Boolean) {
        _ui.update { it.copy(showQuickSettings = show) }
    }

    fun toggleResignDialog(show: Boolean) {
        _ui.update { it.copy(showResignDialog = show) }
    }

    fun reloadSkin() {
        val s = _ui.value.settings
        viewModelScope.launch {
            val skin = withContext(Dispatchers.IO) {
                SkinLoader.load(getApplication(), s.useExternalSkin, s.skinPieceCropSquare)
            }
            _ui.update { it.copy(skin = skin) }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val prev = _ui.value.settings
        val next = transform(prev)
        settingsStore.save(next)
        val coaches = _ui.value.coaches
        val activeCoach = coaches.firstOrNull { it.id == next.activeCoachId } ?: _ui.value.activeCoach
        _ui.update { it.copy(settings = next, activeCoach = activeCoach) }

        if (prev.useExternalSkin != next.useExternalSkin || prev.skinPieceCropSquare != next.skinPieceCropSquare) {
            reloadSkin()
        }
        viewModelScope.launch {
            engine.ensureStarted(next)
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
                it.copy(coaches = all, activeCoach = selected, settings = updatedSettings)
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
            } else _ui.value.settings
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
            input.use { inp -> FileOutputStream(outFile).use { out -> inp.copyTo(out) } }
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

    fun importCacheJson(json: String): String = try {
        val count = db.importCacheFromJson(json)
        refreshCacheCount()
        "Импортировано фраз: $count"
    } catch (e: Exception) {
        "Ошибка JSON: ${e.message}"
    }

    private fun refreshCacheCount() {
        viewModelScope.launch {
            val cnt = withContext(Dispatchers.IO) { db.getCacheCount() }
            _ui.update { it.copy(cacheCount = cnt) }
        }
    }

    fun startNewGame() {
        activeJob?.cancel()
        gameSessionId++
        val sessionId = gameSessionId

        board = Board()
        lastPositionEval = EngineEval(scoreCpWhite = 20)
        lastEvalFen = ""
        lastHintFen = ""
        lastHintDepth = 0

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
                moveAnim = null,
                evalCpWhite = 20,
                evalMateWhite = null,
                currentWdl = "",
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
            val initEval = engine.analyzePosition(board.fen, s)
            lastPositionEval = initEval
            lastEvalFen = MoveAnalyzer.normalizeFen(board.fen)
            _ui.update {
                it.copy(
                    hintArrowUci = initEval.bestMoveUci,
                    evalCpWhite = initEval.scoreCpWhite,
                    evalMateWhite = initEval.mateWhite,
                    currentWdl = initEval.wdl
                )
            }

            val playerColorRu = if (side == Side.WHITE) "БЕЛЫМИ" else "ЧЁРНЫМИ"
            val botColorRu = if (side == Side.WHITE) "ЧЁРНЫМИ" else "БЕЛЫМИ"
            val eloLabel = if (s.botUnlimited || s.botMode == "MAX") "MAX" else "${s.botElo} Эло"
            enqueueCoachComment(
                sessionId = sessionId,
                eventType = "start",
                phase = "opening",
                ecoCode = "",
                factSummary = "Новая партия. ИГРОК играет $playerColorRu, ТЫ (бот-тренер) играешь $botColorRu на силе $eloLabel. Поприветствуй игрока.",
                attachToMoveIndex = null
            )

            if (side == Side.BLACK) {
                performBotTurn(sessionId)
            }
        }
    }

    fun onSquareTap(sq: Square) {
        val state = _ui.value
        if (state.gameResult != "*" || state.isBotThinking) return
        if (state.viewPlyIndex != state.moves.lastIndex) {
            jumpToPly(state.moves.lastIndex)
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
            val targets = board.legalMoves().filter { it.from == sq }.map { it.to }.toSet()
            _ui.update { it.copy(selectedSquare = sq, legalTargets = targets) }
        } else {
            _ui.update { it.copy(selectedSquare = null, legalTargets = emptySet()) }
        }
    }

    fun onPieceDrop(from: Square, to: Square) {
        val state = _ui.value
        if (state.gameResult != "*" || state.isBotThinking) return
        if (state.viewPlyIndex != state.moves.lastIndex) return
        if (board.sideToMove != state.playerSide) return
        if (from == to) return

        if (board.legalMoves().any { it.from == from && it.to == to }) {
            tryPlayerMove(from, to)
        } else {
            _ui.update { it.copy(selectedSquare = null, legalTargets = emptySet()) }
        }
    }

    private fun tryPlayerMove(from: Square, to: Square) {
        val matching = board.legalMoves().filter { it.from == from && it.to == to }
        if (matching.isEmpty()) return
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
        val sessionId = gameSessionId
        activeJob = viewModelScope.launch {
            val s = _ui.value.settings
            val boardBefore = board.clone()
            val fenBefore = boardBefore.fen
            val normBefore = MoveAnalyzer.normalizeFen(fenBefore)
            val moverSide = boardBefore.sideToMove
            val sideStr = if (moverSide == Side.WHITE) "W" else "B"
            val san = MoveAnalyzer.moveToSan(boardBefore, move)
            val uci = move.toString()
            val movingPiece = boardBefore.getPiece(move.from)

            // Делаем ход и сразу запускаем плавную анимацию, чтобы ожидание движка не чувствовалось
            board.doMove(move)
            val fenAfter = board.fen
            val ply = _ui.value.moves.size + 1
            val anim = MoveAnimationState(move.from, move.to, movingPiece, ++animCounter)

            _ui.update {
                it.copy(
                    currentFen = fenAfter,
                    displayFen = fenAfter,
                    selectedSquare = null,
                    legalTargets = emptySet(),
                    manualHintArrowUci = "",
                    moveAnim = anim,
                    isBotThinking = !isGameOver(board)
                )
            }

            // Повторно используем точную оценку ДО хода, если совпадает FEN
            val evalBefore = if (lastEvalFen == normBefore && lastPositionEval.bestMoveUci.isNotBlank()) {
                lastPositionEval
            } else {
                engine.analyzePosition(fenBefore, s)
            }

            val evalAfter = when {
                board.isMated -> {
                    val mateVal = if (moverSide == Side.WHITE) 1 else -1
                    EngineEval(scoreCpWhite = mateVal * 10000, mateWhite = mateVal, depth = s.analysisDepth)
                }
                board.isDraw -> EngineEval(scoreCpWhite = 0, mateWhite = null, depth = s.analysisDepth)
                else -> engine.analyzePosition(fenAfter, s)
            }
            lastPositionEval = evalAfter
            lastEvalFen = MoveAnalyzer.normalizeFen(fenAfter)
            lastHintFen = ""
            lastHintDepth = 0

            val uciList = _ui.value.moves.map { it.uci } + uci
            val exactOpening = OpeningBook.exactMatch(uciList)
            val latestOpening = OpeningBook.latestMatch(uciList)

            val winBefore = MoveAnalyzer.winPercentForClassification(evalBefore.scoreCpWhite, evalBefore.mateWhite, sideStr)
            val winAfter = MoveAnalyzer.winPercentForClassification(evalAfter.scoreCpWhite, evalAfter.mateWhite, sideStr)
            val clsResult = MoveAnalyzer.classifyMoveDetailed(
                isBook = exactOpening != null,
                playedUci = uci,
                evalBefore = evalBefore,
                evalAfter = evalAfter,
                boardBefore = boardBefore,
                boardAfter = board,
                moverSide = moverSide
            )
            val acc = if (clsResult.moveClass == MoveClass.BOOK || clsResult.moveClass == MoveClass.FORCED) {
                100.0
            } else {
                MoveAnalyzer.moveAccuracy(winBefore, winAfter)
            }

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
                moveClass = clsResult.moveClass,
                bestMoveUci = evalBefore.bestMoveUci,
                bestMoveSan = bestBeforeSan,
                threatMoveUci = "",
                threatMoveSan = "",
                openingEco = latestOpening?.eco.orEmpty(),
                openingName = latestOpening?.nameRu.orEmpty(),
                coachText = "",
                coachSource = "NONE",
                coachId = _ui.value.activeCoach.id,
                depth = evalAfter.depth,
                wdl = evalAfter.wdl,
                pv2DiffWin = clsResult.pv2DiffWin,
                seeSac = clsResult.seeSac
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
                    currentWdl = evalAfter.wdl,
                    openingEco = latestOpening?.eco ?: it.openingEco,
                    openingName = latestOpening?.nameRu ?: it.openingName,
                    whiteAccuracy = wAcc,
                    blackAccuracy = bAcc
                )
            }

            val endInfo = detectGameEnd(board)
            if (endInfo != null) {
                finishGame(sessionId, endInfo.first, endInfo.second, moveIdx)
                return@launch
            }

            val playerColorRu = if (moverSide == Side.WHITE) "Белые" else "Чёрные"
            val evalForPlayer = MoveAnalyzer.formatEvalForSide(evalAfter.scoreCpWhite, evalAfter.mateWhite, sideStr)
            val phase = MoveAnalyzer.detectPhase(fenAfter, ply)
            val playerFact = buildString {
                append("ИГРОК ($playerColorRu) сделал ход $san. Это ход ИГРОКА (НЕ твой). ")
                append("Оценка Stockfish: ${clsResult.moveClass.titleRu}. ")
                if (exactOpening != null) append("Дебют: ${exactOpening.nameRu} (${exactOpening.eco}). ")
                if (clsResult.moveClass == MoveClass.BRILLIANT) append("Настоящая жертва материала (SEE ${clsResult.seeSac}). ")
                if (clsResult.moveClass == MoveClass.GREAT) append("Единственный сильный ход (отрыв от 2-й линии ${clsResult.pv2DiffWin.toInt()}%). ")
                append("Оценка с точки зрения ИГРОКА: $evalForPlayer (плюс = лучше игроку). ")
                if (clsResult.moveClass in listOf(MoveClass.INACCURACY, MoveClass.MISTAKE, MoveClass.MISS, MoveClass.BLUNDER) && bestBeforeSan.isNotBlank()) {
                    append("Лучше было пойти $bestBeforeSan. ")
                }
                if (board.isKingAttacked) append("Шах! ")
            }

            enqueueCoachComment(
                sessionId = sessionId,
                eventType = clsResult.moveClass.eventTag,
                phase = phase,
                ecoCode = exactOpening?.eco.orEmpty(),
                factSummary = playerFact,
                attachToMoveIndex = moveIdx
            )

            persistCurrentGame()
            delay(180)
            performBotTurn(sessionId)
        }
    }

    private suspend fun performBotTurn(sessionId: Long) {
        val s = _ui.value.settings
        if (sessionId != gameSessionId || isGameOver(board)) {
            _ui.update { it.copy(isBotThinking = false) }
            return
        }

        _ui.update { it.copy(isBotThinking = true) }

        val boardBefore = board.clone()
        val fenBefore = boardBefore.fen
        val normBefore = MoveAnalyzer.normalizeFen(fenBefore)
        val botSide = boardBefore.sideToMove
        val sideStr = if (botSide == Side.WHITE) "W" else "B"
        val playerSideStr = if (_ui.value.playerSide == Side.WHITE) "W" else "B"

        val evalBefore = if (lastEvalFen == normBefore && lastPositionEval.bestMoveUci.isNotBlank()) {
            lastPositionEval
        } else {
            engine.analyzePosition(fenBefore, s)
        }

        val uciBefore = _ui.value.moves.map { it.uci }
        var botUci = engine.getBotMove(fenBefore, uciBefore, s)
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

        val movingPiece = boardBefore.getPiece(move.from)
        val san = MoveAnalyzer.moveToSan(boardBefore, move)
        board.doMove(move)
        val fenAfter = board.fen
        val ply = _ui.value.moves.size + 1
        val anim = MoveAnimationState(move.from, move.to, movingPiece, ++animCounter)

        _ui.update {
            it.copy(
                currentFen = fenAfter,
                displayFen = fenAfter,
                moveAnim = anim
            )
        }

        val evalAfter = when {
            board.isMated -> {
                val mateVal = if (botSide == Side.WHITE) 1 else -1
                EngineEval(scoreCpWhite = mateVal * 10000, mateWhite = mateVal, depth = s.analysisDepth)
            }
            board.isDraw -> EngineEval(scoreCpWhite = 0, mateWhite = null, depth = s.analysisDepth)
            else -> engine.analyzePosition(fenAfter, s)
        }
        lastPositionEval = evalAfter
        lastEvalFen = MoveAnalyzer.normalizeFen(fenAfter)
        lastHintFen = ""
        lastHintDepth = 0

        val threatUci = if (!isGameOver(board)) engine.findOpponentThreat(fenAfter, evalAfter, s) else ""
        val threatSan = if (threatUci.isNotBlank()) MoveAnalyzer.uciToSan(fenAfter, threatUci) else ""

        val uciList = uciBefore + botUci
        val exactOpening = OpeningBook.exactMatch(uciList)
        val latestOpening = OpeningBook.latestMatch(uciList)

        val winBefore = MoveAnalyzer.winPercentForClassification(evalBefore.scoreCpWhite, evalBefore.mateWhite, sideStr)
        val winAfter = MoveAnalyzer.winPercentForClassification(evalAfter.scoreCpWhite, evalAfter.mateWhite, sideStr)
        val clsResult = MoveAnalyzer.classifyMoveDetailed(
            isBook = exactOpening != null,
            playedUci = botUci,
            evalBefore = evalBefore,
            evalAfter = evalAfter,
            boardBefore = boardBefore,
            boardAfter = board,
            moverSide = botSide
        )
        val acc = if (clsResult.moveClass == MoveClass.BOOK || clsResult.moveClass == MoveClass.FORCED) {
            100.0
        } else {
            MoveAnalyzer.moveAccuracy(winBefore, winAfter)
        }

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
            moveClass = clsResult.moveClass,
            bestMoveUci = evalAfter.bestMoveUci,
            bestMoveSan = bestReplySan,
            threatMoveUci = threatUci,
            threatMoveSan = threatSan,
            openingEco = latestOpening?.eco.orEmpty(),
            openingName = latestOpening?.nameRu.orEmpty(),
            coachText = "",
            coachSource = "NONE",
            coachId = _ui.value.activeCoach.id,
            depth = evalAfter.depth,
            wdl = evalAfter.wdl,
            pv2DiffWin = clsResult.pv2DiffWin,
            seeSac = clsResult.seeSac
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
                currentWdl = evalAfter.wdl,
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
            finishGame(sessionId, endInfo.first, endInfo.second, moveIdx)
            return
        }

        // Комментируем ход БОТА только на ключевых моментах, чтобы не затирать оценку хода игрока без повода
        val shouldCommentBot = (ply == 1) ||
            clsResult.moveClass in listOf(MoveClass.BLUNDER, MoveClass.MISTAKE, MoveClass.BRILLIANT) ||
            threatSan.isNotBlank()

        if (shouldCommentBot) {
            val botColorRu = if (botSide == Side.WHITE) "Белые" else "Чёрные"
            val evalForPlayer = MoveAnalyzer.formatEvalForSide(evalAfter.scoreCpWhite, evalAfter.mateWhite, playerSideStr)
            val phase = MoveAnalyzer.detectPhase(fenAfter, ply)
            val botFact = buildString {
                append("ТЫ (бот, $botColorRu) ответил ходом $san. Это ТВОЙ ход (НЕ игрока). ")
                append("Оценка хода бота: ${clsResult.moveClass.titleRu}. ")
                if (exactOpening != null) append("Дебют: ${exactOpening.nameRu} (${exactOpening.eco}). ")
                append("Оценка для ИГРОКА: $evalForPlayer. ")
                if (threatSan.isNotBlank()) append("Ты создал реальную угрозу: $threatSan. ")
                if (bestReplySan.isNotBlank()) append("Лучший ответ игрока: $bestReplySan. ")
            }
            enqueueCoachComment(
                sessionId = sessionId,
                eventType = if (exactOpening != null) "book" else clsResult.moveClass.eventTag,
                phase = phase,
                ecoCode = exactOpening?.eco.orEmpty(),
                factSummary = botFact,
                attachToMoveIndex = moveIdx
            )
        }

        persistCurrentGame()
    }

    /**
     * Подсказка: детерминированный кэшированный PV1.
     * Повторное нажатие на той же позиции НЕ меняет мнение случайно, а углубляет поиск (depth + 4).
     */
    fun requestHint() {
        val state = _ui.value
        if (state.gameResult != "*" || state.isBotThinking) return
        if (state.viewPlyIndex != state.moves.lastIndex) {
            jumpToPly(state.moves.lastIndex)
        }
        val sessionId = gameSessionId
        viewModelScope.launch {
            val s = _ui.value.settings
            val currentFen = board.fen
            val normFen = MoveAnalyzer.normalizeFen(currentFen)
            val isRepeat = (normFen == lastHintFen && lastHintDepth > 0)
            val targetDepth = if (isRepeat) (lastHintDepth + 4).coerceAtMost(24) else s.analysisDepth

            val eval = engine.analyzePosition(
                fen = currentFen,
                settings = s,
                depthOverride = targetDepth,
                bypassCache = isRepeat
            )
            lastHintFen = normFen
            lastHintDepth = targetDepth
            lastPositionEval = eval
            lastEvalFen = normFen

            val bestUci = eval.bestMoveUci
            if (bestUci.length < 4) return@launch
            val bestSan = MoveAnalyzer.uciToSan(currentFen, bestUci)
            val sideStr = if (board.sideToMove == Side.WHITE) "W" else "B"
            val evalFmt = MoveAnalyzer.formatEvalForSide(eval.scoreCpWhite, eval.mateWhite, sideStr)

            _ui.update {
                it.copy(
                    manualHintArrowUci = bestUci,
                    hintArrowUci = bestUci,
                    evalCpWhite = eval.scoreCpWhite,
                    evalMateWhite = eval.mateWhite,
                    currentWdl = eval.wdl
                )
            }

            enqueueCoachComment(
                sessionId = sessionId,
                eventType = "hint",
                phase = MoveAnalyzer.detectPhase(currentFen, state.moves.size),
                ecoCode = "",
                factSummary = "ИГРОК попросил подсказку. Stockfish (глубина ${eval.depth}) рекомендует ход $bestSan (оценка для игрока $evalFmt). Коротко объясни суть.",
                attachToMoveIndex = null
            )
        }
    }

    fun undoLastTurn() {
        val state = _ui.value
        if (state.moves.isEmpty() || state.isBotThinking) return
        activeJob?.cancel()
        gameSessionId++

        val playerSideStr = if (state.playerSide == Side.WHITE) "W" else "B"
        val mutableMoves = state.moves.toMutableList()
        if (mutableMoves.last().side != playerSideStr) {
            mutableMoves.removeAt(mutableMoves.lastIndex)
        }
        if (mutableMoves.isNotEmpty() && mutableMoves.last().side == playerSideStr) {
            mutableMoves.removeAt(mutableMoves.lastIndex)
        }

        val newFen = mutableMoves.lastOrNull()?.fenAfter ?: Board().fen
        board = Board()
        board.loadFromFen(newFen)
        lastEvalFen = ""
        lastHintFen = ""
        lastHintDepth = 0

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
                moveAnim = null,
                manualHintArrowUci = "",
                hintArrowUci = lastRec?.bestMoveUci.orEmpty(),
                threatArrowUci = lastRec?.threatMoveUci.orEmpty(),
                evalCpWhite = lastRec?.evalCpAfter ?: 20,
                evalMateWhite = lastRec?.mateAfter,
                currentWdl = lastRec?.wdl.orEmpty(),
                whiteAccuracy = wAcc,
                blackAccuracy = bAcc,
                gameResult = "*",
                gameTermination = "",
                coachMessage = lastRec?.coachText?.ifBlank { "Ход отменён. Попробуй сыграть точнее." }
                    ?: "Вернулись в начало. Твой ход."
            )
        }

        viewModelScope.launch {
            val ev = engine.analyzePosition(board.fen, _ui.value.settings)
            lastPositionEval = ev
            lastEvalFen = MoveAnalyzer.normalizeFen(board.fen)
            _ui.update { it.copy(hintArrowUci = ev.bestMoveUci, currentWdl = ev.wdl) }
            persistCurrentGame()
        }
    }

    fun resignGame() {
        val state = _ui.value
        if (state.gameResult != "*") return
        activeJob?.cancel()
        val sessionId = gameSessionId
        val result = if (state.playerSide == Side.WHITE) "0-1" else "1-0"
        _ui.update { it.copy(showResignDialog = false, isBotThinking = false) }
        viewModelScope.launch {
            finishGame(sessionId, result, "Сдача", state.moves.lastIndex.takeIf { it >= 0 })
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
                moveAnim = null,
                selectedSquare = null,
                legalTargets = emptySet(),
                evalCpWhite = rec?.evalCpAfter ?: 20,
                evalMateWhite = rec?.mateAfter,
                currentWdl = rec?.wdl.orEmpty(),
                coachMessage = rec?.coachText?.takeIf(String::isNotBlank) ?: it.coachMessage,
                coachSource = rec?.coachSource?.takeIf { s -> s != "NONE" } ?: it.coachSource
            )
        }
    }

    fun stepPrev() = jumpToPly(_ui.value.viewPlyIndex - 1)
    fun stepNext() = jumpToPly(_ui.value.viewPlyIndex + 1)

    private suspend fun finishGame(sessionId: Long, result: String, termination: String, attachMoveIndex: Int?) {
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

        _ui.update { it.copy(gameResult = result, gameTermination = termination, isBotThinking = false) }
        enqueueCoachComment(
            sessionId = sessionId,
            eventType = eventTag,
            phase = "endgame",
            ecoCode = "",
            factSummary = "Партия окончена: $result ($termination). Точность белых ${state.whiteAccuracy.toInt()}%, чёрных ${state.blackAccuracy.toInt()}%. Подведи короткий итог.",
            attachToMoveIndex = attachMoveIndex
        )
        persistCurrentGame()
        refreshHistory()
    }

    private fun enqueueCoachComment(
        sessionId: Long,
        eventType: String,
        phase: String,
        ecoCode: String,
        factSummary: String,
        attachToMoveIndex: Int?
    ) {
        viewModelScope.launch {
            coachMutex.withLock {
                if (sessionId != gameSessionId) return@withLock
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
                if (sessionId != gameSessionId) return@withLock

                _ui.update { current ->
                    val updatedMoves = if (attachToMoveIndex != null && attachToMoveIndex in current.moves.indices) {
                        current.moves.toMutableList().apply {
                            this[attachToMoveIndex] = this[attachToMoveIndex].copy(
                                coachText = reply.text,
                                coachSource = reply.source
                            )
                        }
                    } else current.moves
                    current.copy(
                        moves = updatedMoves,
                        coachMessage = reply.text,
                        coachSource = reply.source
                    )
                }

                if (attachToMoveIndex != null) persistCurrentGame()
                refreshCacheCount()
            }
        }
    }

    private suspend fun persistCurrentGame() {
        val state = _ui.value
        if (state.moves.isEmpty()) return
        val record = GameRecord(
            id = state.currentGameId,
            playerColor = if (state.playerSide == Side.WHITE) "W" else "B",
            botElo = if (state.settings.botUnlimited || state.settings.botMode == "MAX") 0 else state.settings.botElo,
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
                it.copy(reviewGame = full, reviewPlyIndex = full.moves.lastIndex, screen = AppScreen.REVIEW)
            }
        }
    }

    fun setReviewPly(index: Int) {
        val game = _ui.value.reviewGame ?: return
        _ui.update { it.copy(reviewPlyIndex = index.coerceIn(-1, game.moves.lastIndex)) }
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

    private fun isGameOver(b: Board): Boolean = b.isMated || b.isDraw

    private fun detectGameEnd(b: Board): Pair<String, String>? = when {
        b.isMated -> (if (b.sideToMove == Side.WHITE) "0-1" else "1-0") to "Мат"
        b.isStaleMate -> "1/2-1/2" to "Пат"
        b.isInsufficientMaterial -> "1/2-1/2" to "Недостаточно материала"
        b.isRepetition -> "1/2-1/2" to "Троекратное повторение"
        b.isDraw -> "1/2-1/2" to "Ничья"
        else -> null
    }

    private fun computeAccuracies(moves: List<MoveRecord>): Pair<Double, Double> {
        val w = moves.filter { it.side == "W" && it.moveClass !in listOf(MoveClass.BOOK, MoveClass.FORCED) }
        val b = moves.filter { it.side == "B" && it.moveClass !in listOf(MoveClass.BOOK, MoveClass.FORCED) }
        val wAvg = if (w.isEmpty()) 100.0 else MoveAnalyzer.computeGameAccuracy(w.map { it.accuracy })
        val bAvg = if (b.isEmpty()) 100.0 else MoveAnalyzer.computeGameAccuracy(b.map { it.accuracy })
        return wAvg to bAvg
    }

    override fun onCleared() {
        super.onCleared()
        engine.destroy()
    }
}
INNER

cat << 'INNER' > "$PKG_DIR/ChessBoardUi.kt"
package ru.chezok.catchess

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Piece
import com.github.bhlangonijr.chesslib.Square
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

fun parseHexColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex.trim())) }.getOrDefault(fallback)

@DrawableRes
fun pieceDrawableRes(piece: Piece): Int = when (piece) {
    Piece.WHITE_PAWN -> R.drawable.piece_wp
    Piece.WHITE_ROOK -> R.drawable.piece_wr
    Piece.WHITE_KNIGHT -> R.drawable.piece_wn
    Piece.WHITE_BISHOP -> R.drawable.piece_wb
    Piece.WHITE_QUEEN -> R.drawable.piece_wq
    Piece.WHITE_KING -> R.drawable.piece_wk
    Piece.BLACK_PAWN -> R.drawable.piece_bp
    Piece.BLACK_ROOK -> R.drawable.piece_br
    Piece.BLACK_KNIGHT -> R.drawable.piece_bn
    Piece.BLACK_BISHOP -> R.drawable.piece_bb
    Piece.BLACK_QUEEN -> R.drawable.piece_bq
    Piece.BLACK_KING -> R.drawable.piece_bk
    else -> 0
}

fun boardColorsForTheme(theme: String): Pair<Color, Color> = when (theme) {
    "CLASSIC" -> Color(0xFFEEEED2) to Color(0xFF769656)
    "WOOD" -> Color(0xFFF0D9B5) to Color(0xFFB58863)
    "DARK" -> Color(0xFF566070) to Color(0xFF333A46)
    else -> Color(0x9EA2ABB8) to Color(0xB83C424C) // GLASS
}

@Composable
fun ChessPieceGraphic(
    piece: Piece,
    skin: SkinBundle,
    modifier: Modifier = Modifier
) {
    val bmp = skin.pieces[piece]
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = piece.name,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    } else {
        val resId = pieceDrawableRes(piece)
        if (resId != 0) {
            Image(
                painter = painterResource(resId),
                contentDescription = piece.name,
                contentScale = ContentScale.Fit,
                modifier = modifier
            )
        }
    }
}

@Composable
fun MoveBadgeGraphic(
    moveClass: MoveClass,
    skin: SkinBundle,
    modifier: Modifier = Modifier
) {
    if (moveClass == MoveClass.NONE) return
    val bmp = skin.badges[moveClass]
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = moveClass.titleRu,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    } else if (moveClass.badgeRes != 0) {
        Image(
            painter = painterResource(moveClass.badgeRes),
            contentDescription = moveClass.titleRu,
            contentScale = ContentScale.Fit,
            modifier = modifier
        )
    }
}

@Composable
fun HorizontalEvalBar(
    evalCpWhite: Int,
    mateWhite: Int?,
    modifier: Modifier = Modifier
) {
    val targetFraction = (MoveAnalyzer.cpToWinPercentWhite(evalCpWhite, mateWhite) / 100.0)
        .toFloat()
        .coerceIn(0.04f, 0.96f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 360),
        label = "evalBar"
    )
    val label = MoveAnalyzer.formatEval(evalCpWhite, mateWhite)
    val whiteAdvantage = (mateWhite != null && mateWhite > 0) || (mateWhite == null && evalCpWhite >= 0)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(20.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0xFF393734))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(animatedFraction)
                .background(Color(0xFFEDEDED))
        )
        Text(
            text = label,
            color = if (whiteAdvantage) Color(0xFF1A1A1A) else Color(0xFFF2F2F2),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(if (whiteAdvantage) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 7.dp)
        )
    }
}

/**
 * ЖЁСТКО ЗАФИКСИРОВАННАЯ высота блока тренера (102.dp) и облачка (82.dp).
 * Доска под ним никогда не сдвигается ни на пиксель.
 * Нет текста "думает..." — новая фраза приходит плавным Crossfade.
 */
@Composable
fun CoachBubbleBlock(
    coach: CoachProfile,
    skin: SkinBundle,
    message: String,
    source: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(102.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(RoundedCornerShape(14.dp))
        ) {
            val customFile = coach.avatarUri?.let { File(it) }?.takeIf { it.exists() }
            when {
                customFile != null -> AsyncImage(
                    model = customFile,
                    contentDescription = coach.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                )
                coach.isDefault && skin.coachAvatar != null -> Image(
                    bitmap = skin.coachAvatar,
                    contentDescription = coach.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                else -> Image(
                    painter = painterResource(R.drawable.ic_coach_cat),
                    contentDescription = coach.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Canvas(
            modifier = Modifier
                .width(10.dp)
                .height(20.dp)
        ) {
            val path = Path().apply {
                moveTo(size.width, 0f)
                lineTo(0f, size.height * 0.52f)
                lineTo(size.width, size.height)
                close()
            }
            drawPath(path, Color.White)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(82.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White)
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Crossfade(
                targetState = message,
                animationSpec = tween(durationMillis = 220),
                label = "coachText",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 8.dp)
                    .verticalScroll(rememberScrollState())
            ) { currentText ->
                val fontSize = when {
                    currentText.length > 125 -> 12.sp
                    currentText.length > 85 -> 13.sp
                    else -> 14.sp
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text(
                        text = currentText,
                        color = Color(0xFF1A1C20),
                        fontSize = fontSize,
                        lineHeight = (fontSize.value + 3.5f).sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            val dotColor = when (source) {
                "API" -> Color(0xFF4CAF50)
                "CACHE" -> Color(0xFF9E9E9E)
                else -> Color(0xFF607D8B)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    }
}

@Composable
fun ChessBoardView(
    fen: String,
    flipped: Boolean,
    theme: String,
    skin: SkinBundle,
    coordLightHex: String,
    coordDarkHex: String,
    highlightHex: String,
    interactive: Boolean,
    selectedSquare: Square?,
    legalTargets: Set<Square>,
    showLegalMoves: Boolean,
    lastMoveUci: String,
    moveBadge: MoveClass,
    moveAnim: MoveAnimationState?,
    hintArrowUci: String,
    threatArrowUci: String,
    onSquareTap: (Square) -> Unit,
    onPieceDrop: (Square, Square) -> Unit,
    modifier: Modifier = Modifier
) {
    val board = remember(fen) {
        Board().apply { runCatching { loadFromFen(fen) } }
    }

    val (lightColor, darkColor) = boardColorsForTheme(theme)
    val useSkinBoard = skin.board != null && theme == "GLASS"
    val coordLightColor = remember(coordLightHex) { parseHexColor(coordLightHex, Color(0xFFB9B9B9)) }
    val coordDarkColor = remember(coordDarkHex) { parseHexColor(coordDarkHex, Color(0xFF636363)) }
    val highlightColor = remember(highlightHex) {
        parseHexColor(highlightHex, Color(0xFF6D90A6)).copy(alpha = 0.50f)
    }

    val lastFrom = remember(lastMoveUci) {
        if (lastMoveUci.length >= 4) runCatching { Square.valueOf(lastMoveUci.substring(0, 2).uppercase()) }.getOrNull() else null
    }
    val lastTo = remember(lastMoveUci) {
        if (lastMoveUci.length >= 4) runCatching { Square.valueOf(lastMoveUci.substring(2, 4).uppercase()) }.getOrNull() else null
    }
    val checkedKingSq = remember(board, fen) {
        if (board.isKingAttacked) board.getKingSquare(board.sideToMove) else null
    }

    val animProgress = remember { Animatable(1f) }
    LaunchedEffect(moveAnim?.nonce) {
        if (moveAnim != null) {
            animProgress.snapTo(0f)
            animProgress.animateTo(1f, animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing))
        } else {
            animProgress.snapTo(1f)
        }
    }

    val badgeScale = remember { Animatable(1f) }
    LaunchedEffect(lastMoveUci, moveBadge) {
        if (lastMoveUci.isNotBlank() && moveBadge != MoveClass.NONE) {
            badgeScale.snapTo(0.35f)
            badgeScale.animateTo(1f, animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing))
        }
    }

    var draggingFrom by remember(fen) { mutableStateOf<Square?>(null) }
    var dragPosPx by remember(fen) { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    ) {
        val density = LocalDensity.current
        val boardPx = with(density) { maxWidth.toPx() }
        val sqPx = boardPx / 8f
        val sqDp = maxWidth / 8f

        fun offsetToSquare(offset: Offset): Square? {
            val col = (offset.x / sqPx).toInt().coerceIn(0, 7)
            val row = (offset.y / sqPx).toInt().coerceIn(0, 7)
            val file = if (flipped) 7 - col else col
            val rank = if (flipped) row else 7 - row
            return runCatching { Square.valueOf("${'A' + file}${rank + 1}") }.getOrNull()
        }

        fun squareCenter(sq: Square): Offset {
            val file = sq.file.ordinal
            val rank = sq.rank.ordinal
            val col = if (flipped) 7 - file else file
            val row = if (flipped) rank else 7 - rank
            return Offset((col + 0.5f) * sqPx, (row + 0.5f) * sqPx)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(flipped, interactive, fen) {
                    if (!interactive) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startSq = offsetToSquare(down.position)
                        var dragged = false
                        val startPos = down.position

                        if (startSq != null && board.getPiece(startSq) != Piece.NONE &&
                            board.getPiece(startSq).pieceSide == board.sideToMove
                        ) {
                            dragPosPx = down.position
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (!change.pressed) {
                                val endSq = offsetToSquare(change.position)
                                if (dragged && draggingFrom != null && endSq != null && endSq != draggingFrom) {
                                    onPieceDrop(draggingFrom!!, endSq)
                                } else if (startSq != null) {
                                    onSquareTap(startSq)
                                }
                                draggingFrom = null
                                break
                            } else {
                                val dist = (change.position - startPos).getDistance()
                                if (!dragged && dist > sqPx * 0.22f && startSq != null &&
                                    board.getPiece(startSq) != Piece.NONE &&
                                    board.getPiece(startSq).pieceSide == board.sideToMove
                                ) {
                                    dragged = true
                                    draggingFrom = startSq
                                    onSquareTap(startSq)
                                }
                                if (dragged) {
                                    dragPosPx = change.position
                                    change.consume()
                                }
                            }
                        }
                    }
                }
        ) {
            // Оригинальная текстура доски Chess.com (если скопирована в skin/board.png)
            if (useSkinBoard && skin.board != null) {
                Image(
                    bitmap = skin.board,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()
                )
            }

            val isSliding = moveAnim != null && animProgress.value < 0.99f

            for (row in 0..7) {
                for (col in 0..7) {
                    val file = if (flipped) 7 - col else col
                    val rank = if (flipped) row else 7 - row
                    val sq = Square.valueOf("${'A' + file}${rank + 1}")
                    val isLight = (file + rank) % 2 != 0
                    val baseBg = if (useSkinBoard) Color.Transparent else if (isLight) lightColor else darkColor
                    val piece = board.getPiece(sq)
                    val isLast = sq == lastFrom || sq == lastTo
                    val isSelected = sq == selectedSquare
                    val isCheckedKing = sq == checkedKingSq
                    val isLegal = showLegalMoves && sq in legalTargets
                    val hideForAnim = isSliding && sq == moveAnim?.to

                    Box(
                        modifier = Modifier
                            .offset(x = sqDp * col, y = sqDp * row)
                            .size(sqDp)
                            .background(baseBg)
                    ) {
                        if (isLast) {
                            Box(modifier = Modifier.fillMaxSize().background(highlightColor))
                        }
                        if (isSelected) {
                            Box(modifier = Modifier.fillMaxSize().background(Color(0x66F5D547)))
                        }
                        if (isCheckedKing) {
                            Box(modifier = Modifier.fillMaxSize().background(Color(0x88E53935)))
                        }

                        if (col == 0) {
                            Text(
                                text = "${rank + 1}",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isLight) coordDarkColor else coordLightColor,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(start = 2.dp, top = 1.dp)
                            )
                        }
                        if (row == 7) {
                            Text(
                                text = "${'a' + file}",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isLight) coordDarkColor else coordLightColor,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 2.dp, bottom = 1.dp)
                            )
                        }

                        if (isLegal) {
                            if (piece == Piece.NONE) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(sqDp * 0.28f)
                                        .clip(CircleShape)
                                        .background(Color(0x5A0E1014))
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(sqDp * 0.88f)
                                        .border(3.dp, Color(0x780E1014), CircleShape)
                                )
                            }
                        }

                        if (piece != Piece.NONE && sq != draggingFrom && !hideForAnim) {
                            ChessPieceGraphic(
                                piece = piece,
                                skin = skin,
                                modifier = Modifier.fillMaxSize().padding(1.5.dp)
                            )
                        }

                        if (sq == lastTo && moveBadge != MoveClass.NONE && !isSliding) {
                            MoveBadgeGraphic(
                                moveClass = moveBadge,
                                skin = skin,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(sqDp * 0.44f)
                                    .offset(x = 3.dp, y = (-3).dp)
                                    .scale(badgeScale.value)
                            )
                        }
                    }
                }
            }

            // Векторные стрелки поверх фигур
            Canvas(modifier = Modifier.fillMaxSize()) {
                fun drawChessArrow(uci: String, color: Color) {
                    if (uci.length < 4) return
                    val fromSq = runCatching { Square.valueOf(uci.substring(0, 2).uppercase()) }.getOrNull() ?: return
                    val toSq = runCatching { Square.valueOf(uci.substring(2, 4).uppercase()) }.getOrNull() ?: return
                    val start = squareCenter(fromSq)
                    val end = squareCenter(toSq)
                    val dx = end.x - start.x
                    val dy = end.y - start.y
                    val angle = atan2(dy, dx)
                    val headLen = sqPx * 0.36f
                    val shaftEnd = Offset(
                        end.x - cos(angle) * headLen * 0.65f,
                        end.y - sin(angle) * headLen * 0.65f
                    )
                    drawLine(
                        color = color,
                        start = start,
                        end = shaftEnd,
                        strokeWidth = sqPx * 0.16f,
                        cap = StrokeCap.Round
                    )
                    val headWidthAngle = 0.52f
                    val p1 = Offset(
                        end.x - cos(angle - headWidthAngle) * headLen,
                        end.y - sin(angle - headWidthAngle) * headLen
                    )
                    val p2 = Offset(
                        end.x - cos(angle + headWidthAngle) * headLen,
                        end.y - sin(angle + headWidthAngle) * headLen
                    )
                    val headPath = Path().apply {
                        moveTo(end.x, end.y)
                        lineTo(p1.x, p1.y)
                        lineTo(p2.x, p2.y)
                        close()
                    }
                    drawPath(headPath, color)
                }

                if (threatArrowUci.length >= 4) drawChessArrow(threatArrowUci, Color(0xCCE53935))
                if (hintArrowUci.length >= 4) drawChessArrow(hintArrowUci, Color(0xCC7FA650))
            }

            // Плавное скольжение фигуры при ходе
            if (isSliding && moveAnim != null) {
                val startC = squareCenter(moveAnim.from)
                val endC = squareCenter(moveAnim.to)
                val t = animProgress.value
                val curX = startC.x + (endC.x - startC.x) * t
                val curY = startC.y + (endC.y - startC.y) * t
                val half = (sqPx * 0.5f).roundToInt()
                ChessPieceGraphic(
                    piece = moveAnim.piece,
                    skin = skin,
                    modifier = Modifier
                        .offset { IntOffset(curX.roundToInt() - half, curY.roundToInt() - half) }
                        .size(sqDp)
                        .padding(1.5.dp)
                )
            }

            // Перетаскиваемая фигура под пальцем
            val activeDragSq = draggingFrom
            if (activeDragSq != null) {
                val dragPiece = board.getPiece(activeDragSq)
                val half = (sqPx * 0.6f).roundToInt()
                ChessPieceGraphic(
                    piece = dragPiece,
                    skin = skin,
                    modifier = Modifier
                        .offset { IntOffset(dragPosPx.x.roundToInt() - half, dragPosPx.y.roundToInt() - half) }
                        .size(sqDp * 1.2f)
                )
            }
        }
    }
}

@Composable
fun EvalHistoryGraph(
    moves: List<MoveRecord>,
    selectedIndex: Int,
    onSelectPly: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (moves.isEmpty()) return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF20232A))
            .border(1.dp, Color(0xFF343944), RoundedCornerShape(10.dp))
            .pointerInput(moves.size) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val idx = ((down.position.x / size.width) * moves.size)
                        .toInt()
                        .coerceIn(0, moves.lastIndex)
                    onSelectPly(idx)
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val midY = size.height / 2f
            drawLine(Color(0x44FFFFFF), Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.5f)
            val stepX = if (moves.size > 1) size.width / (moves.size - 1).toFloat() else size.width
            val linePath = Path()
            val fillPath = Path()

            moves.forEachIndexed { idx, rec ->
                val x = idx * stepX
                val whitePct = MoveAnalyzer.cpToWinPercentWhite(rec.evalCpAfter, rec.mateAfter).toFloat() / 100f
                val y = size.height * (1f - whitePct).coerceIn(0.04f, 0.96f)
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, midY)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo((moves.size - 1) * stepX, midY)
            fillPath.close()

            drawPath(fillPath, Color(0x44E8EDF2))
            drawPath(linePath, Color(0xFFE8EDF2), style = Stroke(width = 2.5f))

            if (selectedIndex in moves.indices) {
                val selX = selectedIndex * stepX
                val rec = moves[selectedIndex]
                val whitePct = MoveAnalyzer.cpToWinPercentWhite(rec.evalCpAfter, rec.mateAfter).toFloat() / 100f
                val selY = size.height * (1f - whitePct).coerceIn(0.04f, 0.96f)
                drawLine(Color(0xFF81B64C), Offset(selX, 0f), Offset(selX, size.height), strokeWidth = 2f)
                drawCircle(Color(0xFF81B64C), radius = 6f, center = Offset(selX, selY))
            }
        }
    }
}
INNER

echo "V2 UI PART A DONE"
