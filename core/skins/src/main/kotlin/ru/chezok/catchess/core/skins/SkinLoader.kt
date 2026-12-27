package ru.chezok.catchess.core.skins

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.UUID

/**
 * Loads, validates, imports (from SAF `.zip` URIs), lists, and deletes chess skins.
 * Mutating filesystem operations are serialized via a [Mutex] and committed atomically
 * using `.staging/` -> `renameTo` with `.trash/` rollback.
 */
class SkinLoader(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val skinsRootDir: File = File(context.filesDir, "skins")
) {
    private val stagingRootDir: File = File(skinsRootDir, ".staging")
    private val trashRootDir: File = File(skinsRootDir, ".trash")
    private val mutex = Mutex()

    private val strictJson = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        isLenient = false
    }

    private val resolvedJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun loadBuiltinPack(): SkinPack = BuiltInSkins.defaultPack

    suspend fun listInstalledSkins(): List<SkinPack> = withContext(ioDispatcher) {
        if (!skinsRootDir.exists()) return@withContext emptyList()
        val dirs = skinsRootDir.listFiles { file ->
            file.isDirectory && !file.name.startsWith(".") && !AssetValidator.isReservedSkinId(file.name)
        } ?: return@withContext emptyList()

        dirs.mapNotNull { dir ->
            readInstalledSkin(dir)
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    suspend fun loadSkin(skinId: String): SkinPack? = withContext(ioDispatcher) {
        if (skinId == BuiltInSkins.DEFAULT_SKIN_ID) return@withContext BuiltInSkins.defaultPack
        if (!AssetValidator.isValidSkinId(skinId) || AssetValidator.isReservedSkinId(skinId)) {
            return@withContext null
        }
        val dir = File(skinsRootDir, skinId)
        if (!dir.exists() || !dir.isDirectory) return@withContext null
        readInstalledSkin(dir)
    }

    suspend fun importZip(
        sourceUri: Uri,
        options: SkinImportOptions = SkinImportOptions()
    ): SkinImportResult = withContext(ioDispatcher) {
        mutex.withLock {
            val sessionId = UUID.randomUUID().toString()
            val sessionStaging = File(stagingRootDir, sessionId)
            val rawDir = File(sessionStaging, "raw")
            val preparedDir = File(sessionStaging, "prepared")

            try {
                withTimeout(IMPORT_TIMEOUT_MS) {
                    val metadata = queryUriMetadata(sourceUri)
                    ensureDirectories()

                    val inputStream = context.contentResolver.openInputStream(sourceUri)
                        ?: return@withTimeout SkinImportResult.Failure(
                            SkinImportError.IoFailure("Cannot open input stream for selected URI")
                        )

                    val coroutineCtx = currentCoroutineContext()
                    inputStream.use { stream ->
                        SafeZipExtractor.extract(
                            inputStream = stream,
                            stagingDir = rawDir,
                            reportedZipSizeBytes = metadata.sizeBytes,
                            onTick = { coroutineCtx.ensureActive() }
                        )
                    }

                    val effectiveRoot = unwrapSingleRootDir(rawDir)
                    val manifestFile = File(effectiveRoot, MANIFEST_FILE_NAME)
                    val preparedResult = if (manifestFile.exists() && manifestFile.isFile) {
                        prepareFromManifest(
                            rootDir = effectiveRoot,
                            manifestFile = manifestFile,
                            preparedDir = preparedDir,
                            options = options
                        )
                    } else {
                        prepareHeuristically(
                            rootDir = effectiveRoot,
                            preparedDir = preparedDir,
                            displayName = metadata.displayName,
                            options = options
                        )
                    }

                    val staged = when (preparedResult) {
                        is PreparedSkinOutcome.Error -> return@withTimeout SkinImportResult.Failure(preparedResult.error)
                        is PreparedSkinOutcome.Ready -> preparedResult
                    }

                    if (!options.copyrightConsentConfirmed) {
                        val preview = SkinImportPreview(
                            detectedName = staged.skinPack.name,
                            author = staged.skinPack.author.takeIf { it.isNotBlank() },
                            licenseNote = staged.skinPack.licenseNote.takeIf { it.isNotBlank() },
                            hasManifest = staged.skinPack.report.hadManifest,
                            hasPieces = staged.skinPack.pieceSet != null,
                            hasBoardTheme = staged.skinPack.boardTheme != null,
                            hasSounds = staged.skinPack.soundPack != null,
                            warnings = staged.skinPack.report.warnings
                        )
                        return@withTimeout SkinImportResult.CopyrightConsentRequired(preview)
                    }

                    val skinId = staged.skinPack.id
                    if (AssetValidator.isReservedSkinId(skinId)) {
                        return@withTimeout SkinImportResult.Failure(SkinImportError.ReservedSkinId(skinId))
                    }
                    if (!AssetValidator.isValidSkinId(skinId)) {
                        return@withTimeout SkinImportResult.Failure(
                            SkinImportError.InvalidManifest("Invalid skin ID format: $skinId")
                        )
                    }

                    val targetDir = File(skinsRootDir, skinId)
                    if (targetDir.exists() && !options.replaceExisting) {
                        return@withTimeout SkinImportResult.Failure(SkinImportError.SkinIdConflict(skinId))
                    }

                    // Remap prepared absolute paths to final installed location before writing metadata.
                    val installedPack = rewriteAssetPaths(staged.skinPack, preparedDir, targetDir)
                    val resolvedFile = File(preparedDir, RESOLVED_MANIFEST_FILE_NAME)
                    resolvedFile.writeText(resolvedJson.encodeToString(SkinPack.serializer(), installedPack))

                    commitAtomically(preparedDir, targetDir)
                    SkinImportResult.Success(
                        skin = installedPack,
                        warnings = installedPack.report.warnings
                    )
                }
            } catch (e: CancellationException) {
                SkinImportResult.Failure(SkinImportError.Cancelled)
            } catch (e: SecurityValidationException) {
                SkinImportResult.Failure(e.error)
            } catch (e: Exception) {
                SkinImportResult.Failure(SkinImportError.IoFailure(e.message ?: "Skin import failed", e))
            } finally {
                sessionStaging.deleteRecursively()
            }
        }
    }

    suspend fun deleteSkin(skinId: String): Result<Unit> = withContext(ioDispatcher) {
        mutex.withLock {
            if (AssetValidator.isReservedSkinId(skinId)) {
                return@withLock Result.failure(
                    IllegalArgumentException("Cannot delete reserved built-in skin: $skinId")
                )
            }
            if (!AssetValidator.isValidSkinId(skinId)) {
                return@withLock Result.failure(
                    IllegalArgumentException("Invalid skin ID: $skinId")
                )
            }
            val targetDir = File(skinsRootDir, skinId)
            if (!targetDir.exists()) {
                return@withLock Result.success(Unit)
            }

            ensureDirectories()
            val backupDir = File(trashRootDir, UUID.randomUUID().toString())
            if (!targetDir.renameTo(backupDir)) {
                return@withLock Result.failure(
                    IllegalStateException("Failed to move skin '$skinId' to trash")
                )
            }
            backupDir.deleteRecursively()
            Result.success(Unit)
        }
    }

    suspend fun cleanupOrphanStaging(): Int = withContext(ioDispatcher) {
        mutex.withLock {
            var removed = 0
            listOf(stagingRootDir, trashRootDir).forEach { dir ->
                val children = dir.listFiles() ?: return@forEach
                for (child in children) {
                    if (child.deleteRecursively()) {
                        removed++
                    }
                }
            }
            removed
        }
    }

    private fun readInstalledSkin(dir: File): SkinPack? {
        val resolvedFile = File(dir, RESOLVED_MANIFEST_FILE_NAME)
        if (!resolvedFile.exists() || !resolvedFile.isFile) return null
        return try {
            val content = resolvedFile.readText()
            resolvedJson.decodeFromString(SkinPack.serializer(), content)
        } catch (_: Exception) {
            null
        }
    }

    private fun ensureDirectories() {
        skinsRootDir.mkdirs()
        stagingRootDir.mkdirs()
        trashRootDir.mkdirs()
    }

    private fun commitAtomically(preparedDir: File, targetDir: File) {
        var backupDir: File? = null
        if (targetDir.exists()) {
            backupDir = File(trashRootDir, UUID.randomUUID().toString())
            if (!targetDir.renameTo(backupDir)) {
                throw SecurityValidationException(
                    SkinImportError.IoFailure("Failed to move existing skin to trash for replacement")
                )
            }
        }

        if (!preparedDir.renameTo(targetDir)) {
            if (backupDir != null && backupDir.exists()) {
                backupDir.renameTo(targetDir)
            }
            throw SecurityValidationException(
                SkinImportError.IoFailure("Failed to atomically commit skin directory")
            )
        }

        backupDir?.deleteRecursively()
    }

    private fun queryUriMetadata(uri: Uri): UriMetadata {
        var displayName: String? = null
        var sizeBytes: Long? = null
        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {
            // Proceed with null metadata; stream extraction enforces hard byte caps anyway.
        }
        return UriMetadata(displayName = displayName, sizeBytes = sizeBytes)
    }

    private fun unwrapSingleRootDir(rootDir: File): File {
        var current = rootDir
        repeat(3) {
            val entries = current.listFiles()?.filterNot { isIgnoredEntry(it) } ?: return current
            if (entries.size == 1 && entries[0].isDirectory) {
                current = entries[0]
            } else {
                return current
            }
        }
        return current
    }

    private fun isIgnoredEntry(file: File): Boolean {
        val name = file.name
        if (name == "__MACOSX" || name == ".git" || name == ".DS_Store" ||
            name.equals("Thumbs.db", ignoreCase = true) ||
            name.equals("desktop.ini", ignoreCase = true)
        ) {
            return true
        }
        return file.isFile && file.length() == 0L
    }

    private fun prepareFromManifest(
        rootDir: File,
        manifestFile: File,
        preparedDir: File,
        options: SkinImportOptions
    ): PreparedSkinOutcome {
        val manifestText = try {
            if (manifestFile.length() > SkinSecurityLimits.MAX_MANIFEST_BYTES) {
                return PreparedSkinOutcome.Error(
                    SkinImportError.InvalidManifest("Manifest exceeds ${SkinSecurityLimits.MAX_MANIFEST_BYTES} bytes")
                )
            }
            manifestFile.readText()
        } catch (e: Exception) {
            return PreparedSkinOutcome.Error(
                SkinImportError.InvalidManifest("Failed to read manifest: ${e.message}")
            )
        }

        val manifest = try {
            strictJson.decodeFromString(SkinManifest.serializer(), manifestText)
        } catch (e: Exception) {
            return PreparedSkinOutcome.Error(
                SkinImportError.InvalidManifest("Invalid manifest JSON: ${e.message}")
            )
        }

        if (manifest.schemaVersion != 1) {
            return PreparedSkinOutcome.Error(
                SkinImportError.InvalidManifest("Unsupported schemaVersion: ${manifest.schemaVersion}")
            )
        }

        val resolvedId = options.preferredId ?: manifest.id
        if (AssetValidator.isReservedSkinId(resolvedId)) {
            return PreparedSkinOutcome.Error(SkinImportError.ReservedSkinId(resolvedId))
        }
        if (!AssetValidator.isValidSkinId(resolvedId)) {
            return PreparedSkinOutcome.Error(
                SkinImportError.InvalidManifest("Invalid skin id: $resolvedId")
            )
        }
        if (manifest.pieceSet == null && manifest.boardTheme == null && manifest.soundPack == null) {
            return PreparedSkinOutcome.Error(
                SkinImportError.IncompleteAssetSet("Manifest must declare at least one of pieceSet, boardTheme, or soundPack")
            )
        }

        val warnings = ArrayList<SkinValidationWarning>()
        preparedDir.mkdirs()

        // Copy raw manifest for provenance.
        manifestFile.copyTo(File(preparedDir, MANIFEST_FILE_NAME), overwrite = true)

        val pieceSetSpec = manifest.pieceSet?.let { spec ->
            when (val res = prepareManifestPieceSet(rootDir, preparedDir, resolvedId, spec, warnings)) {
                is PieceSetOutcome.Error -> return PreparedSkinOutcome.Error(res.error)
                is PieceSetOutcome.Ok -> res.pieceSet
            }
        }

        val boardTheme = manifest.boardTheme?.let { themeManifest ->
            when (val res = prepareManifestBoardTheme(rootDir, preparedDir, resolvedId, themeManifest, warnings)) {
                is BoardThemeOutcome.Error -> return PreparedSkinOutcome.Error(res.error)
                is BoardThemeOutcome.Ok -> res.theme
            }
        }

        val soundPack = manifest.soundPack?.let { soundManifest ->
            when (val res = prepareManifestSoundPack(rootDir, preparedDir, resolvedId, soundManifest, warnings)) {
                is SoundPackOutcome.Error -> return PreparedSkinOutcome.Error(res.error)
                is SoundPackOutcome.Ok -> res.soundPack
            }
        }

        val sanitizedLicense = sanitizeText(manifest.licenseNote, 300)
        if (sanitizedLicense.isBlank()) {
            warnings.add(SkinValidationWarning.MISSING_LICENSE_NOTE)
        }

        val skinPack = SkinPack(
            id = resolvedId,
            schemaVersion = manifest.schemaVersion,
            name = sanitizeText(manifest.name, 64).ifBlank { resolvedId },
            author = sanitizeText(manifest.author, 64).ifBlank { "Unknown" },
            version = manifest.version,
            description = sanitizeText(manifest.description.orEmpty(), 240),
            licenseNote = sanitizedLicense,
            source = SkinSource.IMPORTED_MANIFEST,
            revision = System.currentTimeMillis(),
            pieceSet = pieceSetSpec,
            boardTheme = boardTheme,
            soundPack = soundPack,
            report = SkinValidationReport(
                warnings = warnings.distinct(),
                hadManifest = true
            )
        )
        return PreparedSkinOutcome.Ready(skinPack)
    }

    private fun prepareManifestPieceSet(
        rootDir: File,
        preparedDir: File,
        skinId: String,
        manifest: PieceSetManifest,
        warnings: MutableList<SkinValidationWarning>
    ): PieceSetOutcome {
        val naming = when (manifest.naming.lowercase(Locale.ROOT)) {
            "chesscom" -> PieceNamingScheme.CHESS_COM
            "lichess" -> PieceNamingScheme.LICHESS
            "custom" -> PieceNamingScheme.CUSTOM
            else -> return PieceSetOutcome.Error(
                SkinImportError.InvalidManifest("Unknown piece naming scheme: ${manifest.naming}")
            )
        }

        val declaredFormat = when (manifest.format.lowercase(Locale.ROOT)) {
            "svg" -> PieceFormat.SVG
            "png" -> PieceFormat.PNG
            "webp" -> PieceFormat.WEBP
            "mixed" -> PieceFormat.MIXED
            else -> return PieceSetOutcome.Error(
                SkinImportError.InvalidManifest("Unknown piece format: ${manifest.format}")
            )
        }

        val piecesOutDir = File(preparedDir, "pieces").apply { mkdirs() }
        val resolvedFiles = HashMap<PieceCode, File>()

        if (manifest.files != null) {
            for (code in PieceCode.ALL) {
                val rel = manifest.files[code.chessComName]
                    ?: return PieceSetOutcome.Error(
                        SkinImportError.IncompleteAssetSet("Missing piece '${code.chessComName}' in manifest")
                    )
                val sourceFile = SafeZipExtractor.validateManifestRelativePath(rel, rootDir)
                if (!sourceFile.exists() || !sourceFile.isFile) {
                    return PieceSetOutcome.Error(
                        SkinImportError.IncompleteAssetSet("Declared piece file not found: $rel")
                    )
                }
                resolvedFiles[code] = sourceFile
            }
        } else {
            val dir = SafeZipExtractor.validateEntryPath(manifest.directory, rootDir)
            if (!dir.exists() || !dir.isDirectory) {
                return PieceSetOutcome.Error(
                    SkinImportError.IncompleteAssetSet("Piece directory not found: ${manifest.directory}")
                )
            }
            val scanResult = scanPieceDirectory(dir, preferredScheme = naming, allowMixed = declaredFormat == PieceFormat.MIXED)
            if (scanResult.collision != null) {
                return PieceSetOutcome.Error(SkinImportError.CaseCollision(scanResult.collision))
            }
            if (scanResult.pieces.size != PieceCode.ALL.size) {
                return PieceSetOutcome.Error(
                    SkinImportError.IncompleteAssetSet("Found ${scanResult.pieces.size}/12 pieces in ${manifest.directory}")
                )
            }
            resolvedFiles.putAll(scanResult.pieces)
        }

        val validatedRefs = LinkedHashMap<PieceCode, PieceAssetRef>()
        val formatsUsed = HashSet<PieceFormat>()
        for (code in PieceCode.ALL) {
            val src = resolvedFiles.getValue(code)
            val format = PieceFormat.fromExtension(src.extension)
                ?: return PieceSetOutcome.Error(
                    SkinImportError.InvalidImage(src.name, "Unsupported piece extension: ${src.extension}")
                )
            if (declaredFormat != PieceFormat.MIXED && format != declaredFormat) {
                return PieceSetOutcome.Error(
                    SkinImportError.InvalidImage(src.name, "Piece format .${src.extension} mismatches manifest format ${manifest.format}")
                )
            }

            validatePieceFile(src, format)
            formatsUsed.add(format)

            val dest = File(piecesOutDir, "${code.chessComName}.${format.extension}")
            src.copyTo(dest, overwrite = true)
            validatedRefs[code] = PieceAssetRef(
                code = code,
                format = format,
                ref = AssetRef.LocalFile(dest.absolutePath)
            )
        }

        if (formatsUsed.size > 1) {
            warnings.add(SkinValidationWarning.MIXED_PIECE_FORMATS)
        }

        val effectiveFormat = if (formatsUsed.size == 1) formatsUsed.first() else PieceFormat.MIXED
        return PieceSetOutcome.Ok(
            PieceSetSpec(
                id = skinId,
                format = effectiveFormat,
                naming = naming,
                safeMarginRatio = manifest.safeMarginRatio.coerceIn(0f, 0.2f),
                pieces = validatedRefs
            )
        )
    }

    private fun prepareManifestBoardTheme(
        rootDir: File,
        preparedDir: File,
        skinId: String,
        manifest: BoardThemeManifest,
        warnings: MutableList<SkinValidationWarning>
    ): BoardThemeOutcome {
        fun reqColor(name: String, value: String): Long {
            return BoardTheme.parseHexColor(value)
                ?: throw SecurityValidationException(
                    SkinImportError.InvalidManifest("Invalid hex color for '$name': $value")
                )
        }

        val lightSquare = reqColor("lightSquare", manifest.lightSquare)
        val darkSquare = reqColor("darkSquare", manifest.darkSquare)
        val highlightLastMove = reqColor("highlightLastMove", manifest.highlightLastMove)
        val highlightLastMoveLight = manifest.highlightLastMoveLight?.let { reqColor("highlightLastMoveLight", it) }
        val highlightLastMoveDark = manifest.highlightLastMoveDark?.let { reqColor("highlightLastMoveDark", it) }
        val highlightSelected = reqColor("highlightSelected", manifest.highlightSelected)
        val highlightCheck = reqColor("highlightCheck", manifest.highlightCheck)
        val highlightPremove = reqColor("highlightPremove", manifest.highlightPremove)
        val coordinateLight = reqColor("coordinateLight", manifest.coordinateLight)
        val coordinateDark = reqColor("coordinateDark", manifest.coordinateDark)
        val moveDot = manifest.moveDot?.let { reqColor("moveDot", it) } ?: BuiltInSkins.DEFAULT_MOVE_DOT_ARGB
        val captureRing = manifest.captureRing?.let { reqColor("captureRing", it) } ?: BuiltInSkins.DEFAULT_CAPTURE_RING_ARGB
        val arrowBest = manifest.arrowBest?.let { reqColor("arrowBest", it) } ?: BuiltInSkins.DEFAULT_ARROW_BEST_ARGB
        val arrowThreat = manifest.arrowThreat?.let { reqColor("arrowThreat", it) } ?: BuiltInSkins.DEFAULT_ARROW_THREAT_ARGB
        val arrowUser = manifest.arrowUser?.let { reqColor("arrowUser", it) } ?: BuiltInSkins.DEFAULT_ARROW_USER_ARGB
        val boardBorder = manifest.boardBorder?.let { reqColor("boardBorder", it) } ?: darkenArgb(darkSquare, 0.55f)

        val texturesSpec = manifest.textures?.let { tex ->
            when (tex.mode.lowercase(Locale.ROOT)) {
                "none" -> BoardTextureSpec(BoardTextureMode.NONE)
                "full_board" -> {
                    val boardRel = tex.board
                        ?: return BoardThemeOutcome.Error(
                            SkinImportError.InvalidManifest("textures.board is required for full_board mode")
                        )
                    val src = SafeZipExtractor.validateManifestRelativePath(boardRel, rootDir)
                    val info = AssetValidator.validateRasterFile(src, kind = ImageKind.FULL_BOARD)
                    val boardDir = File(preparedDir, "board").apply { mkdirs() }
                    val dest = File(boardDir, "board.${info.format.extension}")
                    src.copyTo(dest, overwrite = true)
                    BoardTextureSpec(
                        mode = BoardTextureMode.FULL_BOARD,
                        fullBoard = AssetRef.LocalFile(dest.absolutePath)
                    )
                }
                "tile_pair" -> {
                    val lightRel = tex.light
                    val darkRel = tex.dark
                    if (lightRel == null || darkRel == null) {
                        warnings.add(SkinValidationWarning.INCOMPLETE_BOARD_TEXTURE)
                        BoardTextureSpec(BoardTextureMode.NONE)
                    } else {
                        val lightSrc = SafeZipExtractor.validateManifestRelativePath(lightRel, rootDir)
                        val darkSrc = SafeZipExtractor.validateManifestRelativePath(darkRel, rootDir)
                        val lightInfo = AssetValidator.validateRasterFile(lightSrc, kind = ImageKind.TILE)
                        val darkInfo = AssetValidator.validateRasterFile(darkSrc, kind = ImageKind.TILE)
                        val boardDir = File(preparedDir, "board").apply { mkdirs() }
                        val lightDest = File(boardDir, "light.${lightInfo.format.extension}")
                        val darkDest = File(boardDir, "dark.${darkInfo.format.extension}")
                        lightSrc.copyTo(lightDest, overwrite = true)
                        darkSrc.copyTo(darkDest, overwrite = true)
                        BoardTextureSpec(
                            mode = BoardTextureMode.TILE_PAIR,
                            lightTile = AssetRef.LocalFile(lightDest.absolutePath),
                            darkTile = AssetRef.LocalFile(darkDest.absolutePath)
                        )
                    }
                }
                else -> return BoardThemeOutcome.Error(
                    SkinImportError.InvalidManifest("Unknown board texture mode: ${tex.mode}")
                )
            }
        } ?: BoardTextureSpec(BoardTextureMode.NONE)

        return BoardThemeOutcome.Ok(
            BoardTheme(
                id = skinId,
                name = sanitizeText(manifest.name ?: skinId, 48).ifBlank { skinId },
                lightSquareArgb = lightSquare,
                darkSquareArgb = darkSquare,
                highlightLastMoveArgb = highlightLastMove,
                highlightLastMoveLightArgb = highlightLastMoveLight,
                highlightLastMoveDarkArgb = highlightLastMoveDark,
                highlightSelectedArgb = highlightSelected,
                highlightCheckArgb = highlightCheck,
                highlightPremoveArgb = highlightPremove,
                coordinateLightArgb = coordinateLight,
                coordinateDarkArgb = coordinateDark,
                moveDotArgb = moveDot,
                captureRingArgb = captureRing,
                arrowBestArgb = arrowBest,
                arrowThreatArgb = arrowThreat,
                arrowUserArgb = arrowUser,
                boardBorderArgb = boardBorder,
                textures = texturesSpec
            )
        )
    }

    private fun prepareManifestSoundPack(
        rootDir: File,
        preparedDir: File,
        skinId: String,
        manifest: SoundPackManifest,
        warnings: MutableList<SkinValidationWarning>
    ): SoundPackOutcome {
        val rawFiles = HashMap<SoundEvent, File>()
        if (manifest.files != null) {
            for ((key, rel) in manifest.files) {
                val event = SoundEvent.fromFileKey(key)
                    ?: return SoundPackOutcome.Error(
                        SkinImportError.InvalidManifest("Unknown sound event key: $key")
                    )
                val baseDir = SafeZipExtractor.validateEntryPath(manifest.directory, rootDir)
                val direct = SafeZipExtractor.validateManifestRelativePath(rel, rootDir)
                val resolved = if (direct.exists()) {
                    direct
                } else {
                    SafeZipExtractor.validateManifestRelativePath(rel, baseDir)
                }
                if (!resolved.exists() || !resolved.isFile) {
                    return SoundPackOutcome.Error(
                        SkinImportError.InvalidAudio(rel, "Declared sound file not found")
                    )
                }
                rawFiles[event] = resolved
            }
        } else {
            val dir = SafeZipExtractor.validateEntryPath(manifest.directory, rootDir)
            if (!dir.exists() || !dir.isDirectory) {
                return SoundPackOutcome.Error(
                    SkinImportError.IncompleteAssetSet("Sound directory not found: ${manifest.directory}")
                )
            }
            rawFiles.putAll(scanSoundDirectory(dir))
        }

        val pack = buildValidatedSoundPack(
            preparedDir = preparedDir,
            skinId = skinId,
            volumeGain = manifest.volumeGain.coerceIn(0.25f, 2.0f),
            rawFiles = rawFiles,
            warnings = warnings
        )
        return SoundPackOutcome.Ok(pack)
    }

    private fun prepareHeuristically(
        rootDir: File,
        preparedDir: File,
        displayName: String?,
        options: SkinImportOptions
    ): PreparedSkinOutcome {
        val warnings = ArrayList<SkinValidationWarning>()
        preparedDir.mkdirs()

        val rawBaseName = displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            ?: "imported-skin"
        val normalizedId = options.preferredId ?: slugifySkinId(rawBaseName)
        val skinId = if (AssetValidator.isReservedSkinId(normalizedId)) {
            "custom-${normalizedId.take(48)}"
        } else {
            normalizedId
        }
        if (!AssetValidator.isValidSkinId(skinId)) {
            return PreparedSkinOutcome.Error(
                SkinImportError.InvalidManifest("Cannot derive valid skin id from '$rawBaseName'")
            )
        }

        // 1. Scan piece set directories
        val bestPieceCandidate = findBestPieceCandidate(rootDir)
        if (bestPieceCandidate?.collision != null) {
            return PreparedSkinOutcome.Error(SkinImportError.CaseCollision(bestPieceCandidate.collision))
        }

        val pieceSetSpec = if (bestPieceCandidate != null && bestPieceCandidate.pieces.size == PieceCode.ALL.size) {
            val piecesOutDir = File(preparedDir, "pieces").apply { mkdirs() }
            val validatedRefs = LinkedHashMap<PieceCode, PieceAssetRef>()
            val formatsUsed = HashSet<PieceFormat>()
            for (code in PieceCode.ALL) {
                val src = bestPieceCandidate.pieces.getValue(code)
                val format = PieceFormat.fromExtension(src.extension) ?: continue
                validatePieceFile(src, format)
                formatsUsed.add(format)
                val dest = File(piecesOutDir, "${code.chessComName}.${format.extension}")
                src.copyTo(dest, overwrite = true)
                validatedRefs[code] = PieceAssetRef(
                    code = code,
                    format = format,
                    ref = AssetRef.LocalFile(dest.absolutePath)
                )
            }
            if (formatsUsed.size > 1) {
                warnings.add(SkinValidationWarning.MIXED_PIECE_FORMATS)
            }
            PieceSetSpec(
                id = skinId,
                format = if (formatsUsed.size == 1) formatsUsed.first() else PieceFormat.MIXED,
                naming = bestPieceCandidate.scheme,
                safeMarginRatio = 0.0f,
                pieces = validatedRefs
            )
        } else {
            if (bestPieceCandidate != null && bestPieceCandidate.pieces.isNotEmpty()) {
                warnings.add(SkinValidationWarning.INCOMPLETE_PIECE_SET)
            }
            null
        }

        // 2. Scan board textures
        val boardTheme = scanBoardTextures(rootDir, preparedDir, skinId, rawBaseName, warnings)

        // 3. Scan sounds
        val rawSounds = findBestSoundFiles(rootDir)
        val soundPack = if (rawSounds.isNotEmpty()) {
            buildValidatedSoundPack(
                preparedDir = preparedDir,
                skinId = skinId,
                volumeGain = 1.0f,
                rawFiles = rawSounds,
                warnings = warnings
            )
        } else {
            null
        }

        if (pieceSetSpec == null && boardTheme == null && soundPack == null) {
            return PreparedSkinOutcome.Error(
                SkinImportError.IncompleteAssetSet(
                    "Archive contains no complete piece set (12 pieces), valid board texture, or sound files"
                )
            )
        }

        warnings.add(SkinValidationWarning.MISSING_LICENSE_NOTE)
        val skinPack = SkinPack(
            id = skinId,
            schemaVersion = 1,
            name = sanitizeText(rawBaseName, 64).ifBlank { skinId },
            author = "Local Import",
            version = "1.0.0",
            description = "",
            licenseNote = "Source not specified. Imported locally by user.",
            source = SkinSource.IMPORTED_HEURISTIC,
            revision = System.currentTimeMillis(),
            pieceSet = pieceSetSpec,
            boardTheme = boardTheme,
            soundPack = soundPack,
            report = SkinValidationReport(
                warnings = warnings.distinct(),
                hadManifest = false
            )
        )
        return PreparedSkinOutcome.Ready(skinPack)
    }

    private fun validatePieceFile(file: File, format: PieceFormat) {
        when (format) {
            PieceFormat.SVG -> {
                SvgSanitizer.validate(file)
                try {
                    val svg = FileInputStream(file).use { SVG.getFromInputStream(it) }
                    val hasViewBox = svg.documentViewBox != null &&
                        svg.documentViewBox.width() > 0f &&
                        svg.documentViewBox.height() > 0f
                    val hasSize = svg.documentWidth > 0f && svg.documentHeight > 0f
                    if (!hasViewBox && !hasSize) {
                        throw SecurityValidationException(
                            SkinImportError.UnsafeSvg(file.name, "SVG missing valid viewBox or dimensions")
                        )
                    }
                } catch (e: SecurityValidationException) {
                    throw e
                } catch (e: Exception) {
                    throw SecurityValidationException(
                        SkinImportError.UnsafeSvg(file.name, "SVG failed AndroidSVG verification: ${e.message}")
                    )
                }
            }
            PieceFormat.PNG, PieceFormat.WEBP -> {
                AssetValidator.validateRasterFile(file, expectedFormat = format, kind = ImageKind.PIECE)
            }
            PieceFormat.MIXED -> Unit
        }
    }

    private fun buildValidatedSoundPack(
        preparedDir: File,
        skinId: String,
        volumeGain: Float,
        rawFiles: Map<SoundEvent, File>,
        warnings: MutableList<SkinValidationWarning>
    ): SoundPack {
        val soundsOutDir = File(preparedDir, "sounds").apply { mkdirs() }
        val copiedFiles = HashMap<SoundEvent, Pair<AudioFormat, File>>()

        for ((event, src) in rawFiles) {
            val info = AssetValidator.validateAudioFile(src, event)
            warnings.addAll(info.warnings)
            val dest = File(soundsOutDir, "${event.fileKey}.${info.format.extension}")
            src.copyTo(dest, overwrite = true)
            copiedFiles[event] = info.format to dest
        }

        val resolvedSounds = LinkedHashMap<SoundEvent, SoundAssetRef>()
        var missingOptional = false
        var usedFallback = false

        for (event in SoundEvent.entries) {
            val direct = copiedFiles[event]
            if (direct != null) {
                resolvedSounds[event] = SoundAssetRef(
                    event = event,
                    resolvedFrom = event,
                    format = direct.first,
                    ref = AssetRef.LocalFile(direct.second.absolutePath)
                )
            } else {
                missingOptional = true
                val fallbackEvent = event.fallbackEvents.firstOrNull { copiedFiles.containsKey(it) }
                if (fallbackEvent != null) {
                    usedFallback = true
                    val fb = copiedFiles.getValue(fallbackEvent)
                    resolvedSounds[event] = SoundAssetRef(
                        event = event,
                        resolvedFrom = fallbackEvent,
                        format = fb.first,
                        ref = AssetRef.LocalFile(fb.second.absolutePath)
                    )
                }
            }
        }

        if (missingOptional) warnings.add(SkinValidationWarning.MISSING_OPTIONAL_SOUNDS)
        if (usedFallback) warnings.add(SkinValidationWarning.FALLBACK_SOUND_APPLIED)

        return SoundPack(
            id = skinId,
            volumeGain = volumeGain,
            sounds = resolvedSounds
        )
    }

    private fun findBestPieceCandidate(rootDir: File): PieceScanResult? {
        val candidates = ArrayList<Pair<Int, PieceScanResult>>()
        rootDir.walkTopDown()
            .maxDepth(SkinSecurityLimits.MAX_DEPTH)
            .filter { it.isDirectory && !isIgnoredEntry(it) }
            .forEach { dir ->
                val depth = dir.relativeTo(rootDir).path
                    .split(File.separator)
                    .count { it.isNotEmpty() && it != "." }
                val res = scanPieceDirectory(dir, preferredScheme = null, allowMixed = true)
                if (res.pieces.isNotEmpty() || res.collision != null) {
                    var score = 0
                    if (res.pieces.size == PieceCode.ALL.size) score += 100
                    val extensions = res.pieces.values.map { it.extension.lowercase(Locale.ROOT) }.toSet()
                    if (extensions.size == 1) {
                        score += 25
                        score += when (extensions.first()) {
                            "svg" -> 30
                            "webp" -> 20
                            "png" -> 10
                            else -> 0
                        }
                    }
                    val folderName = dir.name.lowercase(Locale.ROOT)
                    if (folderName in PREFERRED_PIECE_DIR_NAMES) score += 15
                    if (res.exactCaseMatch) score += 20
                    score -= 2 * depth
                    candidates.add(score to res)
                }
            }

        return candidates.maxByOrNull { it.first }?.second
    }

    private fun scanPieceDirectory(
        dir: File,
        preferredScheme: PieceNamingScheme?,
        allowMixed: Boolean
    ): PieceScanResult {
        val files = dir.listFiles { f ->
            f.isFile && !isIgnoredEntry(f) && PieceFormat.fromExtension(f.extension) != null
        } ?: return PieceScanResult(emptyMap(), PieceNamingScheme.CHESS_COM, false, null)

        val chessComHits = HashMap<Pair<PieceCode, PieceFormat>, MutableList<File>>()
        val lichessHits = HashMap<Pair<PieceCode, PieceFormat>, MutableList<File>>()
        val fallbackHits = HashMap<Pair<PieceCode, PieceFormat>, MutableList<File>>()

        for (file in files) {
            val baseName = file.nameWithoutExtension
            val format = PieceFormat.fromExtension(file.extension) ?: continue

            val cc = PieceCode.fromExactChessCom(baseName)
            val li = PieceCode.fromExactLichess(baseName)
            val fb = PieceCode.fromExtendedAlias(baseName)

            if (cc != null) chessComHits.getOrPut(cc to format) { ArrayList() }.add(file)
            if (li != null) lichessHits.getOrPut(li to format) { ArrayList() }.add(file)
            if (fb != null) fallbackHits.getOrPut(fb to format) { ArrayList() }.add(file)
        }

        // Detect case collision where two different files map to the same (PieceCode, extension).
        if (preferredScheme == null) {
            val lowerCollisions = files.groupBy {
                val code = PieceCode.fromExtendedAlias(it.nameWithoutExtension)
                val fmt = PieceFormat.fromExtension(it.extension)
                if (code != null && fmt != null) code to fmt else null
            }.filterKeys { it != null }.entries.firstOrNull { it.value.size > 1 }
            if (lowerCollisions != null) {
                val names = lowerCollisions.value.joinToString(", ") { it.name }
                return PieceScanResult(
                    pieces = emptyMap(),
                    scheme = PieceNamingScheme.CUSTOM,
                    exactCaseMatch = false,
                    collision = "Conflicting piece filenames for same piece/format: $names"
                )
            }
        }

        val (chosenMap, scheme, exact) = when {
            preferredScheme == PieceNamingScheme.CHESS_COM -> Triple(chessComHits, PieceNamingScheme.CHESS_COM, true)
            preferredScheme == PieceNamingScheme.LICHESS -> Triple(lichessHits, PieceNamingScheme.LICHESS, true)
            chessComHits.map { it.key.first }.toSet().size >= lichessHits.map { it.key.first }.toSet().size &&
                chessComHits.isNotEmpty() -> Triple(chessComHits, PieceNamingScheme.CHESS_COM, true)
            lichessHits.isNotEmpty() -> Triple(lichessHits, PieceNamingScheme.LICHESS, true)
            else -> Triple(fallbackHits, PieceNamingScheme.CUSTOM, false)
        }

        // Check collisions inside the chosen scheme map.
        val schemeCollision = chosenMap.entries.firstOrNull { it.value.size > 1 }
        if (schemeCollision != null) {
            val names = schemeCollision.value.joinToString(", ") { it.name }
            return PieceScanResult(emptyMap(), scheme, exact, "Duplicate piece files: $names")
        }

        val byCode = HashMap<PieceCode, File>()
        val byFormatOrder = PieceFormat.entries.filter { it != PieceFormat.MIXED }.sortedByDescending { it.priority }

        if (!allowMixed) {
            // Require a single uniform format.
            for (fmt in byFormatOrder) {
                val candidates = chosenMap.filterKeys { it.second == fmt }
                if (candidates.size == PieceCode.ALL.size) {
                    candidates.forEach { (key, list) -> byCode[key.first] = list.first() }
                    return PieceScanResult(byCode, scheme, exact, null)
                }
            }
        }

        // Try uniform format first, then mixed by priority.
        for (fmt in byFormatOrder) {
            val candidates = chosenMap.filterKeys { it.second == fmt }
            if (candidates.size == PieceCode.ALL.size) {
                candidates.forEach { (key, list) -> byCode[key.first] = list.first() }
                return PieceScanResult(byCode, scheme, exact, null)
            }
        }

        for (code in PieceCode.ALL) {
            for (fmt in byFormatOrder) {
                val file = chosenMap[code to fmt]?.firstOrNull()
                if (file != null) {
                    byCode[code] = file
                    break
                }
            }
        }

        return PieceScanResult(byCode, scheme, exact, null)
    }

    private fun scanBoardTextures(
        rootDir: File,
        preparedDir: File,
        skinId: String,
        displayName: String,
        warnings: MutableList<SkinValidationWarning>
    ): BoardTheme? {
        val candidateDirs = buildList {
            add(rootDir)
            listOf("board", "boards", "theme", "textures").forEach { name ->
                val child = File(rootDir, name)
                if (child.exists() && child.isDirectory) add(child)
            }
        }

        var fullBoardFile: File? = null
        var lightTileFile: File? = null
        var darkTileFile: File? = null

        for (dir in candidateDirs) {
            val files = dir.listFiles { f ->
                f.isFile && !isIgnoredEntry(f) &&
                    f.extension.lowercase(Locale.ROOT) in setOf("webp", "png")
            } ?: continue

            if (fullBoardFile == null) {
                fullBoardFile = files
                    .filter { it.nameWithoutExtension.equals("board", ignoreCase = true) }
                    .maxByOrNull { PieceFormat.fromExtension(it.extension)?.priority ?: 0 }
            }
            if (lightTileFile == null) {
                lightTileFile = files
                    .filter { it.nameWithoutExtension.equals("light", ignoreCase = true) }
                    .maxByOrNull { PieceFormat.fromExtension(it.extension)?.priority ?: 0 }
            }
            if (darkTileFile == null) {
                darkTileFile = files
                    .filter { it.nameWithoutExtension.equals("dark", ignoreCase = true) }
                    .maxByOrNull { PieceFormat.fromExtension(it.extension)?.priority ?: 0 }
            }
        }

        val textureSpec = when {
            fullBoardFile != null -> {
                val info = AssetValidator.validateRasterFile(fullBoardFile, kind = ImageKind.FULL_BOARD)
                val boardDir = File(preparedDir, "board").apply { mkdirs() }
                val dest = File(boardDir, "board.${info.format.extension}")
                fullBoardFile.copyTo(dest, overwrite = true)
                BoardTextureSpec(
                    mode = BoardTextureMode.FULL_BOARD,
                    fullBoard = AssetRef.LocalFile(dest.absolutePath)
                )
            }
            lightTileFile != null && darkTileFile != null -> {
                val lightInfo = AssetValidator.validateRasterFile(lightTileFile, kind = ImageKind.TILE)
                val darkInfo = AssetValidator.validateRasterFile(darkTileFile, kind = ImageKind.TILE)
                val boardDir = File(preparedDir, "board").apply { mkdirs() }
                val lightDest = File(boardDir, "light.${lightInfo.format.extension}")
                val darkDest = File(boardDir, "dark.${darkInfo.format.extension}")
                lightTileFile.copyTo(lightDest, overwrite = true)
                darkTileFile.copyTo(darkDest, overwrite = true)
                BoardTextureSpec(
                    mode = BoardTextureMode.TILE_PAIR,
                    lightTile = AssetRef.LocalFile(lightDest.absolutePath),
                    darkTile = AssetRef.LocalFile(darkDest.absolutePath)
                )
            }
            lightTileFile != null || darkTileFile != null -> {
                warnings.add(SkinValidationWarning.INCOMPLETE_BOARD_TEXTURE)
                return null
            }
            else -> return null
        }

        warnings.add(SkinValidationWarning.AUTO_DERIVED_BOARD_COLORS)
        return BuiltInSkins.walnutDark.copy(
            id = skinId,
            name = sanitizeText(displayName, 48).ifBlank { skinId },
            textures = textureSpec
        )
    }

    private fun findBestSoundFiles(rootDir: File): Map<SoundEvent, File> {
        val prioritized = ArrayList<File>()
        val priorityNames = listOf("sounds", "sound", "sfx", "audio", "standard")
        priorityNames.forEach { name ->
            val dir = File(rootDir, name)
            if (dir.exists() && dir.isDirectory) prioritized.add(dir)
        }
        prioritized.add(rootDir)

        rootDir.walkTopDown()
            .maxDepth(4)
            .filter { it.isDirectory && !isIgnoredEntry(it) && it !in prioritized }
            .forEach { prioritized.add(it) }

        val best = HashMap<SoundEvent, Pair<Int, File>>()
        for (dir in prioritized) {
            val found = scanSoundDirectory(dir)
            for ((event, file) in found) {
                val priority = AudioFormat.fromExtension(file.extension)?.priority ?: 0
                val current = best[event]
                if (current == null || priority > current.first) {
                    best[event] = priority to file
                }
            }
        }
        return best.mapValues { it.value.second }
    }

    private fun scanSoundDirectory(dir: File): Map<SoundEvent, File> {
        val files = dir.listFiles { f ->
            f.isFile && !isIgnoredEntry(f) && AudioFormat.fromExtension(f.extension) != null
        } ?: return emptyMap()

        val result = HashMap<SoundEvent, Pair<Int, File>>()
        for (file in files) {
            val event = SoundEvent.fromHeuristicName(file.nameWithoutExtension) ?: continue
            val priority = AudioFormat.fromExtension(file.extension)?.priority ?: 0
            val existing = result[event]
            if (existing == null || priority > existing.first) {
                result[event] = priority to file
            }
        }
        return result.mapValues { it.value.second }
    }

    private fun rewriteAssetPaths(skin: SkinPack, preparedDir: File, targetDir: File): SkinPack {
        val fromPrefix = preparedDir.absolutePath
        val toPrefix = targetDir.absolutePath

        fun remap(ref: AssetRef): AssetRef = when (ref) {
            is AssetRef.BundledAsset -> ref
            is AssetRef.LocalFile -> AssetRef.LocalFile(
                if (ref.absolutePath.startsWith(fromPrefix)) {
                    toPrefix + ref.absolutePath.removePrefix(fromPrefix)
                } else {
                    ref.absolutePath
                }
            )
        }

        val pieceSet = skin.pieceSet?.let { ps ->
            ps.copy(pieces = ps.pieces.mapValues { (_, v) -> v.copy(ref = remap(v.ref)) })
        }
        val boardTheme = skin.boardTheme?.let { bt ->
            bt.copy(
                textures = bt.textures.copy(
                    fullBoard = bt.textures.fullBoard?.let(::remap),
                    lightTile = bt.textures.lightTile?.let(::remap),
                    darkTile = bt.textures.darkTile?.let(::remap)
                )
            )
        }
        val soundPack = skin.soundPack?.let { sp ->
            sp.copy(sounds = sp.sounds.mapValues { (_, v) -> v.copy(ref = remap(v.ref)) })
        }
        return skin.copy(pieceSet = pieceSet, boardTheme = boardTheme, soundPack = soundPack)
    }

    private fun slugifySkinId(raw: String): String {
        val slug = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-', '_')
            .take(56)
        return when {
            slug.length >= 3 -> slug.trimEnd('-', '_').padEnd(3, '0')
            else -> "skin-${UUID.randomUUID().toString().take(8)}"
        }
    }

    private fun sanitizeText(raw: String, maxLength: Int): String {
        val cleaned = raw.filter { it.code >= 0x20 && it.code != 0x7F }.trim()
        return cleaned.take(maxLength)
    }

    private fun darkenArgb(argb: Long, factor: Float): Long {
        val a = (argb ushr 24) and 0xFF
        val r = (((argb ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((argb ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((argb and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (a shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    }

    private data class UriMetadata(val displayName: String?, val sizeBytes: Long?)

    private data class PieceScanResult(
        val pieces: Map<PieceCode, File>,
        val scheme: PieceNamingScheme,
        val exactCaseMatch: Boolean,
        val collision: String?
    )

    private sealed interface PreparedSkinOutcome {
        data class Ready(val skinPack: SkinPack) : PreparedSkinOutcome
        data class Error(val error: SkinImportError) : PreparedSkinOutcome
    }

    private sealed interface PieceSetOutcome {
        data class Ok(val pieceSet: PieceSetSpec) : PieceSetOutcome
        data class Error(val error: SkinImportError) : PieceSetOutcome
    }

    private sealed interface BoardThemeOutcome {
        data class Ok(val theme: BoardTheme) : BoardThemeOutcome
        data class Error(val error: SkinImportError) : BoardThemeOutcome
    }

    private sealed interface SoundPackOutcome {
        data class Ok(val soundPack: SoundPack) : SoundPackOutcome
        data class Error(val error: SkinImportError) : SoundPackOutcome
    }

    companion object {
        const val MANIFEST_FILE_NAME: String = "catchess-skin.json"
        const val RESOLVED_MANIFEST_FILE_NAME: String = "manifest.resolved.json"
        private const val IMPORT_TIMEOUT_MS: Long = 30_000L

        private val PREFERRED_PIECE_DIR_NAMES = setOf(
            "pieces", "piece", "set", "neo", "cburnett", "merida", "alpha", "staunton"
        )
    }
}
