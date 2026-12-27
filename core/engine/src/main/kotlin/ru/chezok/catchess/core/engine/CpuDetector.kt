package ru.chezok.catchess.core.engine

import java.io.File

/**
 * JNI bridge to libcpudetect.so querying getauxval(AT_HWCAP / AT_HWCAP2).
 */
object CpuFeaturesNative {
    private const val BIT_DOTPROD = 1
    private const val BIT_I8MM = 2

    private val loaded: Boolean = try {
        System.loadLibrary("cpudetect")
        true
    } catch (_: Throwable) {
        false
    }

    external fun readArm64FeatureMask(): Int

    /**
     * Returns pair (hasDotProd, hasI8mm) if native call succeeded, or null if unavailable.
     */
    fun readFeaturesOrNull(): Pair<Boolean, Boolean>? {
        if (!loaded) return null
        return try {
            val mask = readArm64FeatureMask()
            Pair((mask and BIT_DOTPROD) != 0, (mask and BIT_I8MM) != 0)
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Detects ARM64 SIMD capabilities (DOTPROD, I8MM) via getauxval JNI with /proc/cpuinfo token fallback.
 */
object CpuDetector {

    private val WHITESPACE_REGEX = Regex("\\s+")

    /**
     * Pure token-based parser for /proc/cpuinfo Features lines.
     * Avoids substring false positives.
     */
    fun parseProcCpuinfoFeatures(cpuInfoText: String): Pair<Boolean, Boolean> {
        var hasDotProd = false
        var hasI8mm = false
        for (rawLine in cpuInfoText.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("Features", ignoreCase = true)) continue
            val colonIdx = line.indexOf(':')
            if (colonIdx < 0 || colonIdx >= line.lastIndex) continue
            val tokens = line.substring(colonIdx + 1)
                .trim()
                .lowercase()
                .split(WHITESPACE_REGEX)
                .toHashSet()
            if ("asimddp" in tokens) hasDotProd = true
            if ("i8mm" in tokens) hasI8mm = true
        }
        return Pair(hasDotProd, hasI8mm)
    }

    fun resolveCandidateVariants(
        hasDotProd: Boolean,
        hasI8mm: Boolean,
        nativeLibraryDir: File? = null,
        blacklistedVariants: Set<CpuVariant> = emptySet(),
    ): List<CpuVariant> {
        fun available(variant: CpuVariant): Boolean {
            if (variant in blacklistedVariants) return false
            if (nativeLibraryDir == null) return true
            val file = File(nativeLibraryDir, variant.binaryName)
            return file.exists() && file.canExecute()
        }

        val ordered = mutableListOf<CpuVariant>()
        if (hasI8mm && hasDotProd && available(CpuVariant.I8MM)) {
            ordered.add(CpuVariant.I8MM)
        }
        if (hasDotProd && available(CpuVariant.DOTPROD)) {
            ordered.add(CpuVariant.DOTPROD)
        }
        if (available(CpuVariant.BASE)) {
            ordered.add(CpuVariant.BASE)
        }
        if (ordered.isEmpty()) {
            ordered.add(CpuVariant.BASE)
        }
        return ordered
    }

    fun detect(
        nativeLibraryDir: File? = null,
        cpuCoreCount: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
        totalRamMb: Long = 0L,
        blacklistedVariants: Set<CpuVariant> = emptySet(),
        procCpuinfoFile: File = File("/proc/cpuinfo"),
    ): CpuCapabilities {
        val nativeResult = CpuFeaturesNative.readFeaturesOrNull()
        val hasDotProd: Boolean
        val hasI8mm: Boolean
        val source: CpuDetectionSource

        if (nativeResult != null && (nativeResult.first || nativeResult.second)) {
            hasDotProd = nativeResult.first
            hasI8mm = nativeResult.second
            source = CpuDetectionSource.GETAUXVAL_JNI
        } else {
            val procResult = try {
                if (procCpuinfoFile.exists() && procCpuinfoFile.canRead()) {
                    parseProcCpuinfoFeatures(procCpuinfoFile.readText())
                } else {
                    null
                }
            } catch (_: Throwable) {
                null
            }
            if (procResult != null) {
                hasDotProd = procResult.first
                hasI8mm = procResult.second
                source = CpuDetectionSource.PROC_CPUINFO
            } else {
                hasDotProd = false
                hasI8mm = false
                source = CpuDetectionSource.SAFE_FALLBACK
            }
        }

        val supported = resolveCandidateVariants(
            hasDotProd = hasDotProd,
            hasI8mm = hasI8mm,
            nativeLibraryDir = nativeLibraryDir,
            blacklistedVariants = blacklistedVariants,
        )

        return CpuCapabilities(
            hasDotProd = hasDotProd,
            hasI8mm = hasI8mm,
            supportedVariants = supported,
            preferredVariant = supported.first(),
            detectionSource = source,
            cpuCoreCount = cpuCoreCount.coerceAtLeast(1),
            totalRamMb = totalRamMb.coerceAtLeast(0L),
        )
    }
}
