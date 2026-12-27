package ru.chezok.catchess.core.skins

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.io.StringReader
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory
import kotlin.math.max

class SecurityValidationException(val error: SkinImportError) : Exception(error.toString())

object SkinSecurityLimits {
    const val MAX_ZIP_BYTES: Long = 30L * 1024L * 1024L
    const val MAX_ENTRIES: Int = 256
    const val MAX_DEPTH: Int = 6
    const val MAX_TOTAL_UNPACKED_BYTES: Long = 50L * 1024L * 1024L
    const val MAX_SINGLE_FILE_BYTES: Long = 10L * 1024L * 1024L
    const val MAX_SVG_BYTES: Long = 2L * 1024L * 1024L
    const val MAX_AUDIO_BYTES: Long = 2L * 1024L * 1024L
    const val MAX_AUDIO_PACK_BYTES: Long = 10L * 1024L * 1024L
    const val MAX_MANIFEST_BYTES: Long = 256L * 1024L

    const val MAX_COMPRESSION_RATIO: Double = 100.0
    const val RATIO_CHECK_MIN_FILE_BYTES: Long = 256L * 1024L
    const val RATIO_CHECK_MIN_TOTAL_BYTES: Long = 1024L * 1024L

    const val MAX_SVG_ELEMENTS: Int = 5_000
    const val MAX_SVG_DEPTH: Int = 32
    const val MAX_SVG_ATTRS: Int = 64
    const val MAX_SVG_ATTR_LENGTH: Int = 128 * 1024
    const val MAX_STYLE_BLOCK_LENGTH: Int = 64 * 1024

    const val MAX_PIECE_DIMENSION: Int = 2048
    const val MIN_PIECE_DIMENSION: Int = 16
    const val MAX_PIECE_ASPECT_RATIO: Float = 2.5f

    const val MAX_BOARD_DIMENSION: Int = 4096
    const val MIN_BOARD_DIMENSION: Int = 128
    const val MAX_BOARD_ASPECT_RATIO: Float = 1.2f

    const val MAX_TILE_DIMENSION: Int = 1024
    const val MIN_TILE_DIMENSION: Int = 16
    const val MAX_TILE_ASPECT_RATIO: Float = 1.5f

    const val MIN_AUDIO_DURATION_MS: Long = 15L
    const val MAX_SFX_DURATION_MS: Long = 5_000L
    const val MAX_GAME_EVENT_DURATION_MS: Long = 10_000L
    const val MAX_SOUNDPOOL_PCM_BYTES_WARNING: Long = 950L * 1024L

    val SKIN_ID_REGEX: Regex = Regex("^[a-z0-9][a-z0-9_-]{1,62}[a-z0-9]$")
    val WINDOWS_DRIVE_REGEX: Regex = Regex("^[A-Za-z]:.*")
}

data class ExtractedArchiveInfo(
    val extractedFiles: List<File>,
    val entryCount: Int,
    val totalCompressedBytes: Long,
    val totalUnpackedBytes: Long
)

/**
 * Hardened ZIP extractor enforcing anti-Zip-Slip and anti-Zip-Bomb invariants
 * based on actually read bytes rather than untrusted ZIP header sizes.
 */
object SafeZipExtractor {
    private const val BUFFER_SIZE = 8192

    fun isZipMagic(header: ByteArray, length: Int): Boolean {
        if (length < 4) return false
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        if (b0 != 0x50 || b1 != 0x4B) return false
        return (b2 == 0x03 && b3 == 0x04) ||
            (b2 == 0x05 && b3 == 0x06) ||
            (b2 == 0x07 && b3 == 0x08)
    }

    /**
     * Validates a raw ZIP entry path and resolves it strictly inside [stagingDir].
     */
    fun validateEntryPath(rawName: String, stagingDir: File): File {
        if (rawName.isEmpty()) {
            throw SecurityValidationException(SkinImportError.ZipSlipDetected(rawName))
        }
        for (ch in rawName) {
            if (ch == '\u0000' || ch.code < 0x20) {
                throw SecurityValidationException(SkinImportError.ZipSlipDetected(rawName))
            }
        }

        val normalized = rawName.replace('\\', '/')
        if (normalized.startsWith("/") || SkinSecurityLimits.WINDOWS_DRIVE_REGEX.matches(normalized)) {
            throw SecurityValidationException(SkinImportError.ZipSlipDetected(rawName))
        }

        val segments = normalized.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) {
            throw SecurityValidationException(SkinImportError.ZipSlipDetected(rawName))
        }
        if (segments.size > SkinSecurityLimits.MAX_DEPTH) {
            throw SecurityValidationException(
                SkinImportError.ZipBombDetected("Path nesting depth exceeds ${SkinSecurityLimits.MAX_DEPTH}")
            )
        }

