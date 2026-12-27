package ru.chezok.catchess.core.engine

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

@Serializable
data class NnueManifest(
    val stockfishTag: String = "",
    val bigNet: String = "",
    val smallNet: String = "",
)

data class NnueAssetPaths(
    val stockfishTag: String,
    val bigNetPath: String?,
    val smallNetPath: String?,
)

/**
 * Installs and verifies Stockfish dual-NNUE assets from assets/nnue/ into filesDir/nnue/.
 * Validates the first 12 hex digits of SHA-256 against the canonical nn-<12hex>.nnue filename.
 */
object NnueAssetInstaller {
    const val ASSETS_NNUE_DIR = "nnue"
    const val MANIFEST_FILE_NAME = "manifest.json"
    private const val COPY_BUFFER_BYTES = 64 * 1024
    private const val MIN_NNUE_BYTES = 1024L * 1024L
    private const val MAX_NNUE_BYTES = 256L * 1024L * 1024L

    private val NNUE_NAME_REGEX = Regex("^nn-([0-9a-f]{12})\\.nnue$")
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun installFromAssets(
        context: Context,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): Result<NnueAssetPaths> = withContext(ioDispatcher) {
        runCatching {
            val targetDir = File(context.filesDir, ASSETS_NNUE_DIR)
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                throw IOException("Failed to create NNUE directory: ${targetDir.absolutePath}")
            }

            val manifestText = context.assets.open("$ASSETS_NNUE_DIR/$MANIFEST_FILE_NAME")
                .bufferedReader(StandardCharsets.UTF_8)
                .use { it.readText() }
            val manifest = json.decodeFromString(NnueManifest.serializer(), manifestText)

            val bigPath = if (manifest.bigNet.isNotBlank()) {
                ensureAssetFile(context, targetDir, manifest.bigNet)
            } else {
                null
            }
            val smallPath = if (manifest.smallNet.isNotBlank()) {
                ensureAssetFile(context, targetDir, manifest.smallNet)
            } else {
                null
            }

            NnueAssetPaths(
                stockfishTag = manifest.stockfishTag,
                bigNetPath = bigPath,
                smallNetPath = smallPath,
            )
        }
    }

    /**
     * Verifies a NNUE file on disk: size bounds and SHA-256 prefix12 match against filename or [expectedPrefix12].
     */
    fun verifyNnueFile(
        file: File,
        expectedPrefix12: String? = null,
    ): Boolean {
        if (!file.exists() || !file.isFile || !file.canRead()) return false
        val len = file.length()
        if (len < MIN_NNUE_BYTES || len > MAX_NNUE_BYTES) return false

        val expected = expectedPrefix12?.lowercase()
            ?: NNUE_NAME_REGEX.matchEntire(file.name.lowercase())?.groupValues?.get(1)
            ?: return true

        if (expected.length != 12) return false
        val actual = computeSha256Prefix12(file)
        return actual.equals(expected, ignoreCase = true)
    }

    fun computeSha256Prefix12(file: File): String {
        file.inputStream().use { input ->
            return computeSha256Prefix12(input)
        }
    }

    fun computeSha256Prefix12(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        val bytes = digest.digest()
        val sb = StringBuilder(12)
        for (i in 0 until 6) {
            sb.append(String.format("%02x", bytes[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun ensureAssetFile(
        context: Context,
        targetDir: File,
        fileName: String,
    ): String {
        require(!fileName.contains('/') && !fileName.contains('\\') && !fileName.contains("..")) {
            "Invalid NNUE asset filename: $fileName"
        }
        val finalFile = File(targetDir, fileName)
        if (finalFile.exists() && verifyNnueFile(finalFile)) {
            return finalFile.absolutePath
        }

        val tmpFile = File(targetDir, "$fileName.tmp")
        if (tmpFile.exists()) tmpFile.delete()

        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var totalBytes = 0L

        try {
            context.assets.open("$ASSETS_NNUE_DIR/$fileName").use { input ->
                tmpFile.outputStream().use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        totalBytes += read
                    }
                    output.flush()
                }
            }

            if (totalBytes < MIN_NNUE_BYTES || totalBytes > MAX_NNUE_BYTES) {
                throw IOException("NNUE file size out of range ($totalBytes bytes): $fileName")
            }

            val expected = NNUE_NAME_REGEX.matchEntire(fileName.lowercase())?.groupValues?.get(1)
            if (expected != null) {
                val hashBytes = digest.digest()
                val actualPrefix = buildString(12) {
                    for (i in 0 until 6) {
                        append(String.format("%02x", hashBytes[i].toInt() and 0xFF))
                    }
                }
                if (!actualPrefix.equals(expected, ignoreCase = true)) {
                    throw IOException(
                        "NNUE SHA-256 prefix mismatch for $fileName: expected=$expected actual=$actualPrefix"
                    )
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tmpFile.renameTo(finalFile)) {
                throw IOException("Atomic rename failed for ${finalFile.absolutePath}")
            }
            return finalFile.absolutePath
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
    }
}

/**
 * Isolated child-process UCI transport launching libstockfish_*.so from nativeLibraryDir
 * via ProcessBuilder (ADR-001, extractNativeLibs=true / useLegacyPackaging=true).
 */
class ProcessUciTransport(
    private val nativeLibraryDir: File,
    private val workDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : UciTransport {

    private val _lines = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )
    override val lines: Flow<String> = _lines.asSharedFlow()

    private val _stderrLines = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val stderrLines: Flow<String> = _stderrLines.asSharedFlow()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    override var activeVariant: CpuVariant? = null
        private set

    @Volatile
    private var lastExitCode: Int? = null

    private var transportScope: CoroutineScope? = null
    private var stdoutJob: Job? = null
    private var stderrJob: Job? = null

    private val writeMutex = Mutex()
    private val stderrLock = Any()
    private val stderrRingBuffer = ArrayDeque<String>(STDERR_RING_CAPACITY)

    override val isAlive: Boolean
        get() = process?.isAlive == true

    override suspend fun open(variant: CpuVariant): Result<Unit> = withContext(ioDispatcher) {
        runCatching {
            closeInternal(graceMs = 150L)

            val binaryFile = File(nativeLibraryDir, variant.binaryName)
            if (!binaryFile.exists() || !binaryFile.canExecute()) {
                throw IOException("Engine binary not executable: ${binaryFile.absolutePath}")
            }
            if (!workDir.exists()) {
                workDir.mkdirs()
            }

            synchronized(stderrLock) {
                stderrRingBuffer.clear()
            }
            lastExitCode = null

            val started = ProcessBuilder(binaryFile.absolutePath)
                .directory(workDir)
                .redirectErrorStream(false)
                .start()

            val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
            transportScope = scope
            process = started
            activeVariant = variant
            writer = BufferedWriter(
                OutputStreamWriter(started.outputStream, StandardCharsets.UTF_8),
                WRITE_BUFFER_BYTES,
            )

            stdoutJob = scope.launch {
                readStdoutLoop(started)
            }
            stderrJob = scope.launch {
                readStderrLoop(started)
            }
        }
    }

    override suspend fun send(command: String): Result<Unit> = withContext(ioDispatcher) {
        writeMutex.withLock {
            runCatching {
                val out = writer ?: throw IOException("Engine process stdin is closed")
                val proc = process ?: throw IOException("Engine process is not running")
                if (!proc.isAlive) {
                    throw IOException("Engine process already exited (code=${proc.exitValue()})")
                }
                out.write(command)
                out.write("\n")
                out.flush()
            }
        }
    }

    override suspend fun awaitExitCode(timeoutMs: Long): Int? = withContext(ioDispatcher) {
        val proc = process ?: return@withContext lastExitCode
        if (!proc.isAlive) {
            return@withContext proc.exitValue().also { lastExitCode = it }
        }
        val exited = proc.waitFor(timeoutMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        if (exited) proc.exitValue().also { lastExitCode = it } else null
    }

    override fun lastExitCodeOrNull(): Int? {
        val proc = process
        if (proc != null && !proc.isAlive) {
            return try {
                proc.exitValue().also { lastExitCode = it }
            } catch (_: IllegalThreadStateException) {
                lastExitCode
            }
        }
        return lastExitCode
    }

    override fun recentStderr(): List<String> = synchronized(stderrLock) {
        stderrRingBuffer.toList()
    }

    override suspend fun close(graceMs: Long) = withContext(ioDispatcher) {
        closeInternal(graceMs)
    }

    private suspend fun closeInternal(graceMs: Long) {
        val proc = process
        if (proc != null && proc.isAlive) {
            try {
                writeMutex.withLock {
                    writer?.apply {
                        write("quit\n")
                        flush()
                    }
                }
            } catch (_: Throwable) {
                // Process stdin may already be broken; proceed to destroy.
            }

            val graceful = try {
                proc.waitFor(graceMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                false
            }
            if (!graceful) {
                proc.destroy()
                val destroyed = try {
                    proc.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    false
                }
                if (!destroyed) {
                    proc.destroyForcibly()
                    try {
                        proc.waitFor(FORCE_WAIT_MS, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        // Best effort cleanup.
                    }
                }
            }
        }

        if (proc != null && !proc.isAlive) {
            try {
                lastExitCode = proc.exitValue()
            } catch (_: IllegalThreadStateException) {
                // Ignore race.
            }
        }

        try {
            writer?.close()
        } catch (_: Throwable) {
        }
        writer = null

        stdoutJob?.cancel()
        stderrJob?.cancel()
        stdoutJob = null
        stderrJob = null
        transportScope?.cancel()
        transportScope = null
        process = null
    }

    private suspend fun readStdoutLoop(proc: Process) {
        try {
            BufferedReader(
                InputStreamReader(proc.inputStream, StandardCharsets.UTF_8),
                READ_BUFFER_BYTES,
            ).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    _lines.emit(line)
                }
            }
        } catch (_: CancellationException) {
            // Normal shutdown cancellation.
        } catch (_: IOException) {
            // Pipe closed when process exited.
        } finally {
            if (!proc.isAlive) {
                try {
                    lastExitCode = proc.exitValue()
                } catch (_: IllegalThreadStateException) {
                }
            }
        }
    }

    private suspend fun readStderrLoop(proc: Process) {
        try {
            BufferedReader(
                InputStreamReader(proc.errorStream, StandardCharsets.UTF_8),
                STDERR_BUFFER_BYTES,
            ).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    synchronized(stderrLock) {
                        if (stderrRingBuffer.size >= STDERR_RING_CAPACITY) {
                            stderrRingBuffer.removeFirst()
                        }
                        stderrRingBuffer.addLast(line)
                    }
                    _stderrLines.tryEmit(line)
                }
            }
        } catch (_: CancellationException) {
            // Normal shutdown cancellation.
        } catch (_: IOException) {
            // Pipe closed when process exited.
        }
    }

    companion object {
        val CRASH_EXIT_CODES: Set<Int> = setOf(132, 134, 139) // SIGILL, SIGABRT, SIGSEGV

        private const val READ_BUFFER_BYTES = 65_536
        private const val WRITE_BUFFER_BYTES = 8_192
        private const val STDERR_BUFFER_BYTES = 8_192
        private const val STDERR_RING_CAPACITY = 64
        private const val DESTROY_GRACE_MS = 250L
        private const val FORCE_WAIT_MS = 250L

        fun factory(
            context: Context,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): UciTransportFactory {
            val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
            val workDir = File(context.filesDir, NnueAssetInstaller.ASSETS_NNUE_DIR)
            return UciTransportFactory {
                ProcessUciTransport(
                    nativeLibraryDir = nativeLibDir,
                    workDir = workDir,
                    ioDispatcher = ioDispatcher,
                )
            }
        }
    }
}
