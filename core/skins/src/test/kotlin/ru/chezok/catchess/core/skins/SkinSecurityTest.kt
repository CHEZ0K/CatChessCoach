package ru.chezok.catchess.core.skins

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkinSecurityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun zipSlip_parentTraversal_rejected() {
        val staging = tempFolder.newFolder("staging-slip-1")
        val payloads = listOf(
            "../../evil.svg",
            "pieces/../../evil.svg",
            "..\\..\\evil.svg",
            "/etc/passwd",
            "C:/windows/evil.svg",
            "pieces/evil\u0000.svg"
        )

        for (entryName in payloads) {
            val zipBytes = buildZip(listOf(entryName to "<svg viewBox=\"0 0 10 10\"/>".toByteArray()))
            val error = runExpectingSecurityError {
                SafeZipExtractor.extract(ByteArrayInputStream(zipBytes), staging)
            }
            assertTrue(
                "Expected ZipSlipDetected for '$entryName', got $error",
                error is SkinImportError.ZipSlipDetected
            )
        }
        assertFalse(File(tempFolder.root, "evil.svg").exists())
    }

    @Test
    fun zipBomb_highCompressionRatio_rejected() {
        val staging = tempFolder.newFolder("staging-bomb-ratio")
        val largeZeros = ByteArray(512 * 1024) // 512 KB zeros -> compresses far above 100:1
        val zipBytes = buildZip(listOf("pieces/wp.svg" to largeZeros))

        val error = runExpectingSecurityError {
            SafeZipExtractor.extract(ByteArrayInputStream(zipBytes), staging)
        }
        assertTrue(
            "Expected ZipBombDetected for high ratio payload, got $error",
            error is SkinImportError.ZipBombDetected
        )
    }

    @Test
    fun zipBomb_tooManyEntries_rejected() {
        val staging = tempFolder.newFolder("staging-bomb-entries")
        val entries = (0..SkinSecurityLimits.MAX_ENTRIES).map { idx ->
            "pieces/f$idx.svg" to "<svg viewBox=\"0 0 1 1\"/>".toByteArray()
        }
        val zipBytes = buildZip(entries)

        val error = runExpectingSecurityError {
            SafeZipExtractor.extract(ByteArrayInputStream(zipBytes), staging)
        }
        assertTrue(
            "Expected ZipBombDetected for > 256 entries, got $error",
            error is SkinImportError.ZipBombDetected
        )
    }

    @Test
    fun zipBomb_excessiveNestingDepth_rejected() {
        val staging = tempFolder.newFolder("staging-bomb-depth")
        val zipBytes = buildZip(
            listOf("a/b/c/d/e/f/g/wp.svg" to "<svg viewBox=\"0 0 1 1\"/>".toByteArray())
        )

        val error = runExpectingSecurityError {
            SafeZipExtractor.extract(ByteArrayInputStream(zipBytes), staging)
        }
        assertTrue(
            "Expected ZipBombDetected for nesting depth > 6, got $error",
            error is SkinImportError.ZipBombDetected
        )
    }

    @Test
    fun svg_scriptTag_rejected() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 150 150">
              <script>alert(1)</script>
              <circle cx="75" cy="75" r="40"/>
            </svg>
        """.trimIndent()
        val error = runExpectingSecurityError {
            SvgSanitizer.validate(svg.toByteArray(Charsets.UTF_8), "wp.svg")
        }
        assertTrue("Expected UnsafeSvg, got $error", error is SkinImportError.UnsafeSvg)
    }

    @Test
    fun svg_foreignObject_rejected() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 150 150">
              <foreignObject width="100" height="100"></foreignObject>
            </svg>
        """.trimIndent()
        val error = runExpectingSecurityError {
            SvgSanitizer.validate(svg.toByteArray(Charsets.UTF_8), "wp.svg")
        }
        assertTrue("Expected UnsafeSvg, got $error", error is SkinImportError.UnsafeSvg)
    }

    @Test
    fun svg_externalXlinkHref_rejected() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg"
                 xmlns:xlink="http://www.w3.org/1999/xlink"
                 viewBox="0 0 150 150">
              <use xlink:href="https://example.com/evil.svg#x"/>
            </svg>
        """.trimIndent()
        val error = runExpectingSecurityError {
            SvgSanitizer.validate(svg.toByteArray(Charsets.UTF_8), "wp.svg")
        }
        assertTrue("Expected UnsafeSvg, got $error", error is SkinImportError.UnsafeSvg)
    }

    @Test
    fun svg_imageElementAndEventHandler_rejected() {
        val imageSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 150 150">
              <image href="https://example.com/a.png" width="10" height="10"/>
            </svg>
        """.trimIndent()
        assertTrue(
            runExpectingSecurityError {
                SvgSanitizer.validate(imageSvg.toByteArray(), "img.svg")
            } is SkinImportError.UnsafeSvg
        )

        val eventSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 150 150">
              <circle cx="75" cy="75" r="30" onclick="evil()"/>
            </svg>
        """.trimIndent()
        assertTrue(
            runExpectingSecurityError {
                SvgSanitizer.validate(eventSvg.toByteArray(), "evt.svg")
            } is SkinImportError.UnsafeSvg
        )
    }

    @Test
    fun svg_doctypeXxeAndExternalStyleUrl_rejected() {
        val xxeSvg = """
            <!DOCTYPE svg [<!ENTITY xxe SYSTEM "file:///etc/hosts">]>
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 150 150">
              <path d="M 10 10"/>
            </svg>
        """.trimIndent()
        assertTrue(
            runExpectingSecurityError {
                SvgSanitizer.validate(xxeSvg.toByteArray(), "xxe.svg")
            } is SkinImportError.UnsafeSvg
        )

        val styleSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 150 150">
              <circle cx="75" cy="75" r="30" style="fill:url(http://evil/a)"/>
            </svg>
        """.trimIndent()
        assertTrue(
            runExpectingSecurityError {
                SvgSanitizer.validate(styleSvg.toByteArray(), "style.svg")
            } is SkinImportError.UnsafeSvg
        )
    }

    @Test
    fun svg_validLocalGradientFragment_accepted() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 150 150">
              <defs>
                <linearGradient id="g1" x1="0" y1="0" x2="0" y2="1">
                  <stop offset="0%" stop-color="#F2EFE9"/>
                  <stop offset="100%" stop-color="#C8C2B8"/>
                </linearGradient>
              </defs>
              <circle cx="75" cy="75" r="40" fill="url(#g1)" stroke="#22201D" stroke-width="4"/>
            </svg>
        """.trimIndent()
        SvgSanitizer.validate(svg.toByteArray(Charsets.UTF_8), "wp.svg")
    }

    @Test
    fun pngAndWebpMagicBytes_validatedAccurately() {
        val validPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D)
        val fakePng = "NOT_A_PNG_FILE".toByteArray(Charsets.US_ASCII)
        val validWebp = "RIFF\u0001\u0002\u0003\u0004WEBP".toByteArray(Charsets.ISO_8859_1)

        assertTrue(AssetValidator.isPngMagic(validPng))
        assertEquals(PieceFormat.PNG, AssetValidator.detectRasterFormat(validPng))
        assertFalse(AssetValidator.isPngMagic(fakePng))
        assertNull(AssetValidator.detectRasterFormat(fakePng))
        assertTrue(AssetValidator.isWebpMagic(validWebp))
        assertEquals(PieceFormat.WEBP, AssetValidator.detectRasterFormat(validWebp))
    }

    @Test
    fun pieceCode_caseAwareMapping_distinguishesChessComAndLichess() {
        assertEquals(PieceCode.WP, PieceCode.fromNameCaseAware("wp", PieceNamingScheme.CHESS_COM))
        assertNull(PieceCode.fromNameCaseAware("wP", PieceNamingScheme.CHESS_COM))
        assertEquals(PieceCode.WP, PieceCode.fromNameCaseAware("wP", PieceNamingScheme.LICHESS))
        assertNull(PieceCode.fromNameCaseAware("wp", PieceNamingScheme.LICHESS))
        assertEquals(PieceCode.BK, PieceCode.fromExactLichess("bK"))
        assertEquals(PieceCode.BK, PieceCode.fromExactChessCom("bk"))
    }

    @Test
    fun skinIdValidation_enforcesFormatAndReservedIds() {
        assertTrue(AssetValidator.isValidSkinId("custom-walnut_01"))
        assertFalse(AssetValidator.isValidSkinId("../evil"))
        assertFalse(AssetValidator.isValidSkinId("UpperCase"))
        assertTrue(AssetValidator.isReservedSkinId("default"))
        assertTrue(AssetValidator.isReservedSkinId("builtin-walnut"))
        assertFalse(AssetValidator.isReservedSkinId("custom-pack"))
    }

    @Test
    fun validZip_extractsSafely() {
        val staging = tempFolder.newFolder("staging-valid")
        val content = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 150 150\"/>".toByteArray()
        val zipBytes = buildZip(listOf("pieces/wp.svg" to content))

        val info = SafeZipExtractor.extract(ByteArrayInputStream(zipBytes), staging)
        assertEquals(1, info.entryCount)
        assertEquals(1, info.extractedFiles.size)
        assertTrue(File(staging, "pieces/wp.svg").exists())
    }

    private fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun runExpectingSecurityError(block: () -> Unit): SkinImportError {
        try {
            block()
        } catch (e: SecurityValidationException) {
            return e.error
        }
        assertNotNull("Expected SecurityValidationException to be thrown", null)
        throw AssertionError("Unreachable")
    }
}