        val safeRelative = segments.joinToString(File.separator)
        val dest = if (safeRelative.isEmpty()) stagingDir else File(stagingDir, safeRelative)
        val canonicalStaging = stagingDir.canonicalPath.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        val canonicalDest = dest.canonicalPath
        if (safeRelative.isNotEmpty() && !canonicalDest.startsWith(canonicalStaging)) {
            throw SecurityValidationException(SkinImportError.ZipSlipDetected(rawName))
        }
        if (safeRelative.isEmpty() && canonicalDest != stagingDir.canonicalPath) {
            throw SecurityValidationException(SkinImportError.ZipSlipDetected(rawName))
        }
        return dest
    }

    /**
     * Validates a relative path declared inside `catchess-skin.json` and resolves it
     * strictly within [rootDir].
     */
    fun validateManifestRelativePath(relativePath: String, rootDir: File): File {
        val dest = validateEntryPath(relativePath, rootDir)
        if (dest.canonicalPath == rootDir.canonicalPath) {
            throw SecurityValidationException(
                SkinImportError.InvalidManifest("Relative path must point to a file: $relativePath")
            )
        }
        return dest
    }

    fun extract(
        inputStream: InputStream,
        stagingDir: File,
        reportedZipSizeBytes: Long? = null,
        onTick: (() -> Unit)? = null
    ): ExtractedArchiveInfo {
        if (reportedZipSizeBytes != null && reportedZipSizeBytes > SkinSecurityLimits.MAX_ZIP_BYTES) {
            throw SecurityValidationException(
                SkinImportError.ZipBombDetected("Archive size exceeds 30 MB limit")
            )
        }

        if (!stagingDir.exists() && !stagingDir.mkdirs()) {
            throw SecurityValidationException(
                SkinImportError.IoFailure("Cannot create staging directory: ${stagingDir.name}")
            )
        }

        val pushback = PushbackInputStream(inputStream, 4)
        val header = ByteArray(4)
        val headerRead = readUpTo(pushback, header)
        if (!isZipMagic(header, headerRead)) {
            throw SecurityValidationException(
                SkinImportError.InvalidManifest("Input stream is not a valid ZIP archive")
            )
        }
        if (headerRead > 0) {
            pushback.unread(header, 0, headerRead)
        }

        val countingIn = CountingInputStream(pushback, SkinSecurityLimits.MAX_ZIP_BYTES)
        val extractedFiles = ArrayList<File>()
        var entryCount = 0
        var totalUnpackedBytes = 0L
        var totalAudioBytes = 0L
        val buffer = ByteArray(BUFFER_SIZE)

        ZipInputStream(countingIn).use { zis ->
            while (true) {
                onTick?.invoke()
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > SkinSecurityLimits.MAX_ENTRIES) {
                    throw SecurityValidationException(
                        SkinImportError.ZipBombDetected("Archive exceeds ${SkinSecurityLimits.MAX_ENTRIES} entries")
                    )
                }

                val dest = validateEntryPath(entry.name, stagingDir)
                if (entry.isDirectory) {
                    if (dest.canonicalPath != stagingDir.canonicalPath) {
                        ensureNoSymlink(dest, stagingDir)
                        dest.mkdirs()
                    }
                    zis.closeEntry()
                    continue
                }

                if (dest.canonicalPath == stagingDir.canonicalPath) {
                    throw SecurityValidationException(SkinImportError.ZipSlipDetected(entry.name))
                }

                val parent = dest.parentFile
                if (parent != null && !parent.exists()) {
                    ensureNoSymlink(parent, stagingDir)
                    if (!parent.mkdirs() && !parent.exists()) {
                        throw SecurityValidationException(
                            SkinImportError.IoFailure("Failed to create directory for entry: ${entry.name}")
                        )
                    }
                }
                ensureNoSymlink(dest, stagingDir)

                val ext = dest.extension.lowercase(Locale.ROOT)
                val singleFileLimit = when (ext) {
                    "svg" -> SkinSecurityLimits.MAX_SVG_BYTES
                    "ogg", "wav", "webm", "mp3" -> SkinSecurityLimits.MAX_AUDIO_BYTES
                    "json" -> SkinSecurityLimits.MAX_MANIFEST_BYTES
                    else -> SkinSecurityLimits.MAX_SINGLE_FILE_BYTES
                }

                val entryStartCompressed = countingIn.bytesRead
                var entryUnpacked = 0L

                FileOutputStream(dest).use { out ->
                    while (true) {
                        onTick?.invoke()
                        val read = zis.read(buffer)
                        if (read <= 0) break

                        entryUnpacked += read
                        totalUnpackedBytes += read

                        if (entryUnpacked > singleFileLimit) {
                            throw SecurityValidationException(
                                SkinImportError.ZipBombDetected(
                                    "File '${entry.name}' exceeds size limit ($singleFileLimit bytes)"
                                )
                            )
                        }
                        if (totalUnpackedBytes > SkinSecurityLimits.MAX_TOTAL_UNPACKED_BYTES) {
                            throw SecurityValidationException(
                                SkinImportError.ZipBombDetected("Total unpacked size exceeds 50 MB limit")
                            )
                        }

                        if (ext in AUDIO_EXTENSIONS) {
                            totalAudioBytes += read
                            if (totalAudioBytes > SkinSecurityLimits.MAX_AUDIO_PACK_BYTES) {
                                throw SecurityValidationException(
                                    SkinImportError.ZipBombDetected("Audio pack exceeds 10 MB limit")
                                )
                            }
                        }

                        if (entryUnpacked > SkinSecurityLimits.RATIO_CHECK_MIN_FILE_BYTES) {
                            val compressedDelta = max(1L, countingIn.bytesRead - entryStartCompressed)
                            val entryRatio = entryUnpacked.toDouble() / compressedDelta.toDouble()
                            if (entryRatio > SkinSecurityLimits.MAX_COMPRESSION_RATIO) {
                                throw SecurityValidationException(
                                    SkinImportError.ZipBombDetected(
                                        "Entry '${entry.name}' compression ratio exceeds 100:1"
                                    )
                                )
                            }
                        }

                        if (totalUnpackedBytes > SkinSecurityLimits.RATIO_CHECK_MIN_TOTAL_BYTES) {
                            val compressedTotal = max(1L, countingIn.bytesRead)
                            val totalRatio = totalUnpackedBytes.toDouble() / compressedTotal.toDouble()
                            if (totalRatio > SkinSecurityLimits.MAX_COMPRESSION_RATIO) {
                                throw SecurityValidationException(
                                    SkinImportError.ZipBombDetected("Archive compression ratio exceeds 100:1")
                                )
                            }
                        }

                        out.write(buffer, 0, read)
                    }
                }

                // Final post-entry ratio check using header compressed size if available
                val headerCompressed = entry.compressedSize
                if (headerCompressed > 0 && entryUnpacked > SkinSecurityLimits.RATIO_CHECK_MIN_FILE_BYTES) {
                    val ratio = entryUnpacked.toDouble() / headerCompressed.toDouble()
                    if (ratio > SkinSecurityLimits.MAX_COMPRESSION_RATIO) {
                        throw SecurityValidationException(
                            SkinImportError.ZipBombDetected(
                                "Entry '${entry.name}' compression ratio exceeds 100:1"
                            )
                        )
                    }
                }

                ensureNoSymlink(dest, stagingDir)
                extractedFiles.add(dest)
                zis.closeEntry()
            }
        }

        return ExtractedArchiveInfo(
            extractedFiles = extractedFiles,
            entryCount = entryCount,
            totalCompressedBytes = countingIn.bytesRead,
            totalUnpackedBytes = totalUnpackedBytes
        )
    }

    private fun ensureNoSymlink(target: File, stagingDir: File) {
        val canonicalStaging = stagingDir.canonicalFile.toPath()
        var current = target.toPath().toAbsolutePath().normalize()
        while (current != null && current.startsWith(canonicalStaging)) {
            if (Files.exists(current) && Files.isSymbolicLink(current)) {
                throw SecurityValidationException(SkinImportError.ZipSlipDetected(target.name))
            }
            if (current == canonicalStaging) break
            current = current.parent
        }
    }

    private fun readUpTo(input: InputStream, dest: ByteArray): Int {
        var total = 0
        while (total < dest.size) {
            val read = input.read(dest, total, dest.size - total)
            if (read <= 0) break
            total += read
        }
        return total
    }

    private val AUDIO_EXTENSIONS = setOf("ogg", "wav", "webm", "mp3")

    private class CountingInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long
    ) : InputStream() {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) {
                addBytes(1L)
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val read = delegate.read(b, off, len)
            if (read > 0) {
                addBytes(read.toLong())
            }
            return read
        }

        private fun addBytes(count: Long) {
            bytesRead += count
            if (bytesRead > maxBytes) {
                throw SecurityValidationException(
                    SkinImportError.ZipBombDetected("Archive compressed size exceeds 30 MB limit")
                )
            }
        }
    }
}

