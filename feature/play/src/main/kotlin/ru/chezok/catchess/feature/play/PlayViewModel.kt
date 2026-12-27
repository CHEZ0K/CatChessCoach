package ru.chezok.catchess.feature.play

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.ai.BuiltInCoachProfiles
import ru.chezok.catchess.core.ai.CoachContext
import ru.chezok.catchess.core.ai.CoachService
import ru.chezok.catchess.core.ai.CoachToneMood as AiCoachToneMood
import ru.chezok.catchess.core.analytics.GamePhase as AnalyticsGamePhase
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.WinProbabilityCalculator
import ru.chezok.catchess.core.chess.Color as ChessColor
import ru.chezok.catchess.core.chess.DrawReason
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.chess.GamePhase as ChessGamePhase
import ru.chezok.catchess.core.chess.Move
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.chess.Position
import ru.chezok.catchess.core.chess.SanCodec
import ru.chezok.catchess.core.chess.Square
import ru.chezok.catchess.core.data.db.GameEntity
import ru.chezok.catchess.core.data.db.GameMoveEntity
import ru.chezok.catchess.core.data.repository.GameJournalRepository
import ru.chezok.catchess.core.data.repository.GameResult
import ru.chezok.catchess.core.data.repository.GameSource
import ru.chezok.catchess.core.data.repository.PlayerColor
import ru.chezok.catchess.core.designsystem.board.ArrowKind
import ru.chezok.catchess.core.designsystem.board.BoardArrow
import ru.chezok.catchess.core.designsystem.board.BoardUiState
import ru.chezok.catchess.core.designsystem.board.MoveAnimationSpec
import ru.chezok.catchess.core.designsystem.board.PromotionState
import ru.chezok.catchess.core.designsystem.board.toPieceCode
import ru.chezok.catchess.core.designsystem.board.toPieceCodeList
import ru.chezok.catchess.core.designsystem.components.CoachToneMood
import ru.chezok.catchess.core.engine.BotCandidateMove
import ru.chezok.catchess.core.engine.BotPersonalityEngine
import ru.chezok.catchess.core.engine.BotPresets
import ru.chezok.catchess.core.engine.BotProfile
import ru.chezok.catchess.core.engine.EcoLocale
import ru.chezok.catchess.core.engine.EcoOpeningDetector
import ru.chezok.catchess.core.engine.EngineInfo
import ru.chezok.catchess.core.engine.EnginePosition
import ru.chezok.catchess.core.engine.EngineState
import ru.chezok.catchess.core.engine.GoParams
import ru.chezok.catchess.core.engine.MoveStyleFeatures
import ru.chezok.catchess.core.engine.ThinkTimeContext
import ru.chezok.catchess.core.engine.UciScore
import ru.chezok.catchess.core.engine.ChessEngine
import ru.chezok.catchess.core.skins.ChessAudioEngine
import ru.chezok.catchess.core.skins.MoveSoundFlags
import ru.chezok.catchess.core.skins.PieceCode
import ru.chezok.catchess.core.skins.SoundEvent
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import kotlin.math.abs
import kotlin.random.Random

private data class PlayedMoveRecord(
    val ply: Int,
    val move: Move,
    val san: String,
    val uci: String,
    val fenBefore: String,
    val fenAfter: String,
    val zobristHashAfter: Long,
    val clockRemainingMs: Long?,
    val thinkTimeMs: Long,
    val ecoCode: String?,
    val phase: ChessGamePhase,
)

private data class PremoveSpec(
    val fromSquare: Int,
    val toSquare: Int,
    val promotionType: PieceType? = null,
)

/**
 * Hilt ViewModel coordinating a live game against a Stockfish bot personality.
 * Manages legal moves, premoves, pawn promotion, undo, resignation, board flip, hints,
 * tabular-numeral chess clocks, audio cues, AI coach commentary, and persistence.
 */
