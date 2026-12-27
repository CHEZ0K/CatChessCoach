package ru.chezok.catchess.core.engine

/**
 * Finite state machine states for the UCI engine lifecycle.
 */
enum class EngineState {
    IDLE,
    STARTING,
    HANDSHAKING,
    READY,
    SEARCHING,
    STOPPING,
    PONDERING,
    ERROR,
    RECOVERING,
    TERMINATED,
}

/**
 * Detailed snapshot of the current engine state along with optional metadata.
 */
data class EngineStatus(
    val state: EngineState,
    val activeVariant: CpuVariant? = null,
    val engineName: String? = null,
    val generationId: Long? = null,
    val errorCode: EngineErrorCode? = null,
    val errorMessage: String? = null,
    val exitCode: Int? = null,
    val recoveryAttempt: Int = 0,
    val recoverable: Boolean = true,
)

enum class EngineErrorCode {
    BINARY_NOT_FOUND,
    NNUE_MISSING_OR_CORRUPT,
    ILLEGAL_INSTRUCTION_SIGILL,
    PROCESS_CRASHED,
    HANDSHAKE_TIMEOUT,
    READY_TIMEOUT,
    STOP_TIMEOUT,
    SEARCH_STALL,
    PIPE_BROKEN,
    OUT_OF_MEMORY,
}

enum class MemoryPressureLevel {
    UI_HIDDEN,
    MODERATE,
    CRITICAL,
}

/**
 * ARM64 SIMD variants for Stockfish executables packaged in nativeLibraryDir.
 * CI builds libstockfish_base.so and libstockfish_dotprod.so; libstockfish_i8mm.so is optional.
 */
enum class CpuVariant(val binaryName: String, val priority: Int) {
    I8MM("libstockfish_i8mm.so", 2),
    DOTPROD("libstockfish_dotprod.so", 1),
    BASE("libstockfish_base.so", 0);

    companion object {
        val FALLBACK_ORDER: List<CpuVariant> = listOf(I8MM, DOTPROD, BASE)
    }
}

enum class CpuDetectionSource {
    GETAUXVAL_JNI,
    PROC_CPUINFO,
    SAFE_FALLBACK,
}

data class CpuCapabilities(
    val hasDotProd: Boolean,
    val hasI8mm: Boolean,
    val supportedVariants: List<CpuVariant>,
    val preferredVariant: CpuVariant,
    val detectionSource: CpuDetectionSource,
    val cpuCoreCount: Int,
    val totalRamMb: Long,
)

sealed interface UciOptionSpec {
    val name: String

    data class Check(
        override val name: String,
        val default: Boolean,
    ) : UciOptionSpec

    data class Spin(
        override val name: String,
        val default: Int,
        val min: Int,
        val max: Int,
    ) : UciOptionSpec

    data class Combo(
        override val name: String,
        val default: String,
        val variants: List<String>,
    ) : UciOptionSpec

    data class Button(
        override val name: String,
    ) : UciOptionSpec

    data class StringOpt(
        override val name: String,
        val default: String,
    ) : UciOptionSpec
}

enum class ScoreBound {
    EXACT,
    LOWER,
    UPPER,
}

/**
 * Engine evaluation strictly in UCI SIDE_TO_MOVE perspective.
 * Conversion to White-relative perspective belongs exclusively in :core:analytics / :core:analysis.
 */
sealed interface UciScore {
    val bound: ScoreBound

    data class Cp(
        val value: Int,
        override val bound: ScoreBound = ScoreBound.EXACT,
    ) : UciScore

    data class Mate(
        val moves: Int,
        override val bound: ScoreBound = ScoreBound.EXACT,
    ) : UciScore

    data class Tablebase(
        val isWin: Boolean,
        val rawCp: Int,
        override val bound: ScoreBound = ScoreBound.EXACT,
    ) : UciScore
}

/**
 * Win / Draw / Loss probabilities in permille (0..1000) from SIDE_TO_MOVE perspective.
 */
data class WdlStats(
    val winPermille: Int,
    val drawPermille: Int,
    val lossPermille: Int,
) {
    val totalPermille: Int get() = winPermille + drawPermille + lossPermille
}