/**
 * Strict streaming SVG sanitizer blocking XXE/DTD, active scripts, foreignObject,
 * embedded/external images, event handler attributes, and external URIs.
 */
object SvgSanitizer {
    private val FORBIDDEN_ELEMENTS: Set<String> = setOf(
        "script",
        "foreignobject",
        "iframe",
        "object",
        "embed",
        "applet",
        "image",
        "feimage",
        "audio",
        "video",
        "canvas",
        "handler",
        "animate",
        "animatetransform",
        "animatemotion",
        "set"
    )

    private val URI_ATTRIBUTES: Set<String> = setOf(
        "href",
        "src",
        "action",
        "formaction"
    )

    private val LOCAL_FRAGMENT_REGEX: Regex = Regex("^#[A-Za-z_][A-Za-z0-9_.:-]*$")
    private val URL_FUNCTION_REGEX: Regex = Regex("url\\s*\\(([^)]*)\\)", RegexOption.IGNORE_CASE)
    private val FORBIDDEN_STYLE_TOKENS: List<String> = listOf(
        "@import",
        "expression(",
        "javascript:",
        "data:"
    )

    fun validate(file: File) {
        if (!file.exists() || !file.isFile) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(file.name, "SVG file does not exist")
            )
        }
        val length = file.length()
        if (length <= 0L) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(file.name, "SVG file is empty")
            )
        }
        if (length > SkinSecurityLimits.MAX_SVG_BYTES) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(file.name, "SVG file exceeds 2 MB limit")
            )
        }
        val bytes = FileInputStream(file).use { it.readBytes() }
        validate(bytes, file.name)
    }

    fun validate(inputStream: InputStream, fileName: String) {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = inputStream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > SkinSecurityLimits.MAX_SVG_BYTES) {
                throw SecurityValidationException(
                    SkinImportError.UnsafeSvg(fileName, "SVG stream exceeds 2 MB limit")
                )
            }
            out.write(buffer, 0, read)
        }
        validate(out.toByteArray(), fileName)
    }

    fun validate(bytes: ByteArray, fileName: String) {
        if (bytes.isEmpty()) {
            throw SecurityValidationException(SkinImportError.UnsafeSvg(fileName, "SVG content is empty"))
        }
        if (bytes.size.toLong() > SkinSecurityLimits.MAX_SVG_BYTES) {
            throw SecurityValidationException(SkinImportError.UnsafeSvg(fileName, "SVG exceeds 2 MB limit"))
        }

        // Pre-screen raw text for DTD/ENTITY declarations across UTF-8 and UTF-16 encodings.
        val text = decodeXmlBytes(bytes, fileName)
        if (text.contains('\u0000')) {
            throw SecurityValidationException(SkinImportError.UnsafeSvg(fileName, "SVG contains null byte"))
        }
        val upper = text.uppercase(Locale.ROOT)
        if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(fileName, "DOCTYPE and ENTITY declarations are forbidden")
            )
        }

        val factory = createHardenedSaxFactory()
        val parser = try {
            factory.newSAXParser()
        } catch (e: Exception) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(fileName, "Failed to initialize XML parser: ${e.message}")
            )
        }

        val handler = SanitizerHandler(fileName)
        try {
            val reader = parser.xmlReader
            reader.entityResolver = org.xml.sax.EntityResolver { _, _ ->
                InputSource(StringReader(""))
            }
            reader.contentHandler = handler
            reader.errorHandler = handler
            reader.parse(InputSource(ByteArrayInputStream(bytes)))
        } catch (e: SecurityValidationException) {
            throw e
        } catch (e: SAXException) {
            val nested = e.exception
            if (nested is SecurityValidationException) throw nested
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(fileName, "Malformed or unsafe SVG XML: ${e.message}")
            )
        } catch (e: Exception) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(fileName, "Failed to parse SVG: ${e.message}")
            )
        }

        if (!handler.sawRootSvg) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(fileName, "Root element must be <svg>")
            )
        }
    }

    private fun decodeXmlBytes(bytes: ByteArray, fileName: String): String {
        val charset: Charset = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> {
                return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            }
            else -> Charsets.UTF_8
        }
        return try {
            String(bytes, charset)
        } catch (e: Exception) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(fileName, "Invalid character encoding in SVG")
            )
        }
    }

    private fun createHardenedSaxFactory(): SAXParserFactory {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        factory.isValidating = false
        setFeatureSafely(factory, XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeatureSafely(factory, "http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeatureSafely(factory, "http://xml.org/sax/features/external-general-entities", false)
        setFeatureSafely(factory, "http://xml.org/sax/features/external-parameter-entities", false)
        setFeatureSafely(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        return factory
    }

    private fun setFeatureSafely(factory: SAXParserFactory, feature: String, value: Boolean) {
        try {
            factory.setFeature(feature, value)
        } catch (_: Exception) {
            // Optional parser feature not supported by the current runtime XML implementation.
        }
    }

    private fun validateStyleContent(styleValue: String, fileName: String) {
        val lower = styleValue.lowercase(Locale.ROOT)
        for (token in FORBIDDEN_STYLE_TOKENS) {
            if (lower.contains(token)) {
                throw SecurityValidationException(
                    SkinImportError.UnsafeSvg(fileName, "Forbidden CSS token '$token' in style")
                )
            }
        }
        for (match in URL_FUNCTION_REGEX.findAll(styleValue)) {
            val rawTarget = match.groupValues[1].trim().trim('\'', '"').trim()
            if (!LOCAL_FRAGMENT_REGEX.matches(rawTarget)) {
                throw SecurityValidationException(
                    SkinImportError.UnsafeSvg(fileName, "External or invalid url() reference: $rawTarget")
                )
            }
        }
    }

    private fun validateUriValue(rawValue: String, attrName: String, fileName: String) {
        val value = rawValue.trim()
        if (!LOCAL_FRAGMENT_REGEX.matches(value)) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(fileName, "Forbidden URI in '$attrName': $value")
            )
        }
    }

    private class SanitizerHandler(private val fileName: String) : DefaultHandler() {
        var sawRootSvg: Boolean = false
            private set
        private var elementCount: Int = 0
        private var currentDepth: Int = 0
        private var inStyleElement: Boolean = false
        private val styleBuffer = StringBuilder()

        override fun startElement(
            uri: String?,
            localName: String?,
            qName: String?,
            attributes: Attributes?
        ) {
            val tag = extractLocalName(localName, qName)
            if (currentDepth == 0) {
                if (tag != "svg") {
                    throw SecurityValidationException(
                        SkinImportError.UnsafeSvg(fileName, "Root element must be <svg>, found <$tag>")
                    )
                }
                sawRootSvg = true
            }

            elementCount++
            if (elementCount > SkinSecurityLimits.MAX_SVG_ELEMENTS) {
                throw SecurityValidationException(
                    SkinImportError.UnsafeSvg(fileName, "SVG element count exceeds ${SkinSecurityLimits.MAX_SVG_ELEMENTS}")
                )
            }

            currentDepth++
            if (currentDepth > SkinSecurityLimits.MAX_SVG_DEPTH) {
                throw SecurityValidationException(
                    SkinImportError.UnsafeSvg(fileName, "SVG nesting depth exceeds ${SkinSecurityLimits.MAX_SVG_DEPTH}")
                )
            }

            if (tag in FORBIDDEN_ELEMENTS) {
                throw SecurityValidationException(
                    SkinImportError.UnsafeSvg(fileName, "Forbidden element <$tag>")
                )
            }

            if (tag == "style") {
                inStyleElement = true
                styleBuffer.setLength(0)
            }

            if (attributes != null) {
                if (attributes.length > SkinSecurityLimits.MAX_SVG_ATTRS) {
                    throw SecurityValidationException(
                        SkinImportError.UnsafeSvg(fileName, "Element <$tag> has too many attributes")
                    )
                }

                for (i in 0 until attributes.length) {
                    val attrLocal = extractLocalName(attributes.getLocalName(i), attributes.getQName(i))
                    val attrQ = attributes.getQName(i)?.lowercase(Locale.ROOT).orEmpty()
                    val attrValue = attributes.getValue(i).orEmpty()

                    if (attrValue.length > SkinSecurityLimits.MAX_SVG_ATTR_LENGTH) {
                        throw SecurityValidationException(
                            SkinImportError.UnsafeSvg(fileName, "Attribute '$attrLocal' exceeds maximum length")
                        )
                    }

                    if (attrLocal.startsWith("on") || attrQ.startsWith("on")) {
                        throw SecurityValidationException(
                            SkinImportError.UnsafeSvg(fileName, "Event handler attribute '$attrQ' is forbidden")
                        )
                    }

                    if (attrLocal in URI_ATTRIBUTES || attrQ == "xlink:href") {
                        validateUriValue(attrValue, attrQ.ifEmpty { attrLocal }, fileName)
                    }

                    if (attrLocal == "style") {
                        validateStyleContent(attrValue, fileName)
                    } else if (attrValue.contains("url(", ignoreCase = true) ||
                        attrValue.contains("javascript:", ignoreCase = true) ||
                        attrValue.contains("data:", ignoreCase = true)
                    ) {
                        validateStyleContent(attrValue, fileName)
                    }
                }
            }
        }

        override fun characters(ch: CharArray?, start: Int, length: Int) {
            if (inStyleElement && ch != null && length > 0) {
                if (styleBuffer.length + length > SkinSecurityLimits.MAX_STYLE_BLOCK_LENGTH) {
                    throw SecurityValidationException(
                        SkinImportError.UnsafeSvg(fileName, "<style> block exceeds maximum size")
                    )
                }
                styleBuffer.append(ch, start, length)
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = extractLocalName(localName, qName)
            if (tag == "style" && inStyleElement) {
                validateStyleContent(styleBuffer.toString(), fileName)
                inStyleElement = false
                styleBuffer.setLength(0)
            }
            if (currentDepth > 0) {
                currentDepth--
            }
        }

        override fun fatalError(e: org.xml.sax.SAXParseException?) {
            throw SecurityValidationException(
                SkinImportError.UnsafeSvg(fileName, "Fatal XML error: ${e?.message}")
            )
        }

        private fun extractLocalName(localName: String?, qName: String?): String {
            val raw = when {
                !localName.isNullOrEmpty() -> localName
                !qName.isNullOrEmpty() -> qName.substringAfter(':')
                else -> ""
            }
            return raw.lowercase(Locale.ROOT)
        }
    }
}

enum class ImageKind(
    val minSize: Int,
    val maxSize: Int,
    val maxAspectRatio: Float
) {
    PIECE(
        minSize = SkinSecurityLimits.MIN_PIECE_DIMENSION,
        maxSize = SkinSecurityLimits.MAX_PIECE_DIMENSION,
        maxAspectRatio = SkinSecurityLimits.MAX_PIECE_ASPECT_RATIO
    ),
    FULL_BOARD(
        minSize = SkinSecurityLimits.MIN_BOARD_DIMENSION,
        maxSize = SkinSecurityLimits.MAX_BOARD_DIMENSION,
        maxAspectRatio = SkinSecurityLimits.MAX_BOARD_ASPECT_RATIO
    ),
    TILE(
        minSize = SkinSecurityLimits.MIN_TILE_DIMENSION,
        maxSize = SkinSecurityLimits.MAX_TILE_DIMENSION,
        maxAspectRatio = SkinSecurityLimits.MAX_TILE_ASPECT_RATIO
    )
}

data class ValidatedImageInfo(
    val width: Int,
    val height: Int,
    val format: PieceFormat
)

data class ValidatedAudioInfo(
    val durationMs: Long,
    val format: AudioFormat,
    val warnings: List<SkinValidationWarning>
)

/**
 * Validates raster images (magic bytes + bounds + sample decode),
 * audio files (magic bytes + metadata duration), and skin identifiers.
 */
object AssetValidator {
    private val PNG_MAGIC = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )
    private val WEBM_MAGIC = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())

    private val RESERVED_IDS = setOf(BuiltInSkins.DEFAULT_SKIN_ID)

    fun isValidSkinId(id: String): Boolean = SkinSecurityLimits.SKIN_ID_REGEX.matches(id)

    fun isReservedSkinId(id: String): Boolean = id in RESERVED_IDS || id.startsWith("builtin-")

    fun isPngMagic(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < PNG_MAGIC.size) return false
        for (i in PNG_MAGIC.indices) {
            if (bytes[i] != PNG_MAGIC[i]) return false
        }
        return true
    }

    fun isWebpMagic(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < 12) return false
        return bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
    }

    fun isOggMagic(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < 4) return false
        return bytes[0] == 'O'.code.toByte() &&
            bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
    }

    fun isWavMagic(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < 12) return false
        return bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
    }

    fun isWebmMagic(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < WEBM_MAGIC.size) return false
        for (i in WEBM_MAGIC.indices) {
            if (bytes[i] != WEBM_MAGIC[i]) return false
        }
        return true
    }

    fun isMp3Magic(bytes: ByteArray, length: Int = bytes.size): Boolean {
        if (length < 3) return false
        if (bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte()
        ) {
            return true
        }
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        return b0 == 0xFF && (b1 and 0xE0) == 0xE0
    }

    fun detectRasterFormat(header: ByteArray, length: Int = header.size): PieceFormat? = when {
        isPngMagic(header, length) -> PieceFormat.PNG
        isWebpMagic(header, length) -> PieceFormat.WEBP
        else -> null
    }

    fun detectAudioFormat(header: ByteArray, length: Int = header.size): AudioFormat? = when {
        isOggMagic(header, length) -> AudioFormat.OGG
        isWavMagic(header, length) -> AudioFormat.WAV
        isWebmMagic(header, length) -> AudioFormat.WEBM
        isMp3Magic(header, length) -> AudioFormat.MP3
        else -> null
    }

    fun readHeader(file: File, count: Int = 16): ByteArray {
        val header = ByteArray(count)
        val read = FileInputStream(file).use { it.read(header) }
        return if (read <= 0) ByteArray(0) else header.copyOf(read)
    }

    fun validateRasterFile(
        file: File,
        expectedFormat: PieceFormat? = null,
        kind: ImageKind = ImageKind.PIECE
    ): ValidatedImageInfo {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            throw SecurityValidationException(
                SkinImportError.InvalidImage(file.name, "Image file is missing or empty")
            )
        }
        if (file.length() > SkinSecurityLimits.MAX_SINGLE_FILE_BYTES) {
            throw SecurityValidationException(
                SkinImportError.InvalidImage(file.name, "Image file exceeds 10 MB limit")
            )
        }

        val header = readHeader(file, 16)
        val detected = detectRasterFormat(header)
            ?: throw SecurityValidationException(
                SkinImportError.InvalidImage(file.name, "Unrecognized image magic bytes (expected PNG or WebP)")
            )

        val extFormat = PieceFormat.fromExtension(file.extension)
        if (expectedFormat != null && expectedFormat != PieceFormat.MIXED && detected != expectedFormat) {
            throw SecurityValidationException(
                SkinImportError.InvalidImage(file.name, "Magic bytes do not match expected format ${expectedFormat.extension}")
            )
        }
        if (extFormat != null && extFormat != detected) {
            throw SecurityValidationException(
                SkinImportError.InvalidImage(file.name, "File extension .${file.extension} does not match ${detected.extension} content")
            )
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        val mime = bounds.outMimeType

        if (width <= 0 || height <= 0) {
            throw SecurityValidationException(
                SkinImportError.InvalidImage(file.name, "Failed to decode image dimensions")
            )
        }
        if (mime != "image/png" && mime != "image/webp") {
            throw SecurityValidationException(
                SkinImportError.InvalidImage(file.name, "Unsupported MIME type: $mime")
            )
        }
        if (width < kind.minSize || height < kind.minSize || width > kind.maxSize || height > kind.maxSize) {
            throw SecurityValidationException(
                SkinImportError.InvalidImage(
                    file.name,
                    "Image dimensions ${width}x${height} out of allowed range ${kind.minSize}..${kind.maxSize}"
                )
            )
        }

        val aspectRatio = max(width.toFloat() / height.toFloat(), height.toFloat() / width.toFloat())
        if (aspectRatio > kind.maxAspectRatio) {
            throw SecurityValidationException(
                SkinImportError.InvalidImage(
                    file.name,
                    "Aspect ratio $aspectRatio exceeds limit ${kind.maxAspectRatio}"
                )
            )
        }

        // Control downsampled decode to catch truncated or corrupted raster streams.
        val sampleOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(width, height, 256, 256)
        }
        val testBitmap = BitmapFactory.decodeFile(file.absolutePath, sampleOptions)
            ?: throw SecurityValidationException(
                SkinImportError.InvalidImage(file.name, "Image stream is corrupted or truncated")
            )
        testBitmap.recycle()

        return ValidatedImageInfo(width = width, height = height, format = detected)
    }

    fun validateAudioFile(file: File, event: SoundEvent): ValidatedAudioInfo {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            throw SecurityValidationException(
                SkinImportError.InvalidAudio(file.name, "Audio file is missing or empty")
            )
        }
        if (file.length() > SkinSecurityLimits.MAX_AUDIO_BYTES) {
            throw SecurityValidationException(
                SkinImportError.InvalidAudio(file.name, "Audio file exceeds 2 MB limit")
            )
        }

        val header = readHeader(file, 16)
        val detected = detectAudioFormat(header)
            ?: throw SecurityValidationException(
                SkinImportError.InvalidAudio(file.name, "Unrecognized audio magic bytes")
            )

        val extFormat = AudioFormat.fromExtension(file.extension)
        if (extFormat != null && extFormat != detected) {
            throw SecurityValidationException(
                SkinImportError.InvalidAudio(file.name, "File extension .${file.extension} does not match ${detected.extension} content")
            )
        }

        val warnings = ArrayList<SkinValidationWarning>()
        val maxDuration = if (event == SoundEvent.GAME_START || event == SoundEvent.GAME_END) {
            SkinSecurityLimits.MAX_GAME_EVENT_DURATION_MS
        } else {
            SkinSecurityLimits.MAX_SFX_DURATION_MS
        }

        val durationMs: Long
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
            if (hasAudio != "yes") {
                throw SecurityValidationException(
                    SkinImportError.InvalidAudio(file.name, "File does not contain an audio track")
                )
            }
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (durationMs < SkinSecurityLimits.MIN_AUDIO_DURATION_MS || durationMs > maxDuration) {
                throw SecurityValidationException(
                    SkinImportError.InvalidAudio(
                        file.name,
                        "Audio duration ${durationMs}ms outside allowed range ${SkinSecurityLimits.MIN_AUDIO_DURATION_MS}..${maxDuration}ms"
                    )
                )
            }

            val sampleRate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                ?.toLongOrNull() ?: 44_100L
            val estimatedPcmBytes = (durationMs * sampleRate * 2L) / 1000L
            if (estimatedPcmBytes > SkinSecurityLimits.MAX_SOUNDPOOL_PCM_BYTES_WARNING) {
                warnings.add(SkinValidationWarning.AUDIO_MAY_TRUNCATE)
            }
        } catch (e: SecurityValidationException) {
            throw e
        } catch (e: Exception) {
            throw SecurityValidationException(
                SkinImportError.InvalidAudio(file.name, "Failed to inspect audio metadata: ${e.message}")
            )
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Ignore release errors.
            }
        }

        return ValidatedAudioInfo(
            durationMs = durationMs,
            format = detected,
            warnings = warnings
        )
    }

    internal fun calculateInSampleSize(
        width: Int,
        height: Int,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            var halfHeight = height / 2
            var halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }
}
