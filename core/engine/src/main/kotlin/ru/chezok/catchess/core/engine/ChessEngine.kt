package ru.chezok.catchess.core.engine

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Thread-safe contract for controlling the Stockfish chess engine.
 * All operations are serialized by the internal UCI finite state machine.
 */
interface ChessEngine : AutoCloseable {
    val state: StateFlow<EngineState>
    val status: StateFlow<EngineStatus>
    val capabilities: StateFlow<EngineCapabilities?>
    val infoFlow: SharedFlow<EngineInfo>
    val bestMoveFlow: SharedFlow<BestMoveResult>
    val logFlow: SharedFlow<EngineLogEvent>

    suspend fun start(initialOptions: Map<String, String> = emptyMap()): Result<EngineCapabilities>

    suspend fun applyOptions(options: Map<String, String>): Result<Unit>

    suspend fun pressButton(optionName: String): Result<Unit>

    suspend fun newGame(): Result<Unit>

    suspend fun startSearch(position: EnginePosition, params: GoParams): Result<Long>

    suspend fun ponderHit(): Result<Unit>

    suspend fun stop(): BestMoveResult?

    suspend fun analyzeOnce(position: EnginePosition, params: GoParams): Result<AnalysisSnapshot>

    suspend fun onAppBackground()

    suspend fun onTrimMemory(level: Int)

    suspend fun onMemoryPressure(level: MemoryPressureLevel)

    suspend fun shutdown()

    override fun close()
}