data class EngineInfo(
    val generationId: Long,
    val depth: Int? = null,
    val selDepth: Int? = null,
    val multiPv: Int = 1,
    val score: UciScore? = null,
    val wdl: WdlStats? = null,
    val nodes: Long? = null,
    val nps: Long? = null,
    val hashFullPermille: Int? = null,
    val tbHits: Long? = null,
    val timeMs: Long? = null,
    val currMove: String? = null,
    val currMoveNumber: Int? = null,
    val pv: List<String> = emptyList(),
    val infoString: String? = null,
    val isProgressOnly: Boolean = false,
)

data class BestMoveResult(
    val generationId: Long,
    val bestMove: String?,
    val ponderMove: String?,
    val isNone: Boolean,
)

data class AnalysisSnapshot(
    val generationId: Long,
    val bestMove: BestMoveResult,
    val linesByMultiPv: Map<Int, EngineInfo>,
)

data class EnginePosition(
    val fen: String? = null,
    val moves: List<String> = emptyList(),
) {
    fun toUciCommand(): String {
        val base = if (fen.isNullOrBlank()) {
            "position startpos"
        } else {
            "position fen ${fen.trim()}"
        }
        return if (moves.isEmpty()) base else "$base moves ${moves.joinToString(" ")}"
    }
}

data class GoParams(
    val wtimeMs: Long? = null,
    val btimeMs: Long? = null,
    val wincMs: Long? = null,
    val bincMs: Long? = null,
    val movesToGo: Int? = null,
    val depth: Int? = null,
    val nodes: Long? = null,
    val mate: Int? = null,
    val moveTimeMs: Long? = null,
    val infinite: Boolean = false,
    val ponder: Boolean = false,
    val searchMoves: List<String> = emptyList(),
) {
    init {
        require(depth == null || depth in 1..245) { "depth must be in 1..245" }
        require(nodes == null || nodes >= 1L) { "nodes must be >= 1" }
        require(mate == null || mate >= 1) { "mate must be >= 1" }
        require(moveTimeMs == null || moveTimeMs >= 1L) { "moveTimeMs must be >= 1" }
        require(wtimeMs == null || wtimeMs >= 0L) { "wtimeMs must be >= 0" }
        require(btimeMs == null || btimeMs >= 0L) { "btimeMs must be >= 0" }
        require(wincMs == null || wincMs >= 0L) { "wincMs must be >= 0" }
        require(bincMs == null || bincMs >= 0L) { "bincMs must be >= 0" }
        require(movesToGo == null || movesToGo >= 1) { "movesToGo must be >= 1" }
        require(!(infinite && (moveTimeMs != null || wtimeMs != null || btimeMs != null))) {
            "infinite cannot be combined with time controls"
        }
    }

    fun toUciCommand(): String = buildString {
        append("go")
        if (ponder) append(" ponder")
        wtimeMs?.let { append(" wtime ").append(it) }
        btimeMs?.let { append(" btime ").append(it) }
        wincMs?.let { append(" winc ").append(it) }
        bincMs?.let { append(" binc ").append(it) }
        movesToGo?.let { append(" movestogo ").append(it) }
        depth?.let { append(" depth ").append(it) }
        nodes?.let { append(" nodes ").append(it) }
        mate?.let { append(" mate ").append(it) }
        moveTimeMs?.let { append(" movetime ").append(it) }
        val hasStopCriterion =
            wtimeMs != null || btimeMs != null || depth != null ||
                nodes != null || mate != null || moveTimeMs != null
        if (infinite || !hasStopCriterion) {
            append(" infinite")
        }
        if (searchMoves.isNotEmpty()) {
            append(" searchmoves ")
            append(searchMoves.joinToString(" "))
        }
    }
}

data class EngineCapabilities(
    val engineName: String,
    val engineAuthor: String,
    val activeVariant: CpuVariant,
    val cpu: CpuCapabilities,
    val options: Map<String, UciOptionSpec>,
) {
    fun hasOption(name: String): Boolean = options.containsKey(name)

    fun spinOption(name: String): UciOptionSpec.Spin? = options[name] as? UciOptionSpec.Spin

    val maxThreads: Int get() = spinOption("Threads")?.max ?: cpu.cpuCoreCount.coerceAtLeast(1)

    val maxHashMb: Long get() = spinOption("Hash")?.max?.toLong() ?: 33_554_432L

    val minSyzygyProbeDepth: Int get() = spinOption("SyzygyProbeDepth")?.min ?: 1
}

data class EngineLogEvent(
    val source: Source,
    val line: String,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    enum class Source {
        UCI_INFO_STRING,
        STDERR,
        INTERNAL,
    }
}
