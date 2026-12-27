package ru.chezok.catchess.core.engine

import android.content.ComponentCallbacks2
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe UCI finite state machine implementing [ChessEngine].
 *
 * Guarantees:
 * - Monotonic searchGenerationId across restarts to reject stale info/bestmove frames.
 * - Automatic ARM64 fallback chain (I8MM -> DOTPROD -> BASE) on exit codes 132/134/139.
 * - Strict stop -> bestmove watchdog (soft 1500 ms, hard 3000 ms).
 * - Never emits removed/unsupported Stockfish options UCI_AnalyseMode or UCI_ShowRefutations.
 */
class StockfishEngine(
    private val transportFactory: UciTransportFactory,
    private val cpuCapabilitiesProvider: () -> CpuCapabilities,
    private val nnuePathsProvider: (suspend () -> Result<NnueAssetPaths>)? = null,
    private val onVariantBlacklisted: ((CpuVariant) -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val launchTimeoutMs: Long = DEFAULT_LAUNCH_TIMEOUT_MS,
    private val handshakeTimeoutMs: Long = DEFAULT_HANDSHAKE_TIMEOUT_MS,
    private val readyTimeoutMs: Long = DEFAULT_READY_TIMEOUT_MS,
    private val stopSoftWarnMs: Long = DEFAULT_STOP_SOFT_WARN_MS,
    private val stopHardTimeoutMs: Long = DEFAULT_STOP_HARD_TIMEOUT_MS,
    private val backgroundIdleShutdownMs: Long = DEFAULT_BACKGROUND_IDLE_MS,
    private val maxRecoveryAttempts: Int = DEFAULT_MAX_RECOVERY_ATTEMPTS,
) : ChessEngine {

    private val engineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val fsmMutex = Mutex()
    private val searchGenerationCounter = AtomicLong(0L)

    private val _state = MutableStateFlow(EngineState.IDLE)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _status = MutableStateFlow(EngineStatus(EngineState.IDLE))
    override val status: StateFlow<EngineStatus> = _status.asStateFlow()

    private val _capabilities = MutableStateFlow<EngineCapabilities?>(null)
    override val capabilities: StateFlow<EngineCapabilities?> = _capabilities.asStateFlow()

    private val _infoFlow = MutableSharedFlow<EngineInfo>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val infoFlow: SharedFlow<EngineInfo> = _infoFlow.asSharedFlow()

    private val _bestMoveFlow = MutableSharedFlow<BestMoveResult>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    override val bestMoveFlow: SharedFlow<BestMoveResult> = _bestMoveFlow.asSharedFlow()

    private val _logFlow = MutableSharedFlow<EngineLogEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val logFlow: SharedFlow<EngineLogEvent> = _logFlow.asSharedFlow()

    private val sessionBlacklistedVariants = ConcurrentHashMap.newKeySet<CpuVariant>()
    private val appliedOptions = ConcurrentHashMap<String, String>()

    @Volatile
    private var transport: UciTransport? = null
    private var stdoutCollectorJob: Job? = null
    private var stderrCollectorJob: Job? = null
    private var backgroundIdleJob: Job? = null

    @Volatile
    private var activeGenerationId: Long = 0L

    @Volatile
    private var currentEngineName: String = "Stockfish"

    @Volatile
    private var currentEngineAuthor: String = ""

    private val collectedOptions = ConcurrentHashMap<String, UciOptionSpec>()

    @Volatile
    private var uciOkDeferred: CompletableDeferred<Unit>? = null

    @Volatile
    private var readyOkDeferred: CompletableDeferred<Unit>? = null

    @Volatile
    private var bestMoveDeferred: CompletableDeferred<BestMoveResult>? = null

    @Volatile
    private var currentBestMoveGeneration: Long = 0L

    override suspend fun start(initialOptions: Map<String, String>): Result<EngineCapabilities> =
        fsmMutex.withLock {
            cancelBackgroundIdleTimer()
            if (_state.value == EngineState.READY && _capabilities.value != null) {
                if (initialOptions.isNotEmpty()) {
                    applyOptionsLocked(initialOptions).getOrElse { return@withLock Result.failure(it) }
                }
                return@withLock Result.success(_capabilities.value!!)
            }
            startWithFallbackLocked(initialOptions)
        }

    override suspend fun applyOptions(options: Map<String, String>): Result<Unit> = fsmMutex.withLock {
        if (_state.value == EngineState.TERMINATED || _state.value == EngineState.IDLE) {
            return@withLock Result.failure(IllegalStateException("Engine is not started (${_state.value})"))
        }
        ensureReadyForCommandLocked()
        applyOptionsLocked(options)
    }

    override suspend fun pressButton(optionName: String): Result<Unit> = fsmMutex.withLock {
        if (optionName in FORBIDDEN_OPTIONS) {
            emitLog(EngineLogEvent.Source.INTERNAL, "Blocked unsupported option button: $optionName")
            return@withLock Result.success(Unit)
        }
        val caps = _capabilities.value
            ?: return@withLock Result.failure(IllegalStateException("Engine capabilities unavailable"))
        if (!caps.hasOption(optionName)) {
            return@withLock Result.failure(IllegalArgumentException("Option not supported: $optionName"))
        }
        ensureReadyForCommandLocked()
        val tr = transport ?: return@withLock Result.failure(IOException("Transport closed"))
        tr.send("setoption name $optionName").getOrElse { return@withLock Result.failure(it) }
        awaitIsReadyLocked(tr)
    }

    override suspend fun newGame(): Result<Unit> = fsmMutex.withLock {
        ensureReadyForCommandLocked()
        val tr = transport ?: return@withLock Result.failure(IOException("Transport closed"))
        tr.send("ucinewgame").getOrElse { return@withLock Result.failure(it) }
        awaitIsReadyLocked(tr)
    }

    override suspend fun startSearch(position: EnginePosition, params: GoParams): Result<Long> =
        fsmMutex.withLock {
            cancelBackgroundIdleTimer()
            if (_state.value == EngineState.IDLE || _state.value == EngineState.TERMINATED) {
                startWithFallbackLocked(appliedOptions.toMap()).getOrElse {
                    return@withLock Result.failure(it)
                }
            } else {
                ensureReadyForCommandLocked()
            }

            val tr = transport ?: return@withLock Result.failure(IOException("Transport closed"))
            val genId = searchGenerationCounter.incrementAndGet()
            activeGenerationId = genId
            currentBestMoveGeneration = genId
            bestMoveDeferred = CompletableDeferred()

            tr.send(position.toUciCommand()).getOrElse { return@withLock Result.failure(it) }
            tr.send(params.toUciCommand()).getOrElse { return@withLock Result.failure(it) }

            val nextState = if (params.ponder) EngineState.PONDERING else EngineState.SEARCHING
            updateState(
                state = nextState,
                variant = tr.activeVariant,
                engineName = currentEngineName,
                generationId = genId,
            )
            Result.success(genId)
        }

    override suspend fun ponderHit(): Result<Unit> = fsmMutex.withLock {
        if (_state.value != EngineState.PONDERING) {
            return@withLock Result.failure(
                IllegalStateException("ponderHit requires PONDERING state, actual=${_state.value}")
            )
        }
        val tr = transport ?: return@withLock Result.failure(IOException("Transport closed"))
        tr.send("ponderhit").getOrElse { return@withLock Result.failure(it) }
        updateState(
            state = EngineState.SEARCHING,
            variant = tr.activeVariant,
            engineName = currentEngineName,
            generationId = activeGenerationId,
        )
        Result.success(Unit)
    }

    override suspend fun stop(): BestMoveResult? = fsmMutex.withLock {
        stopLocked()
    }

    override suspend fun analyzeOnce(
        position: EnginePosition,
        params: GoParams,
    ): Result<AnalysisSnapshot> {
        val safeParams = if (params.infinite) {
            params.copy(infinite = false, depth = params.depth ?: 16)
        } else {
            params
        }
        val lines = ConcurrentHashMap<Int, EngineInfo>()
        var genId = -1L
        val collectorJob = engineScope.launch {
            infoFlow.collect { info ->
                if (genId > 0L && info.generationId == genId && !info.isProgressOnly) {
                    lines[info.multiPv] = info
                }
            }
        }

        val deferredResult = CompletableDeferred<BestMoveResult>()
        val bestMoveJob = engineScope.launch {
            bestMoveFlow.collect { bm ->
                if (genId > 0L && bm.generationId == genId) {
                    deferredResult.complete(bm)
                }
            }
        }

        return try {
            val startedId = startSearch(position, safeParams).getOrElse {
                return Result.failure(it)
            }
            genId = startedId

            // Re-check against the tracked deferred in case bestmove arrived before collector resumed.
            val currentDeferred = bestMoveDeferred
            val maxWaitMs = (safeParams.moveTimeMs ?: 30_000L) + stopHardTimeoutMs + 10_000L
            val bm = withTimeoutOrNull(maxWaitMs) {
                if (currentDeferred != null && currentBestMoveGeneration == startedId) {
                    currentDeferred.await()
                } else {
                    deferredResult.await()
                }
            } ?: run {
                stop()
                    ?: return Result.failure(IOException("analyzeOnce timed out without bestmove"))
            }

            Result.success(
                AnalysisSnapshot(
                    generationId = startedId,
                    bestMove = bm,
                    linesByMultiPv = lines.toSortedMap(),
                )
            )
        } finally {
            collectorJob.cancel()
            bestMoveJob.cancel()
        }
    }

    override suspend fun onAppBackground() {
        val currentState = _state.value
        if (currentState == EngineState.SEARCHING || currentState == EngineState.PONDERING) {
            stop()
        }
        fsmMutex.withLock {
            cancelBackgroundIdleTimer()
            if (_state.value == EngineState.READY && backgroundIdleShutdownMs > 0L) {
                backgroundIdleJob = engineScope.launch {
                    delay(backgroundIdleShutdownMs)
                    fsmMutex.withLock {
                        if (_state.value == EngineState.READY) {
                            emitLog(EngineLogEvent.Source.INTERNAL, "Background idle timeout reached; shutting down")
                            shutdownLocked()
                        }
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun onTrimMemory(level: Int) {
        val pressure = when {
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> MemoryPressureLevel.CRITICAL
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_MODERATE ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> MemoryPressureLevel.MODERATE
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> MemoryPressureLevel.UI_HIDDEN
            else -> return
        }
        onMemoryPressure(pressure)
    }

    override suspend fun onMemoryPressure(level: MemoryPressureLevel) {
        when (level) {
            MemoryPressureLevel.UI_HIDDEN -> {
                if (_state.value == EngineState.SEARCHING || _state.value == EngineState.PONDERING) {
                    stop()
                }
            }
            MemoryPressureLevel.MODERATE -> {
                fsmMutex.withLock {
                    if (_state.value == EngineState.SEARCHING || _state.value == EngineState.PONDERING) {
                        stopLocked()
                    }
                    if (_state.value == EngineState.READY) {
                        val currentHash = appliedOptions["Hash"]?.toIntOrNull() ?: 64
                        if (currentHash > 32) {
                            emitLog(EngineLogEvent.Source.INTERNAL, "Memory pressure MODERATE: shrinking Hash to 16 MB")
                            applyOptionsLocked(mapOf("Hash" to "16"))
                        }
                    }
                }
            }
            MemoryPressureLevel.CRITICAL -> {
                fsmMutex.withLock {
                    emitLog(EngineLogEvent.Source.INTERNAL, "Memory pressure CRITICAL: immediate shutdown")
                    shutdownLocked()
                }
            }
        }
    }

    override suspend fun shutdown() {
        fsmMutex.withLock {
            cancelBackgroundIdleTimer()
            shutdownLocked()
        }
    }

    override fun close() {
        runBlocking {
            withTimeoutOrNull(1_500L) {
                shutdown()
            }
        }
        engineScope.cancel()
    }

    private suspend fun startWithFallbackLocked(initialOptions: Map<String, String>): Result<EngineCapabilities> {
        val baseCpu = cpuCapabilitiesProvider()
        val candidates = baseCpu.supportedVariants
            .filter { it !in sessionBlacklistedVariants }
            .ifEmpty { listOf(CpuVariant.BASE) }

        var lastError: Throwable? = null
        var attempt = 0

        for (variant in candidates) {
            attempt++
            if (attempt > 1) {
                val backoff = RECOVERY_BACKOFF_MS.getOrElse(attempt - 2) { RECOVERY_BACKOFF_MS.last() }
                updateState(
                    state = EngineState.RECOVERING,
                    variant = variant,
                    errorCode = EngineErrorCode.ILLEGAL_INSTRUCTION_SIGILL,
                    recoveryAttempt = attempt,
                )
                delay(backoff)
            }

            val result = launchAndHandshakeLocked(variant, baseCpu, initialOptions)
            if (result.isSuccess) {
                return result
            }

            val err = result.exceptionOrNull()
            lastError = err
            val exitCode = transport?.lastExitCodeOrNull()
            closeTransportLocked()

            if (exitCode in ProcessUciTransport.CRASH_EXIT_CODES) {
                emitLog(
                    EngineLogEvent.Source.INTERNAL,
                    "Variant ${variant.name} crashed during startup (exit=$exitCode); blacklisting and falling back"
                )
                sessionBlacklistedVariants.add(variant)
                onVariantBlacklisted?.invoke(variant)
            } else if (attempt >= maxRecoveryAttempts) {
                break
            }
        }

        val finalError = lastError ?: IOException("Failed to start any Stockfish ARM64 variant")
        updateState(
            state = EngineState.ERROR,
            errorCode = EngineErrorCode.PROCESS_CRASHED,
            errorMessage = finalError.message,
            recoverable = false,
        )
        return Result.failure(finalError)
    }

    private suspend fun launchAndHandshakeLocked(
        variant: CpuVariant,
        cpu: CpuCapabilities,
        initialOptions: Map<String, String>,
    ): Result<EngineCapabilities> {
        updateState(EngineState.STARTING, variant = variant)
        collectedOptions.clear()
        currentEngineName = "Stockfish"
        currentEngineAuthor = ""

        val tr = transportFactory.create()
        transport = tr

        val opened = withTimeoutOrNull(launchTimeoutMs) {
            tr.open(variant)
        } ?: return Result.failure(IOException("Engine launch timeout (${launchTimeoutMs} ms) for ${variant.name}"))

        opened.getOrElse { return Result.failure(it) }

        startStreamCollectorsLocked(tr)
        updateState(EngineState.HANDSHAKING, variant = variant)

        val uciDeferred = CompletableDeferred<Unit>()
        uciOkDeferred = uciDeferred
        tr.send("uci").getOrElse { return Result.failure(it) }

        val uciOk = withTimeoutOrNull(handshakeTimeoutMs) {
            uciDeferred.await()
            true
        } ?: false

        if (!uciOk) {
            val exitCode = tr.lastExitCodeOrNull() ?: tr.awaitExitCode(200L)
            return Result.failure(
                IOException("Handshake timeout or crash waiting for uciok (variant=${variant.name}, exit=$exitCode)")
            )
        }

        val caps = EngineCapabilities(
            engineName = currentEngineName,
            engineAuthor = currentEngineAuthor,
            activeVariant = variant,
            cpu = cpu,
            options = collectedOptions.toMap(),
        )
        _capabilities.value = caps

        // Mandatory startup option ordering (ADR-001).
        val startupOptions = linkedMapOf<String, String>()
        val nnuePaths = nnuePathsProvider?.invoke()?.getOrNull()
        nnuePaths?.bigNetPath?.let { path ->
            if (caps.hasOption("EvalFile")) {
                startupOptions["EvalFile"] = path
            }
        }
        nnuePaths?.smallNetPath?.let { path ->
            if (caps.hasOption("EvalFileSmall")) {
                startupOptions["EvalFileSmall"] = path
            }
        }
        if (caps.hasOption("NumaPolicy")) {
            startupOptions["NumaPolicy"] = "none"
        }
        if (caps.hasOption("UCI_ShowWDL")) {
            startupOptions["UCI_ShowWDL"] = "true"
        }

        for ((k, v) in initialOptions) {
            startupOptions[k] = v
        }

        for ((name, value) in startupOptions) {
            sendOptionIfAllowedLocked(tr, caps, name, value)
        }

        awaitIsReadyLocked(tr).getOrElse { return Result.failure(it) }

        updateState(
            state = EngineState.READY,
            variant = variant,
            engineName = currentEngineName,
        )
        return Result.success(caps)
    }

    private suspend fun applyOptionsLocked(options: Map<String, String>): Result<Unit> {
        val tr = transport ?: return Result.failure(IOException("Transport closed"))
        val caps = _capabilities.value ?: return Result.failure(IllegalStateException("Capabilities not initialized"))

        var sentAny = false
        for ((name, value) in options) {
            if (sendOptionIfAllowedLocked(tr, caps, name, value)) {
                sentAny = true
            }
        }
        return if (sentAny) awaitIsReadyLocked(tr) else Result.success(Unit)
    }

    private suspend fun sendOptionIfAllowedLocked(
        tr: UciTransport,
        caps: EngineCapabilities,
        name: String,
        value: String,
    ): Boolean {
        if (name in FORBIDDEN_OPTIONS) {
            emitLog(EngineLogEvent.Source.INTERNAL, "Skipped forbidden Stockfish option: $name")
            return false
        }
        val spec = caps.options[name]
        if (spec == null) {
            emitLog(EngineLogEvent.Source.INTERNAL, "Skipped undeclared option: $name")
            return false
        }
        if (spec is UciOptionSpec.Button) {
            tr.send("setoption name $name")
            return true
        }
        val cmd = "setoption name $name value $value"
        val res = tr.send(cmd)
        if (res.isSuccess) {
            appliedOptions[name] = value
            return true
        }
        return false
    }

    private suspend fun awaitIsReadyLocked(tr: UciTransport): Result<Unit> {
        val deferred = CompletableDeferred<Unit>()
        readyOkDeferred = deferred
        tr.send("isready").getOrElse { return Result.failure(it) }
        val ok = withTimeoutOrNull(readyTimeoutMs) {
            deferred.await()
            true
        } ?: false
        return if (ok) {
            Result.success(Unit)
        } else {
            Result.failure(IOException("Timed out waiting for readyok (${readyTimeoutMs} ms)"))
        }
    }

    private suspend fun ensureReadyForCommandLocked() {
        when (_state.value) {
            EngineState.SEARCHING, EngineState.PONDERING, EngineState.STOPPING -> stopLocked()
            EngineState.IDLE, EngineState.ERROR, EngineState.TERMINATED -> {
                startWithFallbackLocked(appliedOptions.toMap())
            }
            else -> Unit
        }
    }

    private suspend fun stopLocked(): BestMoveResult? {
        val currentState = _state.value
        if (currentState != EngineState.SEARCHING &&
            currentState != EngineState.PONDERING &&
            currentState != EngineState.STOPPING
        ) {
            return null
        }

        val tr = transport ?: return null
        val genId = activeGenerationId
        val deferred = bestMoveDeferred ?: CompletableDeferred<BestMoveResult>().also {
            bestMoveDeferred = it
        }

        updateState(
            state = EngineState.STOPPING,
            variant = tr.activeVariant,
            engineName = currentEngineName,
            generationId = genId,
        )

        tr.send("stop")

        // Watchdog: soft warning at 1500 ms, hard kill & recovery at 3000 ms.
        val softResult = withTimeoutOrNull(stopSoftWarnMs) {
            deferred.await()
        }
        if (softResult != null) {
            if (_state.value == EngineState.STOPPING) {
                updateState(EngineState.READY, variant = tr.activeVariant, engineName = currentEngineName)
            }
            return softResult
        }

        emitLog(
            EngineLogEvent.Source.INTERNAL,
            "Stop watchdog soft warning (${stopSoftWarnMs} ms) waiting for bestmove (gen=$genId)"
        )

        val remainingMs = (stopHardTimeoutMs - stopSoftWarnMs).coerceAtLeast(100L)
        val hardResult = withTimeoutOrNull(remainingMs) {
            deferred.await()
        }
        if (hardResult != null) {
            if (_state.value == EngineState.STOPPING) {
                updateState(EngineState.READY, variant = tr.activeVariant, engineName = currentEngineName)
            }
            return hardResult
        }

        emitLog(
            EngineLogEvent.Source.INTERNAL,
            "Stop watchdog hard timeout (${stopHardTimeoutMs} ms); forcing recovery (gen=$genId)"
        )
        closeTransportLocked()
        updateState(
            state = EngineState.RECOVERING,
            errorCode = EngineErrorCode.STOP_TIMEOUT,
            errorMessage = "Engine did not respond to stop within ${stopHardTimeoutMs} ms",
            recoveryAttempt = 1,
        )
        startWithFallbackLocked(appliedOptions.toMap())
        return null
    }

    private fun startStreamCollectorsLocked(tr: UciTransport) {
        stdoutCollectorJob?.cancel()
        stderrCollectorJob?.cancel()

        stdoutCollectorJob = engineScope.launch {
            tr.lines.collect { rawLine ->
                handleUciLine(rawLine)
            }
        }
        stderrCollectorJob = engineScope.launch {
            tr.stderrLines.collect { errLine ->
                emitLog(EngineLogEvent.Source.STDERR, errLine)
            }
        }
    }

    private fun handleUciLine(rawLine: String) {
        val genId = activeGenerationId
        when (val parsed = UciParser.parseLine(rawLine, genId)) {
            is UciParser.ParsedLine.IdName -> currentEngineName = parsed.value
            is UciParser.ParsedLine.IdAuthor -> currentEngineAuthor = parsed.value
            is UciParser.ParsedLine.Option -> collectedOptions[parsed.spec.name] = parsed.spec
            UciParser.ParsedLine.UciOk -> uciOkDeferred?.complete(Unit)
            UciParser.ParsedLine.ReadyOk -> readyOkDeferred?.complete(Unit)
            is UciParser.ParsedLine.InfoString -> {
                emitLog(EngineLogEvent.Source.UCI_INFO_STRING, parsed.text)
            }
            is UciParser.ParsedLine.Info -> {
                _infoFlow.tryEmit(parsed.info)
            }
            is UciParser.ParsedLine.BestMove -> {
                val result = parsed.result.copy(generationId = currentBestMoveGeneration)
                bestMoveDeferred?.complete(result)
                _bestMoveFlow.tryEmit(result)
                val current = _state.value
                if (current == EngineState.SEARCHING ||
                    current == EngineState.PONDERING ||
                    current == EngineState.STOPPING
                ) {
                    updateState(
                        state = EngineState.READY,
                        variant = transport?.activeVariant,
                        engineName = currentEngineName,
                    )
                }
            }
            is UciParser.ParsedLine.Unknown -> {
                if (rawLine.isNotBlank()) {
                    emitLog(EngineLogEvent.Source.INTERNAL, "Unhandled UCI line: ${rawLine.take(160)}")
                }
            }
        }
    }

    private suspend fun shutdownLocked() {
        closeTransportLocked()
        updateState(EngineState.TERMINATED)
    }

    private suspend fun closeTransportLocked() {
        stdoutCollectorJob?.cancel()
        stderrCollectorJob?.cancel()
        stdoutCollectorJob = null
        stderrCollectorJob = null
        uciOkDeferred?.cancel()
        readyOkDeferred?.cancel()
        bestMoveDeferred?.cancel()
        uciOkDeferred = null
        readyOkDeferred = null
        bestMoveDeferred = null

        val tr = transport
        transport = null
        if (tr != null) {
            tr.close(graceMs = QUIT_GRACE_MS)
        }
    }

    private fun cancelBackgroundIdleTimer() {
        backgroundIdleJob?.cancel()
        backgroundIdleJob = null
    }

    private fun updateState(
        state: EngineState,
        variant: CpuVariant? = _status.value.activeVariant,
        engineName: String? = _status.value.engineName,
        generationId: Long? = null,
        errorCode: EngineErrorCode? = null,
        errorMessage: String? = null,
        exitCode: Int? = null,
        recoveryAttempt: Int = 0,
        recoverable: Boolean = true,
    ) {
        _state.value = state
        _status.value = EngineStatus(
            state = state,
            activeVariant = variant,
            engineName = engineName,
            generationId = generationId,
            errorCode = errorCode,
            errorMessage = errorMessage,
            exitCode = exitCode,
            recoveryAttempt = recoveryAttempt,
            recoverable = recoverable,
        )
    }

    private fun emitLog(source: EngineLogEvent.Source, message: String) {
        _logFlow.tryEmit(EngineLogEvent(source = source, line = message))
    }

    companion object {
        /**
         * Explicitly prohibited options absent in modern Stockfish (17 / 17.1 / 18).
         */
        val FORBIDDEN_OPTIONS: Set<String> = setOf(
            "UCI_AnalyseMode",
            "UCI_ShowRefutations",
        )

        const val DEFAULT_LAUNCH_TIMEOUT_MS = 2_000L
        const val DEFAULT_HANDSHAKE_TIMEOUT_MS = 8_000L
        const val DEFAULT_READY_TIMEOUT_MS = 12_000L
        const val DEFAULT_STOP_SOFT_WARN_MS = 1_500L
        const val DEFAULT_STOP_HARD_TIMEOUT_MS = 3_000L
        const val DEFAULT_BACKGROUND_IDLE_MS = 60_000L
        const val QUIT_GRACE_MS = 500L
        const val DEFAULT_MAX_RECOVERY_ATTEMPTS = 3

        private val RECOVERY_BACKOFF_MS = longArrayOf(150L, 400L, 1_000L)
    }
}
