package ru.chezok.catchess.core.engine

import kotlinx.coroutines.flow.Flow

/**
 * Abstraction over a bidirectional line-oriented UCI transport.
 * Allows StockfishEngine FSM to run over ProcessBuilder on Android or fakes in JVM tests.
 */
interface UciTransport {
    val lines: Flow<String>
    val stderrLines: Flow<String>
    val activeVariant: CpuVariant?
    val isAlive: Boolean

    suspend fun open(variant: CpuVariant): Result<Unit>

    suspend fun send(command: String): Result<Unit>

    /**
     * Waits for the underlying process to exit up to [timeoutMs].
     * Returns exit code or null if still alive or unsupported.
     */
    suspend fun awaitExitCode(timeoutMs: Long): Int?

    /**
     * Returns the last exit code if the transport process has already terminated.
     */
    fun lastExitCodeOrNull(): Int?

    /**
     * Returns recent stderr lines for crash diagnostics.
     */
    fun recentStderr(): List<String>

    /**
     * Closes the transport gracefully (`quit` -> grace wait -> destroy -> destroyForcibly).
     */
    suspend fun close(graceMs: Long = 500L)
}

fun interface UciTransportFactory {
    fun create(): UciTransport
}