@HiltViewModel
class PlayViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val chessEngine: ChessEngine,
    private val botPersonalityEngine: BotPersonalityEngine,
    private val ecoOpeningDetector: EcoOpeningDetector,
    private val coachService: CoachService,
    private val journalRepository: GameJournalRepository,
    private val audioEngine: ChessAudioEngine,
) : ViewModel() {

    private val initialBotId: String = savedStateHandle["botId"] ?: DEFAULT_BOT_ID
    private val initialTimeControlToken: String = savedStateHandle["timeControl"] ?: "5+0"
    private val initialColorToken: String = savedStateHandle["playerColor"] ?: "WHITE"

    private var botProfile: BotProfile = BotPresets.byId(initialBotId) ?: BotPresets.byId(DEFAULT_BOT_ID) ?: BotPresets.ALL.first()
    private var timeControl: TimeControlConfig = TimeControlConfig.fromToken(initialTimeControlToken)
    private var playerColor: ChessColor = resolvePlayerColor(initialColorToken)
    private var isFlipped: Boolean = playerColor == ChessColor.BLACK

    private var gameUuid: String = UUID.randomUUID().toString()
    private var gameStartedAtMs: Long = System.currentTimeMillis()
    private var position: Position = Position.startPosition()
    private val moveRecords = mutableListOf<PlayedMoveRecord>()
    private var animationToken: Long = 0L
    private var lastMoveFrom: Int? = null
    private var lastMoveTo: Int? = null
    private var selectedSquare: Int? = null
    private var pendingPromotion: PromotionState? = null
    private var premove: PremoveSpec? = null
    private var hintArrow: BoardArrow? = null
    private var threatArrow: BoardArrow? = null

    private var whiteClockMs: Long = timeControl.initialTimeMs
    private var blackClockMs: Long = timeControl.initialTimeMs
    private var lastTurnTimestampMs: Long = System.currentTimeMillis()
    private var lowTimeAlertPlayedWhite: Boolean = false
    private var lowTimeAlertPlayedBlack: Boolean = false
    private var currentEcoCode: String? = null
    private var currentOpeningText: String = INITIAL_OPENING_LABEL
    private var currentScoreWhite: ScoreValue = ScoreValue.fromCp(0)

    private var clockJob: Job? = null
    private var botJob: Job? = null
    private var hintJob: Job? = null
    private var coachJob: Job? = null

    private val _uiState = MutableStateFlow(PlayUiState())
    val uiState: StateFlow<PlayUiState> = _uiState.asStateFlow()

    private val _effects = Channel<PlayEffect>(Channel.BUFFERED)
    val effects: Flow<PlayEffect> = _effects.receiveAsFlow()

    init {
        observeEngineState()
        observeAudioState()
        startNewGame(
            bot = botProfile,
            control = timeControl,
            color = playerColor,
        )
    }

    fun startNewGame(
        bot: BotProfile = botProfile,
        control: TimeControlConfig = timeControl,
        color: ChessColor = playerColor,
    ) {
        botJob?.cancel()
        hintJob?.cancel()
        coachJob?.cancel()
        clockJob?.cancel()

        botProfile = bot
        timeControl = control
        playerColor = color
        isFlipped = color == ChessColor.BLACK

        gameUuid = UUID.randomUUID().toString()
        gameStartedAtMs = System.currentTimeMillis()
        position = Position.startPosition()
        moveRecords.clear()
        lastMoveFrom = null
        lastMoveTo = null
        selectedSquare = null
        pendingPromotion = null
        premove = null
        hintArrow = null
        threatArrow = null
        currentEcoCode = null
        currentOpeningText = INITIAL_OPENING_LABEL
        currentScoreWhite = ScoreValue.fromCp(0)

        whiteClockMs = control.initialTimeMs
        blackClockMs = control.initialTimeMs
        lowTimeAlertPlayedWhite = false
        lowTimeAlertPlayedBlack = false
        lastTurnTimestampMs = System.currentTimeMillis()

        _uiState.value = buildUiState(
            coach = CoachBannerUi(
                mood = CoachToneMood.IDLE,
                message = "Партия начата. Следите за центром и развитием фигур.",
            ),
            multiPv = persistentListOf(),
            isBotThinking = false,
            isHintLoading = false,
            gameOverDialog = null,
            showResignConfirm = false,
            showMoreSheet = false,
            showCoachSheet = false,
        )

        audioEngine.playEvent(SoundEvent.GAME_START)

        viewModelScope.launch {
            runCatching {
                ensureEngineStarted()
                chessEngine.newGame()
            }
        }

        if (!control.isUnlimited) {
            startClockLoop()
        }

        if (position.sideToMove != playerColor) {
            triggerBotMove()
        }
    }

    fun onRematch() {
        startNewGame(
            bot = botProfile,
            control = timeControl,
            color = playerColor.opposite(),
        )
    }

    fun onSquareTap(square: Int) {
        val current = _uiState.value
        if (current.isGameOver || !Square.isValid(square)) return
        if (pendingPromotion != null) return

        val pieceAtSquare = position.pieceOrNull(square)
        val isOwnPiece = pieceAtSquare?.color == playerColor

        // When waiting for the bot, allow queuing a single premove.
        if (position.sideToMove != playerColor) {
            handlePremoveTap(square, isOwnPiece)
            return
        }

        val currentSelection = selectedSquare
        if (currentSelection == null) {
            if (isOwnPiece) {
                selectedSquare = square
                publishBoardState()
            }
            return
        }

        if (currentSelection == square) {
            selectedSquare = null
            publishBoardState()
            return
        }

        // Check if tapping a legal move destination from currentSelection.
        val candidates = position.generateLegalMoves()
            .filter { it.from == currentSelection && it.to == square }

        if (candidates.isNotEmpty()) {
            selectedSquare = null
            if (candidates.any { it.isPromotion }) {
                pendingPromotion = PromotionState(
                    file = Square.fileOf(square),
                    isWhite = playerColor == ChessColor.WHITE,
                    targetSquare = square,
                    fromSquare = currentSelection,
                )
                publishBoardState()
            } else {
                applyPlayerMove(candidates.first())
            }
            return
        }

        // Otherwise switch selection to another own piece or clear selection.
        selectedSquare = if (isOwnPiece) square else null
        publishBoardState()
    }

    fun onMoveAttempt(fromSquare: Int, toSquare: Int) {
        val current = _uiState.value
        if (current.isGameOver || !Square.isValid(fromSquare) || !Square.isValid(toSquare)) return
        if (fromSquare == toSquare) return

        if (position.sideToMove != playerColor) {
            val piece = position.pieceOrNull(fromSquare)
            if (piece?.color == playerColor) {
                val promoType = if (
                    piece.type == PieceType.PAWN &&
                    (Square.rankOf(toSquare) == 7 || Square.rankOf(toSquare) == 0)
                ) {
                    PieceType.QUEEN
                } else {
                    null
                }
                premove = PremoveSpec(fromSquare, toSquare, promoType)
                selectedSquare = null
                audioEngine.playEvent(SoundEvent.PREMOVE)
                publishBoardState()
            }
            return
        }

        val candidates = position.generateLegalMoves()
            .filter { it.from == fromSquare && it.to == toSquare }

        if (candidates.isEmpty()) {
            selectedSquare = null
            audioEngine.playEvent(SoundEvent.ILLEGAL)
            publishBoardState()
            return
        }

        selectedSquare = null
        if (candidates.any { it.isPromotion }) {
            pendingPromotion = PromotionState(
                file = Square.fileOf(toSquare),
                isWhite = playerColor == ChessColor.WHITE,
                targetSquare = toSquare,
                fromSquare = fromSquare,
            )
            publishBoardState()
        } else {
            applyPlayerMove(candidates.first())
        }
    }

    fun onSelectPromotion(pieceType: PieceType) {
        val promo = pendingPromotion ?: return
        pendingPromotion = null
        val move = position.generateLegalMoves().firstOrNull {
            it.from == promo.fromSquare &&
                it.to == promo.targetSquare &&
                it.promotionType == pieceType
        }
        if (move != null) {
            applyPlayerMove(move)
        } else {
            publishBoardState()
        }
    }

    fun onCancelPromotion() {
        if (pendingPromotion != null) {
            pendingPromotion = null
            publishBoardState()
        }
    }

    fun onFlipBoard() {
        isFlipped = !isFlipped
        publishBoardState()
    }

    fun onToggleMute() {
        audioEngine.setMuted(!_uiState.value.isSoundMuted)
    }

    fun onToggleEvalBar() {
        _uiState.update { it.copy(showEvalBar = !it.showEvalBar) }
    }

    fun onToggleMultiPv() {
        _uiState.update { it.copy(showMultiPvInPlay = !it.showMultiPvInPlay) }
    }

    fun onOpenMoreSheet() {
        _uiState.update { it.copy(showMoreSheet = true) }
    }

    fun onDismissMoreSheet() {
        _uiState.update { it.copy(showMoreSheet = false) }
    }

    fun onOpenCoachSheet() {
        _uiState.update { it.copy(showCoachSheet = true) }
    }

    fun onDismissCoachSheet() {
        _uiState.update { it.copy(showCoachSheet = false) }
    }

    fun onRequestResign() {
        if (_uiState.value.isGameOver) return
        _uiState.update { it.copy(showResignConfirm = true) }
    }

    fun onDismissResign() {
        _uiState.update { it.copy(showResignConfirm = false) }
    }

    fun onConfirmResign() {
        if (_uiState.value.isGameOver) return
        _uiState.update { it.copy(showResignConfirm = false) }
        val result = if (playerColor == ChessColor.WHITE) GameResult.BLACK_WIN else GameResult.WHITE_WIN
        finishGame(
            title = if (playerColor == ChessColor.WHITE) "Победа чёрных" else "Победа белых",
            reason = "Сдача партии",
            result = result,
            termination = "RESIGNATION",
        )
    }

    fun onUndoMove() {
        if (_uiState.value.isGameOver || moveRecords.isEmpty()) return
        botJob?.cancel()
        hintJob?.cancel()
        premove = null
        pendingPromotion = null
        selectedSquare = null
        hintArrow = null
        threatArrow = null

        val pliesToUndo = when {
            position.sideToMove == playerColor && moveRecords.size >= 2 -> 2
            else -> 1
        }
        repeat(pliesToUndo.coerceAtMost(moveRecords.size)) {
            moveRecords.removeAt(moveRecords.lastIndex)
        }
        rebuildPositionFromRecords()
        updateOpeningMetadata()

        _uiState.update {
            buildUiState(
                coach = it.coach.copy(
                    mood = CoachToneMood.IDLE,
                    message = "Ход отменён. Можно выбрать другой план.",
                    threatBanner = null,
                ),
                multiPv = persistentListOf(),
                isBotThinking = false,
                isHintLoading = false,
            )
        }
    }

    fun onRequestHint() {
        if (_uiState.value.isGameOver || position.sideToMove != playerColor) return
        hintJob?.cancel()
        hintJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isHintLoading = true,
                    coach = it.coach.copy(mood = CoachToneMood.THINKING, isStreaming = true),
                )
            }

            val snapshotFen = position.toFen()
            val movesUci = moveRecords.map { it.uci }
            val result = runCatching {
                ensureEngineStarted()
                chessEngine.analyzeOnce(
                    position = EnginePosition(fen = FenCodec.STARTPOS_FEN, moves = movesUci),
                    params = GoParams(depth = HINT_SEARCH_DEPTH, moveTimeMs = HINT_TIMEOUT_MS),
                )
            }.getOrNull()?.getOrNull()

            val bestUci = result?.bestMove?.bestMove
                ?: position.generateLegalMoves().firstOrNull()?.toUci()
            val bestMove = bestUci?.let { position.findMoveByUci(it) }

            if (bestMove != null && position.toFen() == snapshotFen) {
                val san = SanCodec.toSan(position, bestMove)
                hintArrow = BoardArrow(
                    fromSquare = bestMove.from,
                    toSquare = bestMove.to,
                    kind = ArrowKind.BEST_MOVE,
                )

                val lines = result?.linesByMultiPv
                    ?.values
                    ?.sortedBy { it.multiPv }
                    ?.take(3)
                    ?.map { info -> toMultiPvLineUi(info, position.sideToMove, result.linesByMultiPv[1]) }
                    ?.toImmutableList()
                    ?: persistentListOf(
                        MultiPvLineUi(
                            rank = 1,
                            scoreFormatted = currentScoreWhite.formatCompact(),
                            depth = HINT_SEARCH_DEPTH,
                            sanPreview = san,
                            cpDeltaFromBest = 0,
                        ),
                    )

                _uiState.update {
                    it.copy(
                        isHintLoading = false,
                        multiPvLines = lines,
                        coach = it.coach.copy(
                            mood = CoachToneMood.HAPPY,
                            message = "Рекомендуемый ход: $san.",
                            isStreaming = false,
                        ),
                    )
                }
                publishBoardState()
            } else {
                _uiState.update {
                    it.copy(
                        isHintLoading = false,
                        coach = it.coach.copy(
                            mood = CoachToneMood.IDLE,
                            message = "Подсказка сейчас недоступна.",
                            isStreaming = false,
                        ),
                    )
                }
            }
        }
    }

    fun onCopyFen() {
        viewModelScope.launch {
            _effects.send(PlayEffect.CopyText("FEN", position.toFen()))
            _effects.send(PlayEffect.ShowMessage("FEN скопирован"))
        }
    }

    fun onCopyPgn() {
        val pgn = buildPgnString(GameResult.ONGOING)
        viewModelScope.launch {
            _effects.send(PlayEffect.CopyText("PGN", pgn))
            _effects.send(PlayEffect.ShowMessage("PGN скопирован"))
        }
    }

    fun onOpenReviewFromGameOver() {
        val id = _uiState.value.gameOverDialog?.savedGameId ?: return
        viewModelScope.launch {
            _effects.send(PlayEffect.OpenReview(id))
        }
    }

    fun onNavigateBack() {
        viewModelScope.launch {
            _effects.send(PlayEffect.NavigateBack)
        }
    }

    override fun onCleared() {
        clockJob?.cancel()
        botJob?.cancel()
        hintJob?.cancel()
        coachJob?.cancel()
        super.onCleared()
    }

    private fun handlePremoveTap(square: Int, isOwnPiece: Boolean) {
        val existing = premove
        val currentSelection = selectedSquare
        if (currentSelection == null) {
            if (isOwnPiece) {
                selectedSquare = square
                publishBoardState()
            } else if (existing != null) {
                premove = null
                publishBoardState()
            }
            return
        }

        if (currentSelection == square) {
            selectedSquare = null
            publishBoardState()
            return
        }

        val piece = position.pieceOrNull(currentSelection)
        if (piece?.color == playerColor) {
            val promoType = if (
                piece.type == PieceType.PAWN &&
                (Square.rankOf(square) == 7 || Square.rankOf(square) == 0)
            ) {
                PieceType.QUEEN
            } else {
                null
            }
            premove = PremoveSpec(currentSelection, square, promoType)
            selectedSquare = null
            audioEngine.playEvent(SoundEvent.PREMOVE)
            publishBoardState()
        } else {
            selectedSquare = if (isOwnPiece) square else null
            publishBoardState()
        }
    }

    private fun applyPlayerMove(move: Move) {
        val now = System.currentTimeMillis()
        val thinkMs = (now - lastTurnTimestampMs).coerceAtLeast(0L)
        if (!timeControl.isUnlimited) {
            if (playerColor == ChessColor.WHITE) {
                whiteClockMs = (whiteClockMs + timeControl.incrementMs).coerceAtLeast(0L)
            } else {
                blackClockMs = (blackClockMs + timeControl.incrementMs).coerceAtLeast(0L)
            }
        }
        lastTurnTimestampMs = now
        hintArrow = null
        threatArrow = null

        val record = executeMoveInternal(move, thinkMs, isOpponent = false)
        requestCoachFeedback(record)

        if (checkAndHandleGameEnd()) return
        triggerBotMove()
    }

    private fun executeMoveInternal(
        move: Move,
        thinkTimeMs: Long,
        isOpponent: Boolean,
    ): PlayedMoveRecord {
        val fenBefore = position.toFen()
        val san = SanCodec.toSan(position, move)
        val uci = move.toUci()
        val phaseBefore = position.detectPhase()

        position.makeMove(move)
        val fenAfter = position.toFen()
        val isCheck = position.isInCheck()
        val isCheckmate = isCheck && position.isCheckmate()
        val drawReason = position.drawReason()
        val isGameEnd = isCheckmate || drawReason != DrawReason.NONE

        val remainingMs = if (timeControl.isUnlimited) {
            null
        } else {
            if (move.piece.color == ChessColor.WHITE) whiteClockMs else blackClockMs
        }

        lastMoveFrom = move.from
        lastMoveTo = move.to
        animationToken++

        updateOpeningMetadata()

        val record = PlayedMoveRecord(
            ply = moveRecords.size + 1,
            move = move,
            san = san,
            uci = uci,
            fenBefore = fenBefore,
            fenAfter = fenAfter,
            zobristHashAfter = position.zobristHash,
            clockRemainingMs = remainingMs,
            thinkTimeMs = thinkTimeMs,
            ecoCode = currentEcoCode,
            phase = phaseBefore,
        )
        moveRecords.add(record)

        audioEngine.playMove(
            MoveSoundFlags(
                isOpponentMove = isOpponent,
                isCapture = move.isCapture,
                isCastle = move.isCastle,
                isPromotion = move.isPromotion,
                isCheck = isCheck,
                isGameEnd = isGameEnd,
            ),
        )

        _uiState.update { buildUiState(isBotThinking = it.isBotThinking) }
        return record
    }

    private fun triggerBotMove() {
        botJob?.cancel()
        botJob = viewModelScope.launch {
            _uiState.update { it.copy(isBotThinking = true) }
            val startMs = System.currentTimeMillis()
            val ply = moveRecords.size + 1
            val legalMoves = position.generateLegalMoves()
            if (legalMoves.isEmpty()) {
                _uiState.update { it.copy(isBotThinking = false) }
                checkAndHandleGameEnd()
                return@launch
            }

            val cmd = botPersonalityEngine.buildSearchCommand(
                profile = botProfile,
                ply = ply,
                isTacticalTension = position.isInCheck(),
            )
            val botClock = if (timeControl.isUnlimited) {
                null
            } else {
                if (position.sideToMove == ChessColor.WHITE) whiteClockMs else blackClockMs
            }
            val oppClock = if (timeControl.isUnlimited) {
                null
            } else {
                if (position.sideToMove == ChessColor.WHITE) blackClockMs else whiteClockMs
            }

            val chosenMove: Move = try {
                runCatching {
                    ensureEngineStarted()
                    chessEngine.applyOptions(cmd.toUciOptions())
                }
                val goParams = cmd.toGoParams(
                    remainingClockMs = botClock,
                    opponentClockMs = oppClock,
                    incrementMs = timeControl.incrementMs,
                    whiteToMove = position.sideToMove == ChessColor.WHITE,
                    fallbackMoveTimeMs = 900L,
                )
                val snapshot = chessEngine.analyzeOnce(
                    position = EnginePosition(
                        fen = FenCodec.STARTPOS_FEN,
                        moves = moveRecords.map { it.uci },
                    ),
                    params = goParams,
                ).getOrNull()

                if (snapshot != null && snapshot.linesByMultiPv.isNotEmpty()) {
                    val topInfo = snapshot.linesByMultiPv[1]
                    topInfo?.score?.let { score ->
                        currentScoreWhite = uciScoreToWhiteScore(score, position.sideToMove)
                    }
                    val candidates = snapshot.linesByMultiPv.entries
                        .sortedBy { it.key }
                        .mapNotNull { (pvIdx, info) ->
                            val uci = info.pv.firstOrNull() ?: return@mapNotNull null
                            val parsedMove = position.findMoveByUci(uci) ?: return@mapNotNull null
                            BotCandidateMove(
                                multiPvIndex = pvIdx,
                                uci = uci,
                                cpScore = (info.score as? UciScore.Cp)?.value,
                                mateIn = (info.score as? UciScore.Mate)?.moves,
                                isTablebaseWin = (info.score as? UciScore.Tablebase)?.isWin == true,
                                isTablebaseLoss = (info.score as? UciScore.Tablebase)?.isWin == false,
                                styleFeatures = MoveStyleFeatures(
                                    isCapture = parsedMove.isCapture,
                                    isCastling = parsedMove.isCastle,
                                ),
                            )
                        }
                    if (candidates.isNotEmpty()) {
                        val decision = botPersonalityEngine.selectMove(
                            profile = botProfile,
                            candidates = candidates,
                            random = Random.Default,
                        )
                        position.findMoveByUci(decision.uci) ?: legalMoves.first()
                    } else {
                        snapshot.bestMove.bestMove?.let { position.findMoveByUci(it) } ?: legalMoves.first()
                    }
                } else {
                    pickFallbackBotMove(legalMoves)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                pickFallbackBotMove(legalMoves)
            }

            // Human-like pacing delay so bot replies feel natural.
            val targetThinkMs = botPersonalityEngine.computeThinkTimeMs(
                profile = botProfile,
                context = ThinkTimeContext(
                    ply = ply,
                    pieceCount = countPiecesOnBoard(position),
                    legalMoveCount = legalMoves.size,
                    isBookMove = false,
                    isInCheck = position.isInCheck(),
                    selectedIsCapture = chosenMove.isCapture,
                    topGapWinPercent = 5.0,
                    evalSwingWinPercent = 2.0,
                    remainingClockMs = botClock,
                    incrementMs = timeControl.incrementMs,
                ),
            ).coerceIn(220L, 1_500L)

            val elapsed = System.currentTimeMillis() - startMs
            if (elapsed < targetThinkMs) {
                delay(targetThinkMs - elapsed)
            }

            if (!isActive || _uiState.value.isGameOver) return@launch

            if (!timeControl.isUnlimited) {
                if (position.sideToMove == ChessColor.WHITE) {
                    whiteClockMs = (whiteClockMs + timeControl.incrementMs).coerceAtLeast(0L)
                } else {
                    blackClockMs = (blackClockMs + timeControl.incrementMs).coerceAtLeast(0L)
                }
            }
            lastTurnTimestampMs = System.currentTimeMillis()

            executeMoveInternal(chosenMove, targetThinkMs, isOpponent = true)
            _uiState.update { it.copy(isBotThinking = false) }

            if (checkAndHandleGameEnd()) return@launch
            tryExecutePremove()
        }
    }

    private fun tryExecutePremove() {
        val pending = premove ?: return
        premove = null
        val match = position.generateLegalMoves().firstOrNull { move ->
            move.from == pending.fromSquare &&
                move.to == pending.toSquare &&
                (!move.isPromotion || move.promotionType == (pending.promotionType ?: PieceType.QUEEN))
        }
        if (match != null) {
            applyPlayerMove(match)
        } else {
            publishBoardState()
        }
    }

    private fun pickFallbackBotMove(legalMoves: List<Move>): Move {
        val captures = legalMoves.filter { it.isCapture }
        return if (captures.isNotEmpty() && Random.nextFloat() < 0.35f) {
            captures.random()
        } else {
            legalMoves.random()
        }
    }

    private fun requestCoachFeedback(record: PlayedMoveRecord) {
        coachJob?.cancel()
        coachJob = viewModelScope.launch {
            val scoreForMover = currentScoreWhite.forSide(record.move.piece.color)
            val context = CoachContext(
                fen = record.fenAfter,
                moveNumber = (record.ply + 1) / 2,
                sideToMove = record.move.piece.color,
                phase = record.phase.toAnalyticsPhase(),
                ecoCode = currentEcoCode,
                openingName = currentOpeningText,
                playedMoveSan = record.san,
                playedMoveUci = record.uci,
                classification = MoveClassification.GOOD,
                scoreBefore = scoreForMover,
                scoreAfter = scoreForMover,
                winPctBefore = WinProbabilityCalculator.fromScore(scoreForMover),
                winPctAfter = WinProbabilityCalculator.fromScore(scoreForMover),
                deltaWinPct = 0.0,
                moveAccuracy = 85.0,
                playerColor = playerColor,
            )
            val result = runCatching {
                coachService.explainMove(
                    context = context,
                    profile = BuiltInCoachProfiles.CatChessCoach,
                    locale = "ru",
                )
            }.getOrNull() ?: return@launch

            val threatBanner = threatArrow?.let {
                ThreatBannerUi(
                    label = "Угроза",
                    targetSquare = Square.nameOf(it.toSquare),
                )
            }
            _uiState.update { state ->
                state.copy(
                    coach = CoachBannerUi(
                        mood = result.reply.toneMood.toUiMood(),
                        message = result.reply.explanation.ifBlank { result.reply.headline },
                        isStreaming = false,
                        isFromCache = result.fromCache,
                        threatBanner = threatBanner,
                    ),
                )
            }
        }
    }

    private fun checkAndHandleGameEnd(): Boolean {
        if (position.isCheckmate()) {
            val winnerIsWhite = position.sideToMove == ChessColor.BLACK
            finishGame(
                title = if (winnerIsWhite) "Победа белых" else "Победа чёрных",
                reason = "Мат",
                result = if (winnerIsWhite) GameResult.WHITE_WIN else GameResult.BLACK_WIN,
                termination = "CHECKMATE",
            )
            return true
        }
        val drawReason = position.drawReason()
        if (drawReason != DrawReason.NONE) {
            finishGame(
                title = "Ничья",
                reason = when (drawReason) {
                    DrawReason.STALEMATE -> "Пат"
                    DrawReason.FIFTY_MOVE -> "Правило 50 ходов"
                    DrawReason.SEVENTY_FIVE_MOVE -> "Правило 75 ходов"
                    DrawReason.THREEFOLD_REPETITION -> "Троекратное повторение"
                    DrawReason.FIVEFOLD_REPETITION -> "Пятикратное повторение"
                    DrawReason.INSUFFICIENT_MATERIAL -> "Недостаток материала"
                    DrawReason.NONE -> "Ничья"
                },
                result = GameResult.DRAW,
                termination = drawReason.name,
            )
            return true
        }
        return false
    }

    private fun finishGame(
        title: String,
        reason: String,
        result: GameResult,
        termination: String,
    ) {
        clockJob?.cancel()
        botJob?.cancel()
        hintJob?.cancel()
        premove = null
        pendingPromotion = null
        selectedSquare = null

        audioEngine.playEvent(SoundEvent.GAME_END)

        val immediateDialog = GameOverUi(
            title = title,
            reason = reason,
            resultPgn = result.pgnToken,
            savedGameId = null,
        )
        _uiState.update {
            buildUiState(
                isBotThinking = false,
                isHintLoading = false,
                gameOverDialog = immediateDialog,
                isGameOver = true,
            )
        }

        viewModelScope.launch {
            val savedId = saveGameToJournal(result, termination)
            if (savedId != null) {
                _uiState.update { state ->
                    state.copy(
                        gameOverDialog = state.gameOverDialog?.copy(savedGameId = savedId),
                    )
                }
            }
        }
    }

    private suspend fun saveGameToJournal(result: GameResult, termination: String): Long? {
        return runCatching {
            val whiteName = if (playerColor == ChessColor.WHITE) PLAYER_NAME else botProfile.displayNameRu
            val blackName = if (playerColor == ChessColor.BLACK) PLAYER_NAME else botProfile.displayNameRu
            val whiteElo = if (playerColor == ChessColor.WHITE) DEFAULT_PLAYER_ELO else botProfile.targetElo
            val blackElo = if (playerColor == ChessColor.BLACK) DEFAULT_PLAYER_ELO else botProfile.targetElo

            val entity = GameEntity(
                gameUuid = gameUuid,
                dedupHash = null,
                source = GameSource.PLAYED,
                whiteName = whiteName,
                blackName = blackName,
                whiteElo = whiteElo,
                blackElo = blackElo,
                playerColor = if (playerColor == ChessColor.WHITE) PlayerColor.WHITE else PlayerColor.BLACK,
                result = result,
                termination = termination,
                timeControl = timeControl.label,
                ecoCode = currentEcoCode,
                openingName = currentOpeningText.takeIf { it != INITIAL_OPENING_LABEL },
                startedAt = gameStartedAtMs,
                endedAt = System.currentTimeMillis(),
                plyCount = moveRecords.size,
                isInterrupted = false,
                pgnFull = buildPgnString(result),
                initialFen = FenCodec.STARTPOS_FEN,
                updatedAt = System.currentTimeMillis(),
            )
            val moveEntities = moveRecords.map { rec ->
                GameMoveEntity(
                    gameId = 0L,
                    parentMoveId = null,
                    ply = rec.ply,
                    isMainLine = true,
                    branchOrder = 0,
                    uci = rec.uci,
                    san = rec.san,
                    fenAfter = rec.fenAfter,
                    zobristHash = rec.zobristHashAfter,
                    clockRemainingMs = rec.clockRemainingMs,
                    thinkTimeMs = rec.thinkTimeMs,
                    ecoCode = rec.ecoCode,
                    phase = rec.phase,
                )
            }
            journalRepository.saveCompletedGame(entity, moveEntities)
        }.getOrNull()
    }

    private fun startClockLoop() {
        clockJob?.cancel()
        clockJob = viewModelScope.launch {
            var lastTick = System.currentTimeMillis()
            while (isActive && !_uiState.value.isGameOver) {
                val activeMs = if (position.sideToMove == ChessColor.WHITE) whiteClockMs else blackClockMs
                val tickDelay = if (activeMs < LOW_TIME_THRESHOLD_MS) 100L else 250L
                delay(tickDelay)
                val now = System.currentTimeMillis()
                val delta = (now - lastTick).coerceAtLeast(0L)
                lastTick = now

                if (position.sideToMove == ChessColor.WHITE) {
                    whiteClockMs = (whiteClockMs - delta).coerceAtLeast(0L)
                    if (whiteClockMs in 1..LOW_TIME_THRESHOLD_MS && !lowTimeAlertPlayedWhite) {
                        lowTimeAlertPlayedWhite = true
                        audioEngine.playEvent(SoundEvent.TENSECONDS)
                    }
                    if (whiteClockMs == 0L) {
                        finishGame("Победа чёрных", "Время вышло", GameResult.BLACK_WIN, "TIMEOUT")
                        break
                    }
                } else {
                    blackClockMs = (blackClockMs - delta).coerceAtLeast(0L)
                    if (blackClockMs in 1..LOW_TIME_THRESHOLD_MS && !lowTimeAlertPlayedBlack) {
                        lowTimeAlertPlayedBlack = true
                        audioEngine.playEvent(SoundEvent.TENSECONDS)
                    }
                    if (blackClockMs == 0L) {
                        finishGame("Победа белых", "Время вышло", GameResult.WHITE_WIN, "TIMEOUT")
                        break
                    }
                }
                _uiState.update { state ->
                    state.copy(
                        opponent = buildPlayerBarUi(isOpponent = true),
                        player = buildPlayerBarUi(isOpponent = false),
                    )
                }
            }
        }
    }

    private suspend fun ensureEngineStarted() {
        if (chessEngine.state.value != EngineState.READY) {
            chessEngine.start()
        }
    }

    private fun observeEngineState() {
        viewModelScope.launch {
            chessEngine.state.collect { engineState ->
                val ready = engineState == EngineState.READY ||
                    engineState == EngineState.SEARCHING ||
                    engineState == EngineState.PONDERING
                _uiState.update { it.copy(isEngineReady = ready) }
            }
        }
    }

    private fun observeAudioState() {
        viewModelScope.launch {
            audioEngine.state.collect { audioState ->
                _uiState.update { it.copy(isSoundMuted = audioState.isMuted) }
            }
        }
    }

    private fun rebuildPositionFromRecords() {
        val next = Position.startPosition()
        for (rec in moveRecords) {
            next.makeMove(rec.move)
        }
        position = next
        val last = moveRecords.lastOrNull()
        lastMoveFrom = last?.move?.from
        lastMoveTo = last?.move?.to
    }

    private fun updateOpeningMetadata() {
        val sanList = moveRecords.map { it.san }
        val match = ecoOpeningDetector.detectLongestMatchBySan(sanList)
        if (match != null) {
            currentEcoCode = match.entry.ecoCode
            currentOpeningText = match.entry.localizedTitle(EcoLocale.RU)
        } else if (sanList.isEmpty()) {
            currentEcoCode = null
            currentOpeningText = INITIAL_OPENING_LABEL
        }
    }

    private fun publishBoardState() {
        _uiState.update {
            it.copy(
                board = buildBoardUiState(),
                hasPremove = premove != null,
            )
        }
    }

    private fun buildUiState(
        coach: CoachBannerUi = _uiState.value.coach,
        multiPv: ImmutableList<MultiPvLineUi> = _uiState.value.multiPvLines,
        isBotThinking: Boolean = _uiState.value.isBotThinking,
        isHintLoading: Boolean = _uiState.value.isHintLoading,
        isGameOver: Boolean = _uiState.value.isGameOver,
        showResignConfirm: Boolean = _uiState.value.showResignConfirm,
        showMoreSheet: Boolean = _uiState.value.showMoreSheet,
        showCoachSheet: Boolean = _uiState.value.showCoachSheet,
        gameOverDialog: GameOverUi? = _uiState.value.gameOverDialog,
    ): PlayUiState {
        val sanList = moveRecords.map { it.san }.toImmutableList()
        val pairs = buildMovePairs(sanList)
        val winProb = WinProbabilityCalculator.evalBarFractionWhite(currentScoreWhite)
        val isWhiteAdv = when {
            currentScoreWhite.isMate() -> (currentScoreWhite.mate ?: 0) >= 0
            else -> (currentScoreWhite.cp ?: 0) >= 0
        }
        return _uiState.value.copy(
            board = buildBoardUiState(),
            fen = position.toFen(),
            eval = EvalDisplayUi(
                winProbWhite = winProb,
                formattedScore = currentScoreWhite.formatCompact(),
                isMate = currentScoreWhite.isMate(),
                isWhiteAdvantage = isWhiteAdv,
            ),
            opponent = buildPlayerBarUi(isOpponent = true),
            player = buildPlayerBarUi(isOpponent = false),
            playerColor = playerColor,
            timeControlLabel = timeControl.label,
            botId = botProfile.id,
            botName = botProfile.displayNameRu,
            botRatingLabel = botProfile.targetElo.toString(),
            openingText = currentOpeningText,
            coach = coach,
            multiPvLines = multiPv,
            moveHistorySan = sanList,
            moveHistoryPairs = pairs,
            canUndo = moveRecords.isNotEmpty() && !isGameOver,
            isBotThinking = isBotThinking,
            isHintLoading = isHintLoading,
            hasPremove = premove != null,
            isGameOver = isGameOver,
            showResignConfirm = showResignConfirm,
            showMoreSheet = showMoreSheet,
            showCoachSheet = showCoachSheet,
            gameOverDialog = gameOverDialog,
        )
    }

    private fun buildBoardUiState(): BoardUiState {
        val legalForSelection = selectedSquare?.let { sel ->
            if (position.sideToMove == playerColor) {
                position.generateLegalMoves().filter { it.from == sel }
            } else {
                emptyList()
            }
        } ?: emptyList()

        val targets = legalForSelection.map { it.to }.toImmutableSet()
        val captures = legalForSelection.filter { it.isCapture }.map { it.to }.toImmutableSet()

        val arrows = buildList {
            hintArrow?.let { add(it) }
            threatArrow?.let { add(it) }
        }.toImmutableList()

        val lastRec = moveRecords.lastOrNull()
        val animSpec = if (lastRec != null && animationToken > 0L) {
            MoveAnimationSpec(
                fromSquare = lastRec.move.from,
                toSquare = lastRec.move.to,
                pieceCode = lastRec.move.piece.toPieceCode(),
                token = animationToken,
            )
        } else {
            null
        }

        val checkSq = if (position.isInCheck()) {
            position.kingSquareOf(position.sideToMove).takeIf { Square.isValid(it) }
        } else {
            null
        }

        return BoardUiState(
            pieces = position.toPieceCodeList(),
            isFlipped = isFlipped,
            sideToMove = position.sideToMove,
            selectedSquare = selectedSquare,
            legalTargets = targets,
            legalCaptureTargets = captures,
            lastMoveFrom = lastMoveFrom,
            lastMoveTo = lastMoveTo,
            premoveFrom = premove?.fromSquare,
            premoveTo = premove?.toSquare,
            checkSquare = checkSq,
            arrows = arrows,
            promotion = pendingPromotion,
            showCoordinates = true,
            interactionEnabled = !_uiState.value.isGameOver,
            lastMoveAnimation = animSpec,
        )
    }

    private fun buildPlayerBarUi(isOpponent: Boolean): PlayerBarUi {
        val barColor = if (isOpponent) playerColor.opposite() else playerColor
        val isWhite = barColor == ChessColor.WHITE
        val clockMs = if (isWhite) whiteClockMs else blackClockMs
        val isLow = !timeControl.isUnlimited && clockMs < LOW_TIME_THRESHOLD_MS
        val balance = position.materialBalance()
        val advantage = if (isWhite) balance.coerceAtLeast(0) else (-balance).coerceAtLeast(0)

        return PlayerBarUi(
            name = if (isOpponent) botProfile.displayNameRu else PLAYER_NAME,
            ratingLabel = if (isOpponent) botProfile.targetElo.toString() else DEFAULT_PLAYER_ELO.toString(),
            isWhite = isWhite,
            clockFormatted = if (timeControl.isUnlimited) "--:--" else formatClock(clockMs),
            isLowTime = isLow,
            isActiveTurn = !_uiState.value.isGameOver && position.sideToMove == barColor,
            capturedPieces = computeCapturedPieces(byColor = barColor),
            materialAdvantage = advantage,
        )
    }

    private fun computeCapturedPieces(byColor: ChessColor): ImmutableList<PieceCode> {
        val capturedColor = byColor.opposite()
        val initialCounts = mapOf(
            PieceType.QUEEN to 1,
            PieceType.ROOK to 2,
            PieceType.BISHOP to 2,
            PieceType.KNIGHT to 2,
            PieceType.PAWN to 8,
        )
        val onBoard = mutableMapOf<PieceType, Int>()
        for (sq in 0 until Square.COUNT) {
            val piece = position.pieceOrNull(sq) ?: continue
            if (piece.color == capturedColor && piece.type != PieceType.KING) {
                onBoard[piece.type] = (onBoard[piece.type] ?: 0) + 1
            }
        }
        val list = mutableListOf<PieceCode>()
        for ((type, maxCount) in initialCounts) {
            val missing = (maxCount - (onBoard[type] ?: 0)).coerceAtLeast(0)
            val code = ru.chezok.catchess.core.chess.Piece.of(capturedColor, type).toPieceCode()
            repeat(missing) { list.add(code) }
        }
        return list.toImmutableList()
    }

    private fun buildMovePairs(sanList: List<String>): ImmutableList<MoveHistoryPairUi> {
        val pairs = ArrayList<MoveHistoryPairUi>((sanList.size + 1) / 2)
        var i = 0
        while (i < sanList.size) {
            pairs.add(
                MoveHistoryPairUi(
                    moveNumber = (i / 2) + 1,
                    whiteSan = sanList[i],
                    blackSan = sanList.getOrNull(i + 1),
                ),
            )
            i += 2
        }
        return pairs.toImmutableList()
    }

    private fun buildPgnString(result: GameResult): String = buildString {
        val whiteName = if (playerColor == ChessColor.WHITE) PLAYER_NAME else botProfile.displayNameRu
        val blackName = if (playerColor == ChessColor.BLACK) PLAYER_NAME else botProfile.displayNameRu
        appendLine("[Event \"CatChessCoach Local Game\"]")
        appendLine("[Site \"Android\"]")
        appendLine("[White \"$whiteName\"]")
        appendLine("[Black \"$blackName\"]")
        appendLine("[Result \"${result.pgnToken}\"]")
        currentEcoCode?.let { appendLine("[ECO \"$it\"]") }
        appendLine("[TimeControl \"${timeControl.label}\"]")
        appendLine()
        val pairs = buildMovePairs(moveRecords.map { it.san })
        append(
            pairs.joinToString(" ") { p ->
                if (p.blackSan != null) "${p.moveNumber}. ${p.whiteSan} ${p.blackSan}"
                else "${p.moveNumber}. ${p.whiteSan}"
            },
        )
        if (pairs.isNotEmpty()) append(' ')
        append(result.pgnToken)
    }

    private fun toMultiPvLineUi(
        info: EngineInfo,
        sideToMove: ChessColor,
        bestInfo: EngineInfo?,
    ): MultiPvLineUi {
        val scoreWhite = info.score?.let { uciScoreToWhiteScore(it, sideToMove) } ?: ScoreValue.fromCp(0)
        val bestCp = (bestInfo?.score as? UciScore.Cp)?.value ?: 0
        val curCp = (info.score as? UciScore.Cp)?.value ?: bestCp
        return MultiPvLineUi(
            rank = info.multiPv,
            scoreFormatted = scoreWhite.formatCompact(),
            depth = info.depth ?: 0,
            sanPreview = info.pv.take(5).joinToString(" "),
            cpDeltaFromBest = abs(bestCp - curCp),
        )
    }

    private fun uciScoreToWhiteScore(score: UciScore, sideToMove: ChessColor): ScoreValue {
        val moverScore = when (score) {
            is UciScore.Cp -> ScoreValue.fromCp(score.value)
            is UciScore.Mate -> ScoreValue.fromMate(score.moves)
            is UciScore.Tablebase -> ScoreValue.fromCp(score.rawCp)
        }
        return if (sideToMove == ChessColor.WHITE) moverScore else moverScore.negate()
    }

    private fun countPiecesOnBoard(pos: Position): Int {
        var count = 0
        for (sq in 0 until Square.COUNT) {
            if (pos.pieceOrNull(sq) != null) count++
        }
        return count
    }

    companion object {
        private const val DEFAULT_BOT_ID = "player_1450"
        private const val PLAYER_NAME = "Вы"
        private const val DEFAULT_PLAYER_ELO = 1500
        private const val INITIAL_OPENING_LABEL = "Начальная позиция"
        private const val LOW_TIME_THRESHOLD_MS = 10_000L
        private const val HINT_SEARCH_DEPTH = 14
        private const val HINT_TIMEOUT_MS = 900L

        fun formatClock(ms: Long): String {
            val safe = ms.coerceAtLeast(0L)
            return if (safe < LOW_TIME_THRESHOLD_MS) {
                val secs = safe / 1_000L
                val tenths = (safe % 1_000L) / 100L
                String.format(Locale.US, "00:%02d.%d", secs, tenths)
            } else {
                val totalSeconds = safe / 1_000L
                val minutes = totalSeconds / 60L
                val seconds = totalSeconds % 60L
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }

        private fun resolvePlayerColor(token: String): ChessColor = when (token.uppercase(Locale.US)) {
            "BLACK" -> ChessColor.BLACK
            "AUTO", "RANDOM" -> if (Random.nextBoolean()) ChessColor.WHITE else ChessColor.BLACK
            else -> ChessColor.WHITE
        }
    }
}

private fun AiCoachToneMood.toUiMood(): CoachToneMood = when (this) {
    AiCoachToneMood.IDLE -> CoachToneMood.IDLE
    AiCoachToneMood.HAPPY -> CoachToneMood.HAPPY
    AiCoachToneMood.THINKING -> CoachToneMood.THINKING
    AiCoachToneMood.WARNING -> CoachToneMood.WARNING
    AiCoachToneMood.ALERT -> CoachToneMood.ALERT
}

private fun ChessGamePhase.toAnalyticsPhase(): AnalyticsGamePhase = when (this) {
    ChessGamePhase.OPENING -> AnalyticsGamePhase.OPENING
    ChessGamePhase.MIDDLEGAME -> AnalyticsGamePhase.MIDDLEGAME
    ChessGamePhase.ENDGAME -> AnalyticsGamePhase.ENDGAME
}
