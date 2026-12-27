package ru.chezok.catchess.feature.review

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.ai.BuiltInCoachProfiles
import ru.chezok.catchess.core.ai.CoachContext
import ru.chezok.catchess.core.ai.CoachService
import ru.chezok.catchess.core.ai.CoachToneMood as AiCoachToneMood
import ru.chezok.catchess.core.ai.OfflineTemplateCoach
import ru.chezok.catchess.core.ai.TacticalMotifPayload
import ru.chezok.catchess.core.analysis.AnalysisConfig
import ru.chezok.catchess.core.analysis.AnalysisPipeline
import ru.chezok.catchess.core.analysis.AnalysisPreset
import ru.chezok.catchess.core.analysis.MoveEvaluation
import ru.chezok.catchess.core.analysis.ReviewResult
import ru.chezok.catchess.core.analysis.ReviewStage
import ru.chezok.catchess.core.analytics.GamePhase as AnalyticsGamePhase
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.analytics.ScoreValue
import ru.chezok.catchess.core.analytics.TacticalMotif
import ru.chezok.catchess.core.analytics.WinProbabilityCalculator
import ru.chezok.catchess.core.chess.Color as ChessColor
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.chess.GameNode
import ru.chezok.catchess.core.chess.GamePhase as ChessGamePhase
import ru.chezok.catchess.core.chess.Move
import ru.chezok.catchess.core.chess.PieceType
import ru.chezok.catchess.core.chess.Position
import ru.chezok.catchess.core.chess.SanCodec
import ru.chezok.catchess.core.chess.Square
import ru.chezok.catchess.core.data.db.GameEntity
import ru.chezok.catchess.core.data.db.MoveAnalysisEntity
import ru.chezok.catchess.core.data.repository.GameJournalRepository
import ru.chezok.catchess.core.data.repository.GameMoveWithAnalysis
import ru.chezok.catchess.core.data.repository.GameSummaryReport
import ru.chezok.catchess.core.data.repository.JournalStatsAggregator
import ru.chezok.catchess.core.data.repository.ReviewSummaryFields
import ru.chezok.catchess.core.designsystem.board.ArrowKind
import ru.chezok.catchess.core.designsystem.board.BoardArrow
import ru.chezok.catchess.core.designsystem.board.BoardBadge
import ru.chezok.catchess.core.designsystem.board.BoardUiState
import ru.chezok.catchess.core.designsystem.board.MoveAnimationSpec
import ru.chezok.catchess.core.designsystem.board.PromotionState
import ru.chezok.catchess.core.designsystem.board.toPieceCode
import ru.chezok.catchess.core.designsystem.board.toPieceCodeList
import ru.chezok.catchess.core.designsystem.components.CoachToneMood
import ru.chezok.catchess.core.designsystem.components.EvalGraphPoint
import ru.chezok.catchess.core.engine.EcoLocale
import ru.chezok.catchess.core.engine.EcoOpeningDetector
import ru.chezok.catchess.core.skins.ChessAudioEngine
import ru.chezok.catchess.core.skins.MoveSoundFlags
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs

private data class MainlinePly(
    val ply: Int,
    val moveId: Long?,
    val move: Move?,
    val san: String,
    val uci: String,
    val fenBefore: String,
    val fenAfter: String,
    val position: Position,
    val phase: ChessGamePhase,
)

private data class SandboxStep(
    val move: Move,
    val san: String,
    val uci: String,
    val fenAfter: String,
    val position: Position,
)

/**
 * Hilt ViewModel driving the Game Review screen:
 * - Launches [AnalysisPipeline] with pause / resume / cancel lifecycle
 * - Scrubs positions by move buttons or clicking/dragging on [EvalGraphCanvas]
 * - Toggles Best, Threat, and MultiPV arrows
 * - Runs interactive Sandbox / Explorer branches and returns to the mainline
 * - Requests AI coach explanations from [CoachService]
 * - Loads accuracy summaries and counts for all 10 [MoveClassification] categories
 */
