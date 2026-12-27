package ru.chezok.catchess.core.engine

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

enum class SyzygyFileType(val extension: String, val magicLe: Int) {
    WDL("rtbw", 0x5d23e871),
    DTZ("rtbz", 0xa50c66d7.toInt()),
}

enum class SyzygyScoreKind {
    NONE,
    TB_WIN,
    TB_LOSS,
    TB_DRAW,
    CURSED_WIN,
    BLESSED_LOSS,
}

data class SyzygyTableEntry(
    val materialKey: String,
    val pieceCount: Int,
    val hasWdl: Boolean,
    val hasDtz: Boolean,
    val wdlSizeBytes: Long,
    val dtzSizeBytes: Long,
    val pathDir: String,
    val isValid: Boolean,
    val errorReason: String? = null,
)

data class SyzygyTableSet(
    val directories: List<String> = emptyList(),
    val tables: List<SyzygyTableEntry> = emptyList(),
    val maxWdlPieces: Int = 0,
    val maxFullPairPieces: Int = 0,
    val totalSizeBytes: Long = 0L,
    val orphanDtzCount: Int = 0,
    val corruptedCount: Int = 0,
    val isOnRemovableStorage: Boolean = false,
) {
    val isAvailable: Boolean get() = maxWdlPieces >= 3

    fun effectiveProbeLimit(configured: Int): Int =
        if (!isAvailable) 0 else min(configured.coerceIn(0, 7), maxWdlPieces)

    val recommendedProbeDepth: Int
        get() = when {
            !isAvailable -> 1
            isOnRemovableStorage && maxWdlPieces >= 6 -> 6
            maxWdlPieces >= 6 -> 2
            else -> 1
        }
}

data class SyzygyUciConfig(
    val syzygyPath: String,
    val probeDepth: Int,
    val fiftyMoveRule: Boolean,
    val probeLimit: Int,
)

data class SyzygyImportProgress(
    val phase: ImportPhase,
    val currentFileName: String,
    val filesDone: Int,
    val filesTotal: Int,
    val bytesCopied: Long,
    val bytesTotal: Long,
) {
    enum class ImportPhase {
        SCANNING,
        CHECKING_SPACE,
        COPYING,
        VALIDATING,
        COMPLETED,
        FAILED,
        CANCELLED,
    }
}

data class SyzygyValidationReport(
    val validTables: Int,
    val wdlOnlyTables: Int,
    val orphanDtzFiles: List<String>,
    val corruptedFiles: List<String>,
    val deletedBytes: Long,
)

sealed interface SyzygyImportResult {
    data class Success(val tableSet: SyzygyTableSet) : SyzygyImportResult
    data class InsufficientSpace(val requiredBytes: Long, val availableBytes: Long) : SyzygyImportResult
    data class InvalidSource(val reason: String) : SyzygyImportResult
    data class Failure(val message: String, val cause: Throwable? = null) : SyzygyImportResult
    data object Cancelled : SyzygyImportResult
}

interface SyzygyManager {
    val tableSetState: StateFlow<SyzygyTableSet>
    val importProgress: StateFlow<SyzygyImportProgress?>

    suspend fun revalidate(): SyzygyTableSet

    fun effectiveProbeLimit(configured: Int): Int

    fun buildUciConfig(
        configuredProbeLimit: Int = 7,
        fiftyMoveRule: Boolean = true,
        overrideProbeDepth: Int? = null,
        engineMinProbeDepth: Int = 1,
    ): SyzygyUciConfig

    suspend fun importFromSafTree(
        treeUriString: String,
        bucket: String? = null,
    ): SyzygyImportResult

    suspend fun clearBucket(bucket: String? = null)

    suspend fun cleanupInvalidFiles(removeOrphanDtz: Boolean = false): SyzygyValidationReport

    fun classifyScore(
        cpScore: Int?,
        mateIn: Int?,
        tbHits: Long,
        pieceCount: Int,
        fiftyMoveRule: Boolean,
        hasCastlingRights: Boolean,
    ): SyzygyScoreKind
}

/**
 * Shared pure-JVM helpers for Syzygy header validation and score classification.
 */
object SyzygySupport {
    const val BUCKET_345 = "345"
    const val BUCKET_6MAN = "6man"
    const val TMP_DIR_NAME = ".tmp"
    const val MIN_VALID_FILE_BYTES = 128L
    const val TB_WIN_THRESHOLD_CP = 19_000
    const val TB_EXACT_CP = 20_000

    val TABLE_FILE_REGEX = Regex("^([KQRBNP]+v[KQRBNP]+)\\.(rtbw|rtbz)$")

    fun parsePieceCount(materialKey: String): Int =
        materialKey.count { it != 'v' }

    fun hasValidMagic(header4Bytes: ByteArray, type: SyzygyFileType): Boolean {
        if (header4Bytes.size < 4) return false
        val magic = ByteBuffer.wrap(header4Bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return magic == type.magicLe
    }

    fun isValidFileOnDisk(file: File, type: SyzygyFileType): Boolean {
        if (!file.exists() || !file.isFile || file.length() < MIN_VALID_FILE_BYTES) return false
        val header = ByteArray(4)
        return try {
            file.inputStream().use { input ->
                var readTotal = 0
                while (readTotal < 4) {
                    val r = input.read(header, readTotal, 4 - readTotal)
                    if (r <= 0) return false
                    readTotal += r
                }
            }
            hasValidMagic(header, type)
        } catch (_: IOException) {
            false
        }
    }

    fun classifyScore(
        cpScore: Int?,
        mateIn: Int?,
        tbHits: Long,
        pieceCount: Int,
        probeLimit: Int,
        fiftyMoveRule: Boolean,
        hasCastlingRights: Boolean,
    ): SyzygyScoreKind {
        if (mateIn != null) return SyzygyScoreKind.NONE
        val cp = cpScore ?: return SyzygyScoreKind.NONE

        if (cp == TB_EXACT_CP || (tbHits > 0L && cp >= TB_WIN_THRESHOLD_CP)) {
            return SyzygyScoreKind.TB_WIN
        }
        if (cp == -TB_EXACT_CP || (tbHits > 0L && cp <= -TB_WIN_THRESHOLD_CP)) {
            return SyzygyScoreKind.TB_LOSS
        }
        if (tbHits > 0L && pieceCount <= probeLimit && !hasCastlingRights) {
            if (cp == 0) return SyzygyScoreKind.TB_DRAW
            if (fiftyMoveRule && cp in 1..2) return SyzygyScoreKind.CURSED_WIN
            if (fiftyMoveRule && cp in -2..-1) return SyzygyScoreKind.BLESSED_LOSS
        }
        return SyzygyScoreKind.NONE
    }
}

/**
 * Android implementation storing Syzygy tables in getExternalFilesDir("syzygy")/{345,6man}
 * (fallback: filesDir/syzygy/{345,6man}).
 *
 * Always invokes [beforeDirectoryMutation] before modifying files so the engine clears
 * SyzygyPath="" and waits for readyok, preventing SIGBUS on mmap'd files.
 */
class AndroidSyzygyManager(
    private val context: Context,
    private val beforeDirectoryMutation: (suspend () -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SyzygyManager {

    private val mutex = Mutex()

    private val _tableSetState = MutableStateFlow(SyzygyTableSet())
    override val tableSetState: StateFlow<SyzygyTableSet> = _tableSetState.asStateFlow()

    private val _importProgress = MutableStateFlow<SyzygyImportProgress?>(null)
    override val importProgress: StateFlow<SyzygyImportProgress?> = _importProgress.asStateFlow()

    private val rootDir: File by lazy {
        val base = context.getExternalFilesDir("syzygy") ?: File(context.filesDir, "syzygy")
        base.mkdirs()
        File(base, SyzygySupport.BUCKET_345).mkdirs()
        File(base, SyzygySupport.BUCKET_6MAN).mkdirs()
        File(base, SyzygySupport.TMP_DIR_NAME).mkdirs()
        base
    }

    override suspend fun revalidate(): SyzygyTableSet = withContext(ioDispatcher) {
        mutex.withLock {
            scanStorageLocked()
        }
    }

    override fun effectiveProbeLimit(configured: Int): Int =
        _tableSetState.value.effectiveProbeLimit(configured)

    override fun buildUciConfig(
        configuredProbeLimit: Int,
        fiftyMoveRule: Boolean,
        overrideProbeDepth: Int?,
        engineMinProbeDepth: Int,
    ): SyzygyUciConfig {
        val set = _tableSetState.value
        if (!set.isAvailable) {
            return SyzygyUciConfig(
                syzygyPath = "",
                probeDepth = max(1, engineMinProbeDepth),
                fiftyMoveRule = fiftyMoveRule,
                probeLimit = 0,
            )
        }
        val depth = (overrideProbeDepth ?: set.recommendedProbeDepth)
            .coerceAtLeast(max(1, engineMinProbeDepth))
            .coerceAtMost(100)
        return SyzygyUciConfig(
            syzygyPath = set.directories.joinToString(":"),
            probeDepth = depth,
            fiftyMoveRule = fiftyMoveRule,
            probeLimit = set.effectiveProbeLimit(configuredProbeLimit),
        )
    }

    override suspend fun importFromSafTree(
        treeUriString: String,
        bucket: String?,
    ): SyzygyImportResult = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                // SIGBUS protection: engine must drop SyzygyPath="" before touching files.
                beforeDirectoryMutation?.invoke()

                _importProgress.value = SyzygyImportProgress(
                    phase = SyzygyImportProgress.ImportPhase.SCANNING,
                    currentFileName = "",
                    filesDone = 0,
                    filesTotal = 0,
                    bytesCopied = 0L,
                    bytesTotal = 0L,
                )

                val treeUri = Uri.parse(treeUriString)
                val candidates = scanSafTree(treeUri)
                if (candidates.isEmpty()) {
                    _importProgress.value = null
                    return@withLock SyzygyImportResult.InvalidSource(
                        "No valid .rtbw or .rtbz files found in selected directory"
                    )
                }

                val totalBytes = candidates.sumOf { it.sizeBytes.coerceAtLeast(0L) }
                val requiredBytes = totalBytes + max(SPACE_MARGIN_BYTES, (totalBytes * 0.05).toLong())

                _importProgress.value = SyzygyImportProgress(
                    phase = SyzygyImportProgress.ImportPhase.CHECKING_SPACE,
                    currentFileName = "",
                    filesDone = 0,
                    filesTotal = candidates.size,
                    bytesCopied = 0L,
                    bytesTotal = totalBytes,
                )

                val availableBytes = queryAvailableBytes(rootDir)
                if (availableBytes < requiredBytes) {
                    _importProgress.value = SyzygyImportProgress(
                        phase = SyzygyImportProgress.ImportPhase.FAILED,
                        currentFileName = "",
                        filesDone = 0,
                        filesTotal = candidates.size,
                        bytesCopied = 0L,
                        bytesTotal = totalBytes,
                    )
                    return@withLock SyzygyImportResult.InsufficientSpace(
                        requiredBytes = requiredBytes,
                        availableBytes = availableBytes,
                    )
                }

                val tmpDir = File(rootDir, SyzygySupport.TMP_DIR_NAME).apply { mkdirs() }
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                var copiedTotal = 0L

                candidates.forEachIndexed { index, doc ->
                    coroutineContext.ensureActive()
                    val targetBucket = bucket?.takeIf {
                        it == SyzygySupport.BUCKET_345 || it == SyzygySupport.BUCKET_6MAN
                    } ?: if (doc.pieceCount >= 6) SyzygySupport.BUCKET_6MAN else SyzygySupport.BUCKET_345

                    val targetDir = File(rootDir, targetBucket).apply { mkdirs() }
                    val finalFile = File(targetDir, doc.name)
                    val partFile = File(tmpDir, "${doc.name}.part")
                    if (partFile.exists()) partFile.delete()

                    _importProgress.value = SyzygyImportProgress(
                        phase = SyzygyImportProgress.ImportPhase.COPYING,
                        currentFileName = doc.name,
                        filesDone = index,
                        filesTotal = candidates.size,
                        bytesCopied = copiedTotal,
                        bytesTotal = totalBytes,
                    )

                    val input = context.contentResolver.openInputStream(doc.uri)
                        ?: throw IOException("Cannot open SAF document: ${doc.name}")

                    var fileBytes = 0L
                    try {
                        input.use { src ->
                            partFile.outputStream().use { dst ->
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val read = src.read(buffer)
                                    if (read <= 0) break
                                    dst.write(buffer, 0, read)
                                    fileBytes += read
                                    copiedTotal += read
                                }
                                dst.flush()
                            }
                        }

                        if (doc.sizeBytes > 0L && fileBytes != doc.sizeBytes) {
                            throw IOException("Incomplete copy for ${doc.name}: $fileBytes != ${doc.sizeBytes}")
                        }
                        if (!SyzygySupport.isValidFileOnDisk(partFile, doc.type)) {
                            throw IOException("Invalid Syzygy magic bytes or size for ${doc.name}")
                        }

                        if (finalFile.exists()) finalFile.delete()
                        if (!partFile.renameTo(finalFile)) {
                            throw IOException("Atomic rename failed for ${finalFile.absolutePath}")
                        }
                    } catch (t: Throwable) {
                        partFile.delete()
                        throw t
                    }
                }

                _importProgress.value = SyzygyImportProgress(
                    phase = SyzygyImportProgress.ImportPhase.VALIDATING,
                    currentFileName = "",
                    filesDone = candidates.size,
                    filesTotal = candidates.size,
                    bytesCopied = copiedTotal,
                    bytesTotal = totalBytes,
                )

                val updatedSet = scanStorageLocked()
                _importProgress.value = SyzygyImportProgress(
                    phase = SyzygyImportProgress.ImportPhase.COMPLETED,
                    currentFileName = "",
                    filesDone = candidates.size,
                    filesTotal = candidates.size,
                    bytesCopied = copiedTotal,
                    bytesTotal = totalBytes,
                )
                SyzygyImportResult.Success(updatedSet)
            } catch (_: CancellationException) {
                _importProgress.value = SyzygyImportProgress(
                    phase = SyzygyImportProgress.ImportPhase.CANCELLED,
                    currentFileName = "",
                    filesDone = 0,
                    filesTotal = 0,
                    bytesCopied = 0L,
                    bytesTotal = 0L,
                )
                SyzygyImportResult.Cancelled
            } catch (t: Throwable) {
                _importProgress.value = SyzygyImportProgress(
                    phase = SyzygyImportProgress.ImportPhase.FAILED,
                    currentFileName = "",
                    filesDone = 0,
                    filesTotal = 0,
                    bytesCopied = 0L,
                    bytesTotal = 0L,
                )
                SyzygyImportResult.Failure(t.message ?: "Syzygy import failed", t)
            }
        }
    }

    override suspend fun clearBucket(bucket: String?) = withContext(ioDispatcher) {
        mutex.withLock {
            beforeDirectoryMutation?.invoke()
            val dirs = when (bucket) {
                SyzygySupport.BUCKET_345 -> listOf(File(rootDir, SyzygySupport.BUCKET_345))
                SyzygySupport.BUCKET_6MAN -> listOf(File(rootDir, SyzygySupport.BUCKET_6MAN))
                else -> listOf(
                    File(rootDir, SyzygySupport.BUCKET_345),
                    File(rootDir, SyzygySupport.BUCKET_6MAN),
                    File(rootDir, SyzygySupport.TMP_DIR_NAME),
                )
            }
            for (dir in dirs) {
                dir.listFiles()?.forEach { it.delete() }
            }
            scanStorageLocked()
            Unit
        }
    }

    override suspend fun cleanupInvalidFiles(removeOrphanDtz: Boolean): SyzygyValidationReport =
        withContext(ioDispatcher) {
            mutex.withLock {
                beforeDirectoryMutation?.invoke()
                val orphanFiles = mutableListOf<String>()
                val corruptedFiles = mutableListOf<String>()
                var deletedBytes = 0L

                val dirs = listOf(
                    File(rootDir, SyzygySupport.BUCKET_345),
                    File(rootDir, SyzygySupport.BUCKET_6MAN),
                )
                for (dir in dirs) {
                    val files = dir.listFiles() ?: continue
                    val validWdlKeys = hashSetOf<String>()
                    for (file in files) {
                        val match = SyzygySupport.TABLE_FILE_REGEX.matchEntire(file.name) ?: continue
                        val key = match.groupValues[1]
                        val type = if (match.groupValues[2] == "rtbw") SyzygyFileType.WDL else SyzygyFileType.DTZ
                        if (!SyzygySupport.isValidFileOnDisk(file, type)) {
                            corruptedFiles.add(file.name)
                            deletedBytes += file.length()
                            file.delete()
                        } else if (type == SyzygyFileType.WDL) {
                            validWdlKeys.add(key)
                        }
                    }
                    for (file in files) {
                        val match = SyzygySupport.TABLE_FILE_REGEX.matchEntire(file.name) ?: continue
                        if (match.groupValues[2] != "rtbz" || !file.exists()) continue
                        val key = match.groupValues[1]
                        if (key !in validWdlKeys) {
                            orphanFiles.add(file.name)
                            if (removeOrphanDtz) {
                                deletedBytes += file.length()
                                file.delete()
                            }
                        }
                    }
                }

                val set = scanStorageLocked()
                SyzygyValidationReport(
                    validTables = set.tables.count { it.isValid && it.hasWdl },
                    wdlOnlyTables = set.tables.count { it.isValid && it.hasWdl && !it.hasDtz },
                    orphanDtzFiles = orphanFiles,
                    corruptedFiles = corruptedFiles,
                    deletedBytes = deletedBytes,
                )
            }
        }

    override fun classifyScore(
        cpScore: Int?,
        mateIn: Int?,
        tbHits: Long,
        pieceCount: Int,
        fiftyMoveRule: Boolean,
        hasCastlingRights: Boolean,
    ): SyzygyScoreKind = SyzygySupport.classifyScore(
        cpScore = cpScore,
        mateIn = mateIn,
        tbHits = tbHits,
        pieceCount = pieceCount,
        probeLimit = _tableSetState.value.maxWdlPieces,
        fiftyMoveRule = fiftyMoveRule,
        hasCastlingRights = hasCastlingRights,
    )

    private fun scanStorageLocked(): SyzygyTableSet {
        val candidateDirs = listOf(
            File(rootDir, SyzygySupport.BUCKET_345),
            File(rootDir, SyzygySupport.BUCKET_6MAN),
        )
        val activeDirs = mutableListOf<String>()
        val entries = mutableListOf<SyzygyTableEntry>()
        var maxWdlPieces = 0
        var maxFullPairPieces = 0
        var totalSize = 0L
        var orphanDtz = 0
        var corrupted = 0

        for (dir in candidateDirs) {
            val files = dir.listFiles() ?: continue
            val grouped = linkedMapOf<String, Pair<File?, File?>>()
            for (file in files) {
                if (!file.isFile) continue
                val match = SyzygySupport.TABLE_FILE_REGEX.matchEntire(file.name) ?: continue
                val key = match.groupValues[1]
                val ext = match.groupValues[2]
                val prev = grouped[key] ?: Pair(null, null)
                grouped[key] = if (ext == "rtbw") prev.copy(first = file) else prev.copy(second = file)
            }

            var dirHasValidWdl = false
            for ((materialKey, pair) in grouped) {
                val wdlFile = pair.first
                val dtzFile = pair.second
                val pieceCount = SyzygySupport.parsePieceCount(materialKey)
                val wdlValid = wdlFile != null && SyzygySupport.isValidFileOnDisk(wdlFile, SyzygyFileType.WDL)
                val dtzValid = dtzFile != null && SyzygySupport.isValidFileOnDisk(dtzFile, SyzygyFileType.DTZ)

                if (wdlFile != null && !wdlValid) corrupted++
                if (dtzFile != null && !dtzValid) corrupted++
                if (!wdlValid && dtzValid) orphanDtz++

                if (wdlValid) {
                    dirHasValidWdl = true
                    if (pieceCount > maxWdlPieces) maxWdlPieces = pieceCount
                    if (dtzValid && pieceCount > maxFullPairPieces) maxFullPairPieces = pieceCount
                }

                val wdlSize = if (wdlValid) wdlFile!!.length() else 0L
                val dtzSize = if (dtzValid) dtzFile!!.length() else 0L
                totalSize += wdlSize + dtzSize

                val errorReason = when {
                    wdlFile != null && !wdlValid -> "Invalid .rtbw header or size"
                    dtzFile != null && !dtzValid -> "Invalid .rtbz header or size"
                    !wdlValid && dtzValid -> "Missing paired .rtbw file"
                    else -> null
                }

                entries.add(
                    SyzygyTableEntry(
                        materialKey = materialKey,
                        pieceCount = pieceCount,
                        hasWdl = wdlValid,
                        hasDtz = dtzValid,
                        wdlSizeBytes = wdlSize,
                        dtzSizeBytes = dtzSize,
                        pathDir = dir.absolutePath,
                        isValid = wdlValid && (dtzFile == null || dtzValid),
                        errorReason = errorReason,
                    )
                )
            }

            if (dirHasValidWdl) {
                activeDirs.add(dir.absolutePath)
            }
        }

        val removable = try {
            Environment.isExternalStorageRemovable(rootDir)
        } catch (_: Throwable) {
            false
        }

        return SyzygyTableSet(
            directories = activeDirs,
            tables = entries,
            maxWdlPieces = maxWdlPieces,
            maxFullPairPieces = maxFullPairPieces,
            totalSizeBytes = totalSize,
            orphanDtzCount = orphanDtz,
            corruptedCount = corrupted,
            isOnRemovableStorage = removable,
        ).also { _tableSetState.value = it }
    }

    private data class SafCandidate(
        val name: String,
        val uri: Uri,
        val sizeBytes: Long,
        val type: SyzygyFileType,
        val pieceCount: Int,
    )

    private fun scanSafTree(treeUri: Uri): List<SafCandidate> {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val result = mutableListOf<SafCandidate>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

            while (cursor.moveToNext()) {
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val name = (if (nameIdx >= 0) cursor.getString(nameIdx) else null) ?: continue
                val match = SyzygySupport.TABLE_FILE_REGEX.matchEntire(name) ?: continue
                val materialKey = match.groupValues[1]
                val type = if (match.groupValues[2] == "rtbw") SyzygyFileType.WDL else SyzygyFileType.DTZ
                val childDocId = (if (idIdx >= 0) cursor.getString(idIdx) else null) ?: continue
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocId)
                result.add(
                    SafCandidate(
                        name = name,
                        uri = childUri,
                        sizeBytes = size,
                        type = type,
                        pieceCount = SyzygySupport.parsePieceCount(materialKey),
                    )
                )
            }
        }
        return result
    }

    private fun queryAvailableBytes(dir: File): Long = try {
        StatFs(dir.absolutePath).availableBytes
    } catch (_: Throwable) {
        0L
    }

    companion object {
        private const val COPY_BUFFER_BYTES = 1024 * 1024
        private const val SPACE_MARGIN_BYTES = 256L * 1024L * 1024L
    }
}