@HiltViewModel
class ReviewViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val analysisPipeline: AnalysisPipeline,
    private val journalRepository: GameJournalRepository,
    private val statsAggregator: JournalStatsAggregator,
    private val coachService: CoachService,
    private val ecoOpeningDetector: EcoOpeningDetector,
    private val audioEngine: ChessAudioEngine,
) : ViewModel() {

    private val gameId: Long = savedStateHandle["gameId"] ?: 0L

    private var gameEntity: GameEntity? = null
    private var initialFen: String = FenCodec.STARTPOS_FEN
    private var startPosition: Position = Position.startPosition()
    private val mainline = mutableListOf<MainlinePly>()
    private val evaluationsByPly = mutableMapOf<Int, MoveEvaluation>()
    private val storedAnalysisByPly = mutableMapOf<Int, MoveAnalysisEntity>()
    private val coachCacheByPly = mutableMapOf<Int, ReviewCoachUi>()

    private var currentPly: Int = 0
    private var isFlipped: Boolean = false
    private var animationToken: Long = 0L

    // Sandbox branch state (kept isolated from mainline)
    private var isSandboxBranch: Boolean = false
    private var sandboxBasePly: Int = 0
    private val sandboxHistory = mutableListOf<SandboxStep>()
    private var sandboxSelectedSquare: Int? = null
    private var sandboxPromotion: PromotionState? = null
    private var sandboxMultiPv: ImmutableList<ReviewMultiPvLineUi> = persistentListOf()
    private var sandboxScoreWhite: ScoreValue? = null

    private var analysisJob: Job? = null
    private var coachJob: Job? = null
    private var sandboxAnalysisJob: Job? = null

    private val _uiState = MutableStateFlow(ReviewUiState(gameId = gameId))
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    private val _effects = Channel<ReviewEffect>(Channel.BUFFERED)
    val effects: Flow<ReviewEffect> = _effects.receiveAsFlow()

    init {
        observePipelineProgress()
        if (gameId > 0L) {
            loadGame(gameId)
        }
    }

    fun loadGame(targetGameId: Long) {
        viewModelScope.launch {
            val game = journalRepository.observeGame(targetGameId).firstOrNull()
            val tree = journalRepository.observeGameTree(targetGameId).firstOrNull().orEmpty()
            if (game == null) {
                _effects.send(ReviewEffect.ShowMessage("Партия не найдена"))
                return@launch
            }

            gameEntity = game
            initialFen = game.initialFen.ifBlank { FenCodec.STARTPOS_FEN }
            startPosition = FenCodec.decodeOrNull(initialFen) ?: Position.startPosition()
            buildMainlineFromDb(tree)

            isFlipped = game.playerColor == ru.chezok.catchess.core.data.repository.PlayerColor.BLACK
            currentPly = 0
            isSandboxBranch = false
            sandboxHistory.clear()
            sandboxSelectedSquare = null
            sandboxPromotion = null

            val report = statsAggregator.getGameSummaryReport(targetGameId)
            applyReportSummary(game, report)
            publishCurrentPly(animate = false)

            if (storedAnalysisByPly.isEmpty() && mainline.isNotEmpty()) {
                startAnalysis()
            } else if (mainline.isNotEmpty()) {
                // Jump to first ply with interesting move or ply 1
                currentPly = 1
                publishCurrentPly(animate = false)
                requestCoachForCurrentPly()
            }
        }
    }

    fun startAnalysis(preset: AnalysisPreset = AnalysisPreset.BALANCED) {
        val game = gameEntity ?: return
        if (mainline.isEmpty()) return
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch {
            try {
                val root = buildGameTreeRoot()
                val config = AnalysisConfig.forPreset(preset)
                val result = analysisPipeline.analyzeGame(root = root, config = config)
                applyAnalysisResult(game, result)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _effects.send(ReviewEffect.ShowMessage("Ошибка анализа: ${t.message ?: "неизвестно"}"))
            }
        }
    }

    fun onPauseAnalysis() {
        viewModelScope.launch {
            analysisPipeline.pause()
        }
    }

    fun onResumeAnalysis() {
        viewModelScope.launch {
            analysisPipeline.resume()
        }
    }

    fun onCancelAnalysis() {
        viewModelScope.launch {
            analysisPipeline.cancel()
            analysisJob?.cancel()
        }
    }

    fun onTogglePauseResume() {
        val p = _uiState.value.analysisProgress
        if (!p.isRunning) {
            startAnalysis()
        } else if (p.isPaused) {
            onResumeAnalysis()
        } else {
            onPauseAnalysis()
        }
    }

    fun onFirstPly() {
        exitSandboxIfNeeded()
        if (currentPly != 0) {
            currentPly = 0
            publishCurrentPly(animate = true)
        }
    }

    fun onPrevPly() {
        if (isSandboxBranch) {
            if (sandboxHistory.isNotEmpty()) {
                sandboxHistory.removeAt(sandboxHistory.lastIndex)
                sandboxSelectedSquare = null
                sandboxPromotion = null
                if (sandboxHistory.isEmpty()) {
                    isSandboxBranch = false
                    sandboxMultiPv = persistentListOf()
                    sandboxScoreWhite = null
                } else {
                    analyzeActiveSandboxPosition()
                }
                publishCurrentPly(animate = true)
            } else {
                onExitSandbox()
            }
            return
        }
        if (currentPly > 0) {
            currentPly--
            publishCurrentPly(animate = true)
            playNavigationSound(mainline.getOrNull(currentPly - 1))
            requestCoachForCurrentPly()
        }
    }

    fun onNextPly() {
        if (isSandboxBranch) return
        if (currentPly < mainline.size) {
            currentPly++
            publishCurrentPly(animate = true)
            playNavigationSound(mainline.getOrNull(currentPly - 1))
            requestCoachForCurrentPly()
        }
    }

    fun onLastPly() {
        exitSandboxIfNeeded()
        if (currentPly != mainline.size) {
            currentPly = mainline.size
            publishCurrentPly(animate = true)
            requestCoachForCurrentPly()
        }
    }

    fun onSelectPly(plyIndex: Int) {
        val clamped = plyIndex.coerceIn(0, mainline.size)
        exitSandboxIfNeeded()
        if (clamped == currentPly) return
        currentPly = clamped
        publishCurrentPly(animate = false)
        requestCoachForCurrentPly()
    }

    fun onFlipBoard() {
        isFlipped = !isFlipped
        publishCurrentPly(animate = false)
    }

    fun onToggleBestArrow() {
        _uiState.update { it.copy(showBestArrow = !it.showBestArrow) }
        publishCurrentPly(animate = false)
    }

    fun onToggleThreatArrow() {
        _uiState.update { it.copy(showThreatArrow = !it.showThreatArrow) }
        publishCurrentPly(animate = false)
    }

    fun onToggleMultiPvArrows() {
        _uiState.update { it.copy(showMultiPvArrows = !it.showMultiPvArrows) }
        publishCurrentPly(animate = false)
    }

    fun onSelectCompactTab(tab: ReviewTab) {
        _uiState.update { it.copy(compactReviewTab = tab) }
    }

    fun onOpenReportSheet() {
        _uiState.update { it.copy(showReportSheet = true) }
    }

    fun onDismissReportSheet() {
        _uiState.update { it.copy(showReportSheet = false) }
    }

    fun onToggleSandbox() {
        if (isSandboxBranch) {
            onExitSandbox()
        } else {
            isSandboxBranch = true
            sandboxBasePly = currentPly
            sandboxHistory.clear()
            sandboxSelectedSquare = null
            sandboxPromotion = null
            sandboxMultiPv = persistentListOf()
            sandboxScoreWhite = null
            publishCurrentPly(animate = false)
            analyzeActiveSandboxPosition()
        }
    }

    fun onExitSandbox() {
        sandboxAnalysisJob?.cancel()
        isSandboxBranch = false
        sandboxHistory.clear()
        sandboxSelectedSquare = null
        sandboxPromotion = null
        sandboxMultiPv = persistentListOf()
        sandboxScoreWhite = null
        publishCurrentPly(animate = false)
    }

    fun onSquareTap(square: Int) {
        if (!Square.isValid(square) || sandboxPromotion != null) return
        val activePos = activePosition()
        val piece = activePos.pieceOrNull(square)
        val isSideToMovePiece = piece?.color == activePos.sideToMove

        val selected = sandboxSelectedSquare
        if (selected == null) {
            if (isSideToMovePiece) {
                sandboxSelectedSquare = square
                publishCurrentPly(animate = false)
            }
            return
        }
        if (selected == square) {
            sandboxSelectedSquare = null
            publishCurrentPly(animate = false)
            return
        }
        val candidates = activePos.generateLegalMoves()
            .filter { it.from == selected && it.to == square }
        if (candidates.isNotEmpty()) {
            sandboxSelectedSquare = null
            if (candidates.any { it.isPromotion }) {
                sandboxPromotion = PromotionState(
                    file = Square.fileOf(square),
                    isWhite = activePos.sideToMove == ChessColor.WHITE,
                    targetSquare = square,
                    fromSquare = selected,
                )
                publishCurrentPly(animate = false)
            } else {
                applySandboxMove(candidates.first())
            }
            return
        }
        sandboxSelectedSquare = if (isSideToMovePiece) square else null
        publishCurrentPly(animate = false)
    }

    fun onMoveAttempt(fromSquare: Int, toSquare: Int) {
        if (!Square.isValid(fromSquare) || !Square.isValid(toSquare) || fromSquare == toSquare) return
        val activePos = activePosition()
        val candidates = activePos.generateLegalMoves()
            .filter { it.from == fromSquare && it.to == toSquare }
        if (candidates.isEmpty()) {
            sandboxSelectedSquare = null
            publishCurrentPly(animate = false)
            return
        }
        sandboxSelectedSquare = null
        if (candidates.any { it.isPromotion }) {
            sandboxPromotion = PromotionState(
                file = Square.fileOf(toSquare),
                isWhite = activePos.sideToMove == ChessColor.WHITE,
                targetSquare = toSquare,
                fromSquare = fromSquare,
            )
            publishCurrentPly(animate = false)
        } else {
            applySandboxMove(candidates.first())
        }
    }

    fun onSelectPromotion(pieceType: PieceType) {
        val promo = sandboxPromotion ?: return
        sandboxPromotion = null
        val activePos = activePosition()
        val move = activePos.generateLegalMoves().firstOrNull {
            it.from == promo.fromSquare &&
                it.to == promo.targetSquare &&
                it.promotionType == pieceType
        }
        if (move != null) {
            applySandboxMove(move)
        } else {
            publishCurrentPly(animate = false)
        }
    }

    fun onCancelPromotion() {
        if (sandboxPromotion != null) {
            sandboxPromotion = null
            publishCurrentPly(animate = false)
        }
    }

    fun onClickMultiPvLine(line: ReviewMultiPvLineUi) {
        val uci = line.firstMoveUci ?: return
        val move = activePosition().findMoveByUci(uci) ?: return
        applySandboxMove(move)
    }

    fun onRequestCoachExplanation() {
        requestCoachForCurrentPly(forceRefresh = true)
    }

    fun onNavigateBack() {
        viewModelScope.launch {
            analysisPipeline.cancel()
            _effects.send(ReviewEffect.NavigateBack)
        }
    }

    override fun onCleared() {
        analysisJob?.cancel()
        coachJob?.cancel()
        sandboxAnalysisJob?.cancel()
        super.onCleared()
    }

    private fun applySandboxMove(move: Move) {
        if (!isSandboxBranch) {
            isSandboxBranch = true
            sandboxBasePly = currentPly
            sandboxHistory.clear()
        }
        val basePos = activePosition().copy()
        val san = SanCodec.toSan(basePos, move)
        val uci = move.toUci()
        basePos.makeMove(move)
        val fenAfter = basePos.toFen()
        sandboxHistory.add(
            SandboxStep(
                move = move,
                san = san,
                uci = uci,
                fenAfter = fenAfter,
                position = basePos,
            ),
        )
        animationToken++
        audioEngine.playMove(
            MoveSoundFlags(
                isCapture = move.isCapture,
                isCastle = move.isCastle,
                isPromotion = move.isPromotion,
                isCheck = basePos.isInCheck(),
                isGameEnd = basePos.isCheckmate() || basePos.isStalemate(),
            ),
        )
        publishCurrentPly(animate = true)
        analyzeActiveSandboxPosition()
    }

    private fun analyzeActiveSandboxPosition() {
        sandboxAnalysisJob?.cancel()
        val activeFen = activePosition().toFen()
        sandboxAnalysisJob = viewModelScope.launch {
            val snap = runCatching {
                analysisPipeline.analyzeSandboxPosition(
                    fen = activeFen,
                    depth = 14,
                    multiPv = 3,
                    moveTimeMs = 450L,
                )
            }.getOrNull() ?: return@launch

            val bestCp = snap.linesByRank(1)?.scoreWhite?.cp ?: 0
            sandboxScoreWhite = snap.bestLine?.scoreWhite
            sandboxMultiPv = snap.lines
                .sortedBy { it.rank }
                .take(3)
                .map { line ->
                    ReviewMultiPvLineUi(
                        rank = line.rank,
                        scoreFormatted = line.scoreWhite.formatCompact(),
                        depth = line.depth,
                        preview = line.movesUci.take(5).joinToString(" "),
                        firstMoveUci = line.bestMoveUci,
                        cpDeltaFromBest = abs(bestCp - (line.scoreWhite.cp ?: bestCp)),
                    )
                }
                .toImmutableList()

            if (isSandboxBranch) {
                publishCurrentPly(animate = false)
            }
        }
    }

    private fun exitSandboxIfNeeded() {
        if (isSandboxBranch) {
            onExitSandbox()
        }
    }

    private fun observePipelineProgress() {
        viewModelScope.launch {
            analysisPipeline.progress.collect { progress ->
                val isRunning = progress.phase != ReviewStage.COMPLETED &&
                    progress.phase != ReviewStage.CANCELLED &&
                    progress.totalSteps > 0
                val status = when (progress.phase) {
                    ReviewStage.PREPARING -> "Подготовка..."
                    ReviewStage.PASS1_FAST_SCAN -> "Быстрый проход"
                    ReviewStage.PASS2_DEEP_CRITICAL -> "Глубокий анализ"
                    ReviewStage.THREAT_SCAN -> "Поиск угроз"
                    ReviewStage.FINALIZING -> "Сохранение..."
                    ReviewStage.COMPLETED -> "Готово"
                    ReviewStage.CANCELLED -> "Отменено"
                }
                _uiState.update { state ->
                    state.copy(
                        analysisProgress = ReviewAnalysisProgressUi(
                            stage = progress.phase,
                            fraction = progress.fraction,
                            completedSteps = progress.completedSteps,
                            totalSteps = progress.totalSteps,
                            isRunning = isRunning,
                            isPaused = progress.isPaused,
                            statusLabel = status,
                        ),
                    )
                }
            }
        }
    }

    private fun buildMainlineFromDb(tree: List<GameMoveWithAnalysis>) {
        mainline.clear()
        storedAnalysisByPly.clear()
        val mainMoves = tree.filter { it.move.isMainLine }.sortedBy { it.move.ply }
        val cursor = startPosition.copy()
        for (item in mainMoves) {
            val fenBefore = cursor.toFen()
            val move = cursor.findMoveByUci(item.move.uci)
                ?: SanCodec.parseSan(cursor, item.move.san)
            val san = item.move.san.ifBlank {
                if (move != null) SanCodec.toSan(cursor, move) else item.move.uci
            }
            if (move != null) {
                cursor.makeMove(move)
            }
            val posAfter = move?.let { cursor.copy() }
                ?: FenCodec.decodeOrNull(item.move.fenAfter)
                ?: cursor.copy()
            val fenAfter = item.move.fenAfter.ifBlank { posAfter.toFen() }

            mainline.add(
                MainlinePly(
                    ply = item.move.ply,
                    moveId = item.move.id,
                    move = move,
                    san = san,
                    uci = item.move.uci,
                    fenBefore = fenBefore,
                    fenAfter = fenAfter,
                    position = posAfter,
                    phase = item.move.phase,
                ),
            )
            item.analysis?.let { storedAnalysisByPly[item.move.ply] = it }
        }
    }

    private fun buildGameTreeRoot(): GameNode {
        val root = GameNode(fen = initialFen, ply = 0)
        var parent = root
        for (item in mainline) {
            val node = GameNode(
                move = item.move,
                san = item.san,
                uci = item.uci,
                ply = item.ply,
                fen = item.fenAfter,
                parent = parent,
            )
            parent.children.add(node)
            parent = node
        }
        return root
    }

    private suspend fun applyAnalysisResult(game: GameEntity, result: ReviewResult) {
        evaluationsByPly.clear()
        for (eval in result.evaluations) {
            evaluationsByPly[eval.ply] = eval
        }

        val now = System.currentTimeMillis()
        val analysesToSave = result.evaluations.mapNotNull { eval ->
            val moveId = mainline.firstOrNull { it.ply == eval.ply }?.moveId ?: return@mapNotNull null
            val scoreVal = when (eval.scoreAfterWhite.type) {
                ScoreType.CP -> eval.scoreAfterWhite.cp ?: 0
                ScoreType.MATE -> eval.scoreAfterWhite.mate ?: 0
                ScoreType.TABLEBASE -> 0
            }
            MoveAnalysisEntity(
                moveId = moveId,
                positionCacheKey = null,
                engineVersion = "stockfish-17",
                scoreType = eval.scoreAfterWhite.type,
                scoreValue = scoreVal,
                wdlWin = null,
                wdlDraw = null,
                wdlLoss = null,
                winPctBefore = eval.moverWinPctBefore,
                winPctAfter = eval.moverWinPctAfter,
                deltaWinPct = eval.deltaWinPct,
                moveAccuracy = eval.moveAccuracy,
                classification = eval.classification,
                bestMoveUci = eval.bestMoveUci,
                bestMoveSan = eval.bestMoveSan,
                pv1Json = null,
                pv2Json = null,
                pv3Json = null,
                threatUci = eval.threat?.uci,
                threatSan = eval.threat?.san,
                seeValue = eval.seeValue,
                isSacrifice = eval.isSacrifice,
                motifsJson = eval.motifs.joinToString(",", "[", "]") { "\"${it.name}\"" },
                depth = eval.depth,
                multiPv = eval.pvLines.size.coerceAtLeast(1),
                nodes = eval.nodes,
                analyzedAt = now,
            )
        }

        val summaryFields = ReviewSummaryFields(
            whiteAccuracy = result.whiteSummary.overallAccuracy,
            blackAccuracy = result.blackSummary.overallAccuracy,
            whiteOpeningAcc = result.whiteSummary.byPhase[AnalyticsGamePhase.OPENING]?.accuracy,
            whiteMiddlegameAcc = result.whiteSummary.byPhase[AnalyticsGamePhase.MIDDLEGAME]?.accuracy,
            whiteEndgameAcc = result.whiteSummary.byPhase[AnalyticsGamePhase.ENDGAME]?.accuracy,
            blackOpeningAcc = result.blackSummary.byPhase[AnalyticsGamePhase.OPENING]?.accuracy,
            blackMiddlegameAcc = result.blackSummary.byPhase[AnalyticsGamePhase.MIDDLEGAME]?.accuracy,
            blackEndgameAcc = result.blackSummary.byPhase[AnalyticsGamePhase.ENDGAME]?.accuracy,
            whiteEstElo = result.whiteSummary.estimatedGameElo,
            blackEstElo = result.blackSummary.estimatedGameElo,
        )

        journalRepository.saveGameReview(
            gameId = game.id,
            engineVersion = "stockfish-17",
            depth = 18,
            analyses = analysesToSave,
            summaryFields = summaryFields,
        )

        val whiteReport = SideSummaryReportUi(
            name = game.whiteName,
            accuracyPercent = result.whiteSummary.overallAccuracy?.toFloat(),
            openingAccuracy = result.whiteSummary.byPhase[AnalyticsGamePhase.OPENING]?.accuracy?.toFloat(),
            middlegameAccuracy = result.whiteSummary.byPhase[AnalyticsGamePhase.MIDDLEGAME]?.accuracy?.toFloat(),
            endgameAccuracy = result.whiteSummary.byPhase[AnalyticsGamePhase.ENDGAME]?.accuracy?.toFloat(),
            estimatedElo = result.whiteSummary.estimatedGameElo,
            classCounts = result.whiteSummary.classificationCounts.toImmutableMap(),
        )
        val blackReport = SideSummaryReportUi(
            name = game.blackName,
            accuracyPercent = result.blackSummary.overallAccuracy?.toFloat(),
            openingAccuracy = result.blackSummary.byPhase[AnalyticsGamePhase.OPENING]?.accuracy?.toFloat(),
            middlegameAccuracy = result.blackSummary.byPhase[AnalyticsGamePhase.MIDDLEGAME]?.accuracy?.toFloat(),
            endgameAccuracy = result.blackSummary.byPhase[AnalyticsGamePhase.ENDGAME]?.accuracy?.toFloat(),
            estimatedElo = result.blackSummary.estimatedGameElo,
            classCounts = result.blackSummary.classificationCounts.toImmutableMap(),
        )

        _uiState.update { state ->
            state.copy(
                whiteReport = whiteReport,
                blackReport = blackReport,
            )
        }
        publishCurrentPly(animate = false)
        requestCoachForCurrentPly()
    }

    private fun applyReportSummary(game: GameEntity, report: GameSummaryReport?) {
        val whiteReport = SideSummaryReportUi(
            name = game.whiteName,
            accuracyPercent = (report?.white?.accuracy ?: game.whiteAccuracy)?.toFloat(),
            openingAccuracy = (report?.white?.openingAccuracy ?: game.whiteOpeningAcc)?.toFloat(),
            middlegameAccuracy = (report?.white?.middlegameAccuracy ?: game.whiteMiddlegameAcc)?.toFloat(),
            endgameAccuracy = (report?.white?.endgameAccuracy ?: game.whiteEndgameAcc)?.toFloat(),
            estimatedElo = report?.white?.estElo ?: game.whiteEstElo,
            classCounts = (report?.white?.countsByClassification ?: emptyMap()).toImmutableMap(),
        )
        val blackReport = SideSummaryReportUi(
            name = game.blackName,
            accuracyPercent = (report?.black?.accuracy ?: game.blackAccuracy)?.toFloat(),
            openingAccuracy = (report?.black?.openingAccuracy ?: game.blackOpeningAcc)?.toFloat(),
            middlegameAccuracy = (report?.black?.middlegameAccuracy ?: game.blackMiddlegameAcc)?.toFloat(),
            endgameAccuracy = (report?.black?.endgameAccuracy ?: game.blackEndgameAcc)?.toFloat(),
            estimatedElo = report?.black?.estElo ?: game.blackEstElo,
            classCounts = (report?.black?.countsByClassification ?: emptyMap()).toImmutableMap(),
        )
        _uiState.update {
            it.copy(
                gameId = game.id,
                title = "${game.whiteName} — ${game.blackName}",
                resultPgn = game.result.pgnToken,
                whiteReport = whiteReport,
                blackReport = blackReport,
            )
        }
    }

    private fun requestCoachForCurrentPly(forceRefresh: Boolean = false) {
        if (isSandboxBranch || currentPly <= 0) return
        val plyItem = mainline.getOrNull(currentPly - 1) ?: return
        val eval = evaluationsByPly[currentPly]
        val stored = storedAnalysisByPly[currentPly]
        if (!forceRefresh) {
            coachCacheByPly[currentPly]?.let { cached ->
                _uiState.update { it.copy(coach = cached) }
                return
            }
        }
        val classification = eval?.classification ?: stored?.classification ?: return

        coachJob?.cancel()
        coachJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    coach = it.coach.copy(
                        mood = CoachToneMood.THINKING,
                        isLoading = true,
                    ),
                )
            }
            val mover = if (currentPly % 2 == 1) ChessColor.WHITE else ChessColor.BLACK
            val scoreBeforeWhite = eval?.scoreBeforeWhite ?: ScoreValue.fromCp(0)
            val scoreAfterWhite = eval?.scoreAfterWhite
                ?: stored?.toScoreValue()
                ?: ScoreValue.fromCp(0)
            val winBefore = eval?.moverWinPctBefore ?: stored?.winPctBefore ?: 50.0
            val winAfter = eval?.moverWinPctAfter ?: stored?.winPctAfter ?: 50.0
            val delta = eval?.deltaWinPct ?: stored?.deltaWinPct ?: 0.0
            val moveAcc = eval?.moveAccuracy ?: stored?.moveAccuracy ?: 100.0
            val motifs = eval?.motifs.orEmpty().map { TacticalMotifPayload(type = it) }

            val openingMatch = ecoOpeningDetector.detectLongestMatchBySan(
                mainline.take(currentPly).map { it.san },
            )

            val context = CoachContext(
                fen = plyItem.fenAfter,
                moveNumber = (currentPly + 1) / 2,
                sideToMove = mover,
                phase = plyItem.phase.toAnalyticsPhase(),
                ecoCode = openingMatch?.entry?.ecoCode,
                openingName = openingMatch?.entry?.nameRu,
                playedMoveSan = plyItem.san,
                playedMoveUci = plyItem.uci,
                classification = classification,
                scoreBefore = scoreBeforeWhite.forSide(mover),
                scoreAfter = scoreAfterWhite.forSide(mover),
                winPctBefore = winBefore,
                winPctAfter = winAfter,
                deltaWinPct = delta,
                moveAccuracy = moveAcc,
                bestMoveSan = eval?.bestMoveSan ?: stored?.bestMoveSan,
                pv1San = eval?.pvLines?.firstOrNull()?.movesUci?.take(4).orEmpty(),
                threatMoveSan = eval?.threat?.san ?: stored?.threatSan,
                seeValue = eval?.seeValue ?: stored?.seeValue,
                isSacrifice = eval?.isSacrifice ?: stored?.isSacrifice ?: false,
                tacticalMotifs = motifs,
            )

            val result = runCatching {
                coachService.explainMove(
                    context = context,
                    profile = BuiltInCoachProfiles.CatChessCoach,
                    locale = "ru",
                    forceRefresh = forceRefresh,
                )
            }.getOrNull()

            if (result != null) {
                val coachUi = ReviewCoachUi(
                    mood = result.reply.toneMood.toUiMood(),
                    headline = result.reply.headline,
                    message = result.reply.explanation.ifBlank { result.reply.headline },
                    isLoading = false,
                    isFromCache = result.fromCache,
                )
                coachCacheByPly[currentPly] = coachUi
                _uiState.update { it.copy(coach = coachUi) }
            }
        }
    }

    private fun publishCurrentPly(animate: Boolean) {
        val currentState = _uiState.value
        val activePos = activePosition()
        val activePlyItem = if (isSandboxBranch) null else mainline.getOrNull(currentPly - 1)
        val eval = if (isSandboxBranch) null else evaluationsByPly[currentPly]
        val stored = if (isSandboxBranch) null else storedAnalysisByPly[currentPly]

        val scoreWhite = when {
            isSandboxBranch -> sandboxScoreWhite ?: ScoreValue.fromCp(0)
            eval != null -> eval.scoreAfterWhite
            stored != null -> stored.toScoreValue()
            else -> ScoreValue.fromCp(0)
        }
        val winProb = WinProbabilityCalculator.evalBarFractionWhite(scoreWhite)
        val isWhiteAdv = if (scoreWhite.isMate()) (scoreWhite.mate ?: 0) >= 0 else (scoreWhite.cp ?: 0) >= 0

        val lastMove = if (isSandboxBranch) sandboxHistory.lastOrNull()?.move else activePlyItem?.move
        if (animate && lastMove != null) {
            animationToken++
        }

        val classification = eval?.classification ?: stored?.classification
        val badge = if (!isSandboxBranch && lastMove != null && classification != null) {
            BoardBadge(square = lastMove.to, classification = classification)
        } else {
            null
        }

        val arrows = buildArrows(
            eval = eval,
            stored = stored,
            showBest = currentState.showBestArrow,
            showThreat = currentState.showThreatArrow,
            showMultiPv = currentState.showMultiPvArrows,
        )

        val legalForSelection = sandboxSelectedSquare?.let { sel ->
            activePos.generateLegalMoves().filter { it.from == sel }
        } ?: emptyList()

        val boardUi = BoardUiState(
            pieces = activePos.toPieceCodeList(),
            isFlipped = isFlipped,
            sideToMove = activePos.sideToMove,
            selectedSquare = sandboxSelectedSquare,
            legalTargets = legalForSelection.map { it.to }.toImmutableSet(),
            legalCaptureTargets = legalForSelection.filter { it.isCapture }.map { it.to }.toImmutableSet(),
            lastMoveFrom = lastMove?.from,
            lastMoveTo = lastMove?.to,
            checkSquare = if (activePos.isInCheck()) {
                activePos.kingSquareOf(activePos.sideToMove).takeIf { Square.isValid(it) }
            } else {
                null
            },
            arrows = arrows,
            badge = badge,
            promotion = sandboxPromotion,
            showCoordinates = true,
            interactionEnabled = true,
            lastMoveAnimation = if (animate && lastMove != null && animationToken > 0L) {
                MoveAnimationSpec(
                    fromSquare = lastMove.from,
                    toSquare = lastMove.to,
                    pieceCode = lastMove.piece.toPieceCode(),
                    token = animationToken,
                )
            } else {
                null
            },
        )

        val openingMatch = ecoOpeningDetector.detectLongestMatchBySan(
            mainline.take(currentPly).map { it.san },
        )
        val openingText = openingMatch?.entry?.localizedTitle(EcoLocale.RU)
            ?: gameEntity?.let { g ->
                if (!g.ecoCode.isNullOrBlank() && !g.openingName.isNullOrBlank()) {
                    "${g.ecoCode} ${g.openingName}"
                } else {
                    g.openingName
                }
            }
            ?: "Начальная позиция"

        val multiPvUi = if (isSandboxBranch) {
            sandboxMultiPv
        } else {
            val lines = eval?.pvLines.orEmpty().sortedBy { it.rank }.take(3)
            val bestCp = lines.firstOrNull()?.scoreWhite?.cp ?: 0
            lines.map { line ->
                ReviewMultiPvLineUi(
                    rank = line.rank,
                    scoreFormatted = line.scoreWhite.formatCompact(),
                    depth = line.depth,
                    preview = line.movesUci.take(5).joinToString(" "),
                    firstMoveUci = line.bestMoveUci,
                    cpDeltaFromBest = abs(bestCp - (line.scoreWhite.cp ?: bestCp)),
                )
            }.toImmutableList()
        }

        val seeValue = eval?.seeValue ?: stored?.seeValue
        val seeFormatted = if (seeValue != null && seeValue != 0) {
            String.format(Locale.US, "SEE %+.1f", seeValue / 100.0)
        } else {
            ""
        }

        val deltaWin = eval?.deltaWinPct ?: stored?.deltaWinPct
        val winLossFormatted = if (deltaWin != null && deltaWin >= 0.5) {
            String.format(Locale.US, "-%.1f%%", deltaWin)
        } else {
            ""
        }

        val motifs = eval?.motifs.orEmpty().mapIndexed { idx, motif ->
            SeeMotifChipUi(
                id = "${motif.name}_$idx",
                label = OfflineTemplateCoach.motifLabelRu(motif),
                isCritical = motif == TacticalMotif.MATE_THREAT ||
                    motif == TacticalMotif.HANGING_PIECE ||
                    motif == TacticalMotif.FORK,
            )
        }.toImmutableList()

        val moveLabel = when {
            isSandboxBranch -> "Ветка (${sandboxHistory.size})"
            currentPly == 0 -> "Начало"
            else -> {
                val moveNum = (currentPly + 1) / 2
                val dots = if (currentPly % 2 == 1) "." else "..."
                "$moveNum$dots ${activePlyItem?.san.orEmpty()}"
            }
        }

        val balance = activePos.materialBalance()
        val game = gameEntity
        val whiteBar = ReviewPlayerBarUi(
            name = game?.whiteName ?: "Белые",
            ratingLabel = game?.whiteElo?.toString().orEmpty(),
            isWhite = true,
            accuracyPercent = currentState.whiteReport.accuracyPercent,
            materialAdvantage = balance.coerceAtLeast(0),
        )
        val blackBar = ReviewPlayerBarUi(
            name = game?.blackName ?: "Чёрные",
            ratingLabel = game?.blackElo?.toString().orEmpty(),
            isWhite = false,
            accuracyPercent = currentState.blackReport.accuracyPercent,
            materialAdvantage = (-balance).coerceAtLeast(0),
        )

        val fallbackCoach = if (isSandboxBranch) {
            ReviewCoachUi(
                mood = CoachToneMood.THINKING,
                headline = "Режим песочницы",
                message = if (sandboxHistory.isEmpty()) {
                    "Сделайте любой ход на доске, чтобы проверить альтернативу."
                } else {
                    "Вариант: ${sandboxHistory.joinToString(" ") { it.san }}"
                },
            )
        } else {
            coachCacheByPly[currentPly] ?: ReviewCoachUi(
                mood = CoachToneMood.IDLE,
                message = if (currentPly == 0) {
                    "Выберите ход на графике или используйте кнопки навигации."
                } else {
                    classification?.labelRu ?: "Ход без оценки."
                },
            )
        }

        _uiState.update { state ->
            state.copy(
                board = boardUi,
                eval = ReviewEvalUi(
                    winProbWhite = winProb,
                    formattedScore = scoreWhite.formatCompact(),
                    isMate = scoreWhite.isMate(),
                    isWhiteAdvantage = isWhiteAdv,
                ),
                opponent = if (isFlipped) whiteBar else blackBar,
                player = if (isFlipped) blackBar else whiteBar,
                openingText = openingText,
                currentPly = currentPly,
                totalPlies = mainline.size,
                currentMoveLabel = moveLabel,
                currentMoveSan = activePlyItem?.san.orEmpty(),
                currentMoveClass = if (isSandboxBranch) null else classification,
                winLossFormatted = if (isSandboxBranch) "" else winLossFormatted,
                seeValueFormatted = if (isSandboxBranch) "" else seeFormatted,
                seeMotifs = if (isSandboxBranch) persistentListOf() else motifs,
                coach = fallbackCoach,
                multiPvLines = multiPvUi,
                evalGraph = buildEvalGraphSeries(),
                isSandboxBranch = isSandboxBranch,
                sandboxMovesSan = sandboxHistory.map { it.san }.toImmutableList(),
            )
        }
    }

    private fun buildArrows(
        eval: MoveEvaluation?,
        stored: MoveAnalysisEntity?,
        showBest: Boolean,
        showThreat: Boolean,
        showMultiPv: Boolean,
    ): ImmutableList<BoardArrow> {
        if (isSandboxBranch) {
            if (!showBest && !showMultiPv) return persistentListOf()
            return sandboxMultiPv.mapIndexedNotNull { idx, line ->
                val uci = line.firstMoveUci ?: return@mapIndexedNotNull null
                if (uci.length < 4) return@mapIndexedNotNull null
                val from = Square.indexFromName(uci.substring(0, 2))
                val to = Square.indexFromName(uci.substring(2, 4))
                if (from == Square.NONE || to == Square.NONE) return@mapIndexedNotNull null
                if (idx == 0 && showBest) {
                    BoardArrow(from, to, ArrowKind.BEST_MOVE)
                } else if (idx > 0 && showMultiPv) {
                    val weight = (1f - (line.cpDeltaFromBest / 220f)).coerceIn(0.25f, 0.85f)
                    BoardArrow(from, to, ArrowKind.PV_SECONDARY, weight = weight)
                } else {
                    null
                }
            }.toImmutableList()
        }

        val list = mutableListOf<BoardArrow>()

        if (showMultiPv && eval != null) {
            val bestCp = eval.pvLines.firstOrNull()?.scoreWhite?.cp ?: 0
            for (line in eval.pvLines.drop(1).take(2)) {
                val uci = line.bestMoveUci ?: continue
                parseUciSquares(uci)?.let { (from, to) ->
                    val delta = abs(bestCp - (line.scoreWhite.cp ?: bestCp))
                    val weight = (1f - (delta / 220f)).coerceIn(0.25f, 0.85f)
                    list.add(BoardArrow(from, to, ArrowKind.PV_SECONDARY, weight = weight))
                }
            }
        }

        if (showBest) {
            val bestUci = eval?.bestMoveUci ?: stored?.bestMoveUci
            if (bestUci != null) {
                parseUciSquares(bestUci)?.let { (from, to) ->
                    list.add(BoardArrow(from, to, ArrowKind.BEST_MOVE))
                }
            }
        }

        if (showThreat) {
            val threatUci = eval?.threat?.uci ?: stored?.threatUci
            if (threatUci != null) {
                parseUciSquares(threatUci)?.let { (from, to) ->
                    list.add(BoardArrow(from, to, ArrowKind.THREAT))
                }
            }
        }

        return list.toImmutableList()
    }

    private fun buildEvalGraphSeries(): ImmutableList<EvalGraphPoint> {
        val points = ArrayList<EvalGraphPoint>(mainline.size + 1)
        points.add(EvalGraphPoint(plyIndex = 0, winProbWhite = 0.5f, classification = null))
        for (item in mainline) {
            val eval = evaluationsByPly[item.ply]
            val stored = storedAnalysisByPly[item.ply]
            val scoreWhite = when {
                eval != null -> eval.scoreAfterWhite
                stored != null -> stored.toScoreValue()
                else -> ScoreValue.fromCp(0)
            }
            val cls = eval?.classification ?: stored?.classification
            points.add(
                EvalGraphPoint(
                    plyIndex = item.ply,
                    winProbWhite = WinProbabilityCalculator.evalBarFractionWhite(scoreWhite),
                    classification = cls,
                ),
            )
        }
        return points.toImmutableList()
    }

    private fun activePosition(): Position = when {
        isSandboxBranch && sandboxHistory.isNotEmpty() -> sandboxHistory.last().position
        currentPly <= 0 -> startPosition
        else -> mainline.getOrNull(currentPly - 1)?.position ?: startPosition
    }

    private fun playNavigationSound(item: MainlinePly?) {
        val move = item?.move ?: return
        audioEngine.playMove(
            MoveSoundFlags(
                isCapture = move.isCapture,
                isCastle = move.isCastle,
                isPromotion = move.isPromotion,
                isCheck = item.position.isInCheck(),
            ),
        )
    }

    private fun parseUciSquares(uci: String): Pair<Int, Int>? {
        if (uci.length < 4 || uci == "0000") return null
        val from = Square.indexFromName(uci.substring(0, 2))
        val to = Square.indexFromName(uci.substring(2, 4))
        return if (from != Square.NONE && to != Square.NONE && from != to) Pair(from, to) else null
    }
}

private fun MoveAnalysisEntity.toScoreValue(): ScoreValue = when (scoreType) {
    ScoreType.CP -> ScoreValue.fromCp(scoreValue)
    ScoreType.MATE -> ScoreValue.fromMate(scoreValue)
    ScoreType.TABLEBASE -> ScoreValue.fromCp(scoreValue)
}

private fun ru.chezok.catchess.core.analysis.EngineEvaluationSnapshot.linesByRank(rank: Int) =
    lines.firstOrNull { it.rank == rank }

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
