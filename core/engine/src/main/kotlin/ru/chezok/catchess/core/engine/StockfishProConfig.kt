package ru.chezok.catchess.core.engine

import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class StockfishPreset {
    LIGHTNING,
    BALANCED,
    MAX_STRENGTH,
    DEEP_ANALYSIS,
    PRO_MANUAL,
}

enum class CpuTier {
    PRIME,
    BIG,
    LITTLE,
}

enum class ThermalLevel {
    NOMINAL,
    MODERATE,
    SEVERE;

    companion object {
        fun fromPowerManagerStatus(status: Int): ThermalLevel {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return NOMINAL
            return when (status) {
                PowerManager.THERMAL_STATUS_NONE,
                PowerManager.THERMAL_STATUS_LIGHT -> NOMINAL
                PowerManager.THERMAL_STATUS_MODERATE -> MODERATE
                else -> SEVERE
            }
        }
    }
}

enum class SearchLimitMode {
    MOVE_TIME,
    CLOCK,
    FIXED_DEPTH,
    FIXED_NODES,
    INFINITE,
}

data class CpuTopology(
    val cpuCores: Int,
    val coreMaxFreqsKhz: List<Long>,
    val coreCapacities: List<Int>? = null,
    val primeCount: Int,
    val bigCount: Int,
    val littleCount: Int,
    val sysfsReadable: Boolean,
) {
    val fastCoreCount: Int get() = primeCount + bigCount
}

/**
 * Classifies heterogeneous ARM big.LITTLE / DynamIQ CPUs using cpu_capacity (EAS)
 * with cpufreq/cpuinfo_max_freq fallback and Android PowerManager thermal status.
 */
object CpuTopologyClassifier {

    fun classify(
        cpuCores: Int,
        coreMaxFreqsKhz: List<Long>,
        coreCapacities: List<Int>? = null,
    ): CpuTopology {
        val safeCores = cpuCores.coerceAtLeast(1)

        // Priority 1: ARM EAS cpu_capacity (cleanly separates A78 vs A55 on 2+6 SoCs).
        if (coreCapacities != null &&
            coreCapacities.size == safeCores &&
            coreCapacities.all { it > 0 }
        ) {
            val sortedCaps = coreCapacities.distinct().sortedDescending()
            val cMax = sortedCaps.first().toDouble()
            val hasPrimeTier = sortedCaps.size >= 3 && (cMax / sortedCaps[1]) >= 1.10
            val prime = coreCapacities.count { hasPrimeTier && it >= 0.92 * cMax }
            val big = coreCapacities.count { it >= 0.55 * cMax && !(hasPrimeTier && it >= 0.92 * cMax) }
            val little = (safeCores - prime - big).coerceAtLeast(0)
            return CpuTopology(
                cpuCores = safeCores,
                coreMaxFreqsKhz = coreMaxFreqsKhz,
                coreCapacities = coreCapacities,
                primeCount = prime,
                bigCount = big,
                littleCount = little,
                sysfsReadable = true,
            )
        }

        // Priority 2: cpufreq/cpuinfo_max_freq.
        if (coreMaxFreqsKhz.size != safeCores || coreMaxFreqsKhz.any { it <= 0L }) {
            return CpuTopology(
                cpuCores = safeCores,
                coreMaxFreqsKhz = coreMaxFreqsKhz,
                coreCapacities = coreCapacities,
                primeCount = 0,
                bigCount = 0,
                littleCount = 0,
                sysfsReadable = false,
            )
        }

        val sortedFreqs = coreMaxFreqsKhz.distinct().sortedDescending()
        val fMax = sortedFreqs.first().toDouble()
        var prime = 0
        var big = 0
        var little = 0

        when {
            sortedFreqs.size == 1 -> big = safeCores
            sortedFreqs.size == 2 -> {
                if (sortedFreqs[1] / fMax < 0.88) {
                    big = coreMaxFreqsKhz.count { it == sortedFreqs[0] }
                    little = safeCores - big
                } else {
                    big = safeCores
                }
            }
            else -> {
                val hasPrimeTier = (fMax / sortedFreqs[1]) >= 1.07
                for (freq in coreMaxFreqsKhz) {
                    val ratio = freq / fMax
                    when {
                        hasPrimeTier && freq == sortedFreqs[0] -> prime++
                        ratio >= 0.72 -> big++
                        else -> little++
                    }
                }
            }
        }

        return CpuTopology(
            cpuCores = safeCores,
            coreMaxFreqsKhz = coreMaxFreqsKhz,
            coreCapacities = coreCapacities,
            primeCount = prime,
            bigCount = big,
            littleCount = little,
            sysfsReadable = true,
        )
    }

    fun readFromSysfs(): CpuTopology {
        val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val freqs = ArrayList<Long>(coreCount)
        val capacities = ArrayList<Int>(coreCount)
        var allCapsRead = true

        for (i in 0 until coreCount) {
            val freqFile = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            val freq = readPositiveLong(freqFile) ?: -1L
            freqs.add(freq)

            val capFile = File("/sys/devices/system/cpu/cpu$i/cpu_capacity")
            val cap = readPositiveLong(capFile)?.toInt()
            if (cap != null) {
                capacities.add(cap)
            } else {
                allCapsRead = false
            }
        }

        return classify(
            cpuCores = coreCount,
            coreMaxFreqsKhz = freqs,
            coreCapacities = if (allCapsRead && capacities.size == coreCount) capacities else null,
        )
    }

    fun readThermalLevel(context: Context): ThermalLevel {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalLevel.NOMINAL
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return ThermalLevel.NOMINAL
        return ThermalLevel.fromPowerManagerStatus(pm.currentThermalStatus)
    }

    private fun readPositiveLong(file: File): Long? {
        return try {
            if (!file.exists() || !file.canRead()) return null
            val value = file.readText().trim().toLongOrNull() ?: return null
            if (value > 0L) value else null
        } catch (_: Throwable) {
            null
        }
    }
}

@Serializable
data class NnueSettings(
    val useBundledNetworks: Boolean = true,
    val customEvalFilePath: String? = null,
    val customEvalFileSmallPath: String? = null,
    val expectedBigShaPrefix12: String? = null,
    val expectedSmallShaPrefix12: String? = null,
)

@Serializable
data class SyzygySettings(
    val path: String = "",
    val probeDepth: Int = 1,
    val fiftyMoveRule: Boolean = true,
    val probeLimit: Int = 7,
)

@Serializable
data class DebugLogSettings(
    val enabled: Boolean = false,
    val maxFileSizeMb: Int = 10,
    val autoDeleteAfterHours: Int = 24,
)

data class HardwareCapabilities(
    val cpuTopology: CpuTopology,
    val totalMemMb: Long,
    val availMemMb: Long,
    val lowMemThresholdMb: Long,
    val isLowMemoryNow: Boolean,
    val isLowRamDevice: Boolean,
    val thermalLevel: ThermalLevel,
    val isPowerSaveMode: Boolean,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val stockfishMaxThreads: Int = 1024,
    val stockfishMaxHashMb: Long = 33_554_432L,
    val supportsDotProd: Boolean = false,
    val supportsI8mm: Boolean = false,
)

@Serializable
data class StockfishProConfig(
    val preset: StockfishPreset = StockfishPreset.BALANCED,
    val threadsOverride: Int? = null,
    val hashMbOverride: Int? = null,
    val multiPv: Int = 1,
    val moveOverheadMs: Int = 50,
    val nodesTime: Int = 0,
    val ponder: Boolean = false,
    val showWdl: Boolean = true,
    val chess960: Boolean = false,
    val limitStrength: Boolean = false,
    val uciElo: Int = 3190,
    val skillLevel: Int = 20,
    val defaultSearchMode: SearchLimitMode = SearchLimitMode.MOVE_TIME,
    val defaultMoveTimeMs: Int = 1000,
    val defaultDepth: Int = 16,
    val defaultNodes: Long = 250_000L,
    val nnue: NnueSettings = NnueSettings(),
    val syzygy: SyzygySettings = SyzygySettings(),
    val debugLog: DebugLogSettings = DebugLogSettings(),
) {
    companion object {
        const val MIN_THREADS = 1
        const val MIN_HASH_MB = 1
        const val MIN_SAFE_HASH_MB = 16
        const val MAX_PRO_HASH_MB_ABSOLUTE = 2048
        const val MIN_MULTIPV = 1
        const val MAX_MULTIPV_UI = 5
        const val MAX_MULTIPV_ENGINE = 500
        const val MIN_MOVE_OVERHEAD_MS = 0
        const val MAX_MOVE_OVERHEAD_MS = 5000
        const val MIN_NODESTIME = 0
        const val MAX_NODESTIME = 10_000
        const val MIN_UCI_ELO = 1320
        const val MAX_UCI_ELO = 3190
        const val MIN_SKILL_LEVEL = 0
        const val MAX_SKILL_LEVEL = 20
        const val MAX_PONDER_WALL_MS = 45_000L

        fun forPreset(preset: StockfishPreset): StockfishProConfig = when (preset) {
            StockfishPreset.LIGHTNING -> StockfishProConfig(
                preset = preset,
                multiPv = 1,
                moveOverheadMs = 40,
                defaultMoveTimeMs = 350,
                syzygy = SyzygySettings(probeDepth = 4, probeLimit = 5),
            )
            StockfishPreset.BALANCED -> StockfishProConfig(
                preset = preset,
                multiPv = 1,
                moveOverheadMs = 50,
                defaultMoveTimeMs = 1000,
                syzygy = SyzygySettings(probeDepth = 2, probeLimit = 7),
            )
            StockfishPreset.MAX_STRENGTH -> StockfishProConfig(
                preset = preset,
                multiPv = 1,
                moveOverheadMs = 60,
                defaultSearchMode = SearchLimitMode.CLOCK,
                defaultMoveTimeMs = 3000,
                syzygy = SyzygySettings(probeDepth = 1, probeLimit = 7),
            )
            StockfishPreset.DEEP_ANALYSIS -> StockfishProConfig(
                preset = preset,
                multiPv = 3,
                moveOverheadMs = 40,
                defaultMoveTimeMs = 2500,
                defaultDepth = 18,
                syzygy = SyzygySettings(probeDepth = 1, probeLimit = 7),
            )
            StockfishPreset.PRO_MANUAL -> StockfishProConfig(
                preset = preset,
                multiPv = 1,
                moveOverheadMs = 50,
                defaultMoveTimeMs = 1500,
                syzygy = SyzygySettings(probeDepth = 1, probeLimit = 7),
            )
        }
    }
}

enum class WarningCode {
    THREADS_INCLUDE_EFFICIENCY_CORES,
    THREADS_THERMAL_THROTTLED,
    HASH_CLAMPED_FOR_LMK,
    HASH_HIGH_MEMORY_PRESSURE,
    MULTIPV_STRENGTH_LOSS_IN_MAX_MODE,
    MULTIPV_HIGH_DEPTH_PENALTY,
    PONDER_DISABLED_LOW_BATTERY_OR_THERMAL,
    DEBUG_LOG_CONTAINS_GAME_DATA,
    NNUE_CUSTOM_PATH_UNVERIFIED,
    OVERHEAD_TOO_LOW_FOR_ANDROID,
}

data class ConfigWarning(
    val code: WarningCode,
    val severity: Severity,
    val messageKey: String,
) {
    enum class Severity { INFO, WARNING, CRITICAL }
}

data class ResolvedEngineConfig(
    val effectiveThreads: Int,
    val effectiveHashMb: Int,
    val hardHashCapMb: Int,
    val effectiveMultiPv: Int,
    val effectiveMoveOverheadMs: Int,
    val effectiveNodesTime: Int,
    val effectivePonder: Boolean,
    val showWdl: Boolean,
    val chess960: Boolean,
    val limitStrength: Boolean,
    val uciElo: Int,
    val skillLevel: Int,
    val nnue: NnueSettings,
    val syzygy: SyzygySettings,
    val debugLog: DebugLogSettings,
    val warnings: List<ConfigWarning>,
)

/**
 * Validates and clamps StockfishProConfig against hardware topology, RAM budget (LMK guard),
 * and thermal status.
 */
object StockfishConfigValidator {

    fun optimalThreads(
        cpuCores: Int,
        coreMaxFreqsKhz: List<Long>,
        preset: StockfishPreset,
        coreCapacities: List<Int>? = null,
        isUiInteractive: Boolean = true,
        thermalLevel: ThermalLevel = ThermalLevel.NOMINAL,
    ): Int {
        val safeCores = cpuCores.coerceAtLeast(1)
        if (safeCores == 1) return 1

        val topology = CpuTopologyClassifier.classify(safeCores, coreMaxFreqsKhz, coreCapacities)
        val fast = topology.fastCoreCount.coerceAtLeast(1)

        val baseThreads = when {
            !topology.sysfsReadable -> when (preset) {
                StockfishPreset.LIGHTNING -> 1
                StockfishPreset.BALANCED -> (safeCores / 4).coerceIn(1, 2)
                StockfishPreset.MAX_STRENGTH -> (safeCores / 2).coerceIn(2, 4)
                StockfishPreset.DEEP_ANALYSIS -> ((safeCores / 2) - 1).coerceIn(2, 3)
                StockfishPreset.PRO_MANUAL -> (safeCores / 2).coerceIn(2, 4)
            }
            else -> when (preset) {
                StockfishPreset.LIGHTNING -> 1
                StockfishPreset.BALANCED -> ((fast + 1) / 2).coerceIn(1, 3)
                StockfishPreset.MAX_STRENGTH -> fast.coerceIn(1, 6)
                StockfishPreset.DEEP_ANALYSIS -> {
                    val reserveForUi = if (isUiInteractive && fast >= 2) 1 else 0
                    (fast - reserveForUi).coerceIn(1, 4)
                }
                StockfishPreset.PRO_MANUAL -> fast.coerceIn(1, 4)
            }
        }

        val uiAdjusted = if (isUiInteractive && preset != StockfishPreset.LIGHTNING && fast >= 2) {
            baseThreads.coerceAtMost(max(1, fast - 1))
        } else {
            baseThreads
        }

        val thermalAdjusted = when (thermalLevel) {
            ThermalLevel.NOMINAL -> uiAdjusted
            ThermalLevel.MODERATE -> (uiAdjusted - 1).coerceAtLeast(1)
            ThermalLevel.SEVERE -> 1
        }

        return thermalAdjusted.coerceIn(1, safeCores)
    }

    /**
     * Computes LMK-safe hard upper bound for Hash (MB), floored to a power of two >= 16 MB.
     */
    fun computeHardHashCapMb(
        hw: HardwareCapabilities,
        isProManual: Boolean,
    ): Int {
        if (hw.isLowMemoryNow) return StockfishProConfig.MIN_SAFE_HASH_MB

        val tierCap = when {
            hw.isLowRamDevice || hw.totalMemMb < 3_500L -> 64
            hw.totalMemMb < 5_000L -> 128
            hw.totalMemMb < 7_500L -> 256
            hw.totalMemMb < 11_000L -> 512
            hw.totalMemMb < 15_000L -> 1024
            else -> if (isProManual) StockfishProConfig.MAX_PRO_HASH_MB_ABSOLUTE else 512
        }

        val appReserveMb = if (hw.isLowRamDevice) 320L else 460L
        val usableAvailMb = (hw.availMemMb - hw.lowMemThresholdMb - appReserveMb).coerceAtLeast(0L)
        val availShareCap = (usableAvailMb * 0.45).toInt()
        val totalShareRatio = if (isProManual) 0.15 else 0.12
        val totalShareCap = (hw.totalMemMb * totalShareRatio).toInt()

        val engineCap = min(
            hw.stockfishMaxHashMb,
            StockfishProConfig.MAX_PRO_HASH_MB_ABSOLUTE.toLong(),
        ).toInt()

        val rawCap = minOf(tierCap, availShareCap, totalShareCap, engineCap)
            .coerceAtLeast(StockfishProConfig.MIN_SAFE_HASH_MB)

        return floorToPowerOfTwoAtLeast16(rawCap)
    }

    fun floorToPowerOfTwoAtLeast16(value: Int): Int {
        if (value <= StockfishProConfig.MIN_SAFE_HASH_MB) {
            return StockfishProConfig.MIN_SAFE_HASH_MB
        }
        var result = StockfishProConfig.MIN_SAFE_HASH_MB
        while (result * 2 <= value) {
            result *= 2
        }
        return result
    }

    fun resolve(
        config: StockfishProConfig,
        hw: HardwareCapabilities,
        isUiInteractive: Boolean = true,
        isMaxStrengthGame: Boolean = false,
        maxInstalledSyzygyPieces: Int = 0,
    ): ResolvedEngineConfig {
        val warnings = mutableListOf<ConfigWarning>()
        val isPro = config.preset == StockfishPreset.PRO_MANUAL

        // Threads
        val autoThreads = optimalThreads(
            cpuCores = hw.cpuTopology.cpuCores,
            coreMaxFreqsKhz = hw.cpuTopology.coreMaxFreqsKhz,
            preset = config.preset,
            coreCapacities = hw.cpuTopology.coreCapacities,
            isUiInteractive = isUiInteractive,
            thermalLevel = hw.thermalLevel,
        )
        val maxEngineThreads = min(hw.cpuTopology.cpuCores, hw.stockfishMaxThreads).coerceAtLeast(1)
        var effectiveThreads = (config.threadsOverride ?: autoThreads)
            .coerceIn(StockfishProConfig.MIN_THREADS, maxEngineThreads)

        if (hw.thermalLevel == ThermalLevel.SEVERE && effectiveThreads > 1) {
            effectiveThreads = 1
            warnings += ConfigWarning(
                WarningCode.THREADS_THERMAL_THROTTLED,
                ConfigWarning.Severity.CRITICAL,
                "engine_warn_thermal_throttled",
            )
        } else if (hw.thermalLevel == ThermalLevel.MODERATE &&
            config.threadsOverride != null &&
            effectiveThreads > autoThreads
        ) {
            warnings += ConfigWarning(
                WarningCode.THREADS_THERMAL_THROTTLED,
                ConfigWarning.Severity.WARNING,
                "engine_warn_thermal_moderate",
            )
        }

        if (hw.cpuTopology.sysfsReadable &&
            hw.cpuTopology.littleCount > 0 &&
            effectiveThreads > hw.cpuTopology.fastCoreCount
        ) {
            warnings += ConfigWarning(
                WarningCode.THREADS_INCLUDE_EFFICIENCY_CORES,
                ConfigWarning.Severity.WARNING,
                "engine_warn_threads_little_cores",
            )
        }

        // Hash (LMK Guard)
        val hardHashCap = computeHardHashCapMb(hw, isProManual = isPro)
        val recommendedAutoHash = when (config.preset) {
            StockfishPreset.LIGHTNING -> min(32, hardHashCap)
            StockfishPreset.BALANCED -> min(64, hardHashCap)
            StockfishPreset.MAX_STRENGTH -> min(128, hardHashCap)
            StockfishPreset.DEEP_ANALYSIS -> min(256, hardHashCap)
            StockfishPreset.PRO_MANUAL -> min(128, hardHashCap)
        }.coerceAtLeast(StockfishProConfig.MIN_SAFE_HASH_MB)

        val requestedHash = (config.hashMbOverride ?: recommendedAutoHash)
            .coerceIn(StockfishProConfig.MIN_HASH_MB, StockfishProConfig.MAX_PRO_HASH_MB_ABSOLUTE)
        val effectiveHash = floorToPowerOfTwoAtLeast16(requestedHash.coerceAtMost(hardHashCap))

        if (requestedHash > hardHashCap) {
            warnings += ConfigWarning(
                WarningCode.HASH_CLAMPED_FOR_LMK,
                ConfigWarning.Severity.WARNING,
                "engine_warn_hash_clamped_lmk",
            )
        } else if (effectiveHash >= 512) {
            warnings += ConfigWarning(
                WarningCode.HASH_HIGH_MEMORY_PRESSURE,
                ConfigWarning.Severity.INFO,
                "engine_warn_hash_high_ram",
            )
        }

        // MultiPV
        var effectiveMultiPv = config.multiPv.coerceIn(
            StockfishProConfig.MIN_MULTIPV,
            if (isPro) StockfishProConfig.MAX_MULTIPV_ENGINE else StockfishProConfig.MAX_MULTIPV_UI,
        )
        if (isMaxStrengthGame && !config.limitStrength && effectiveMultiPv > 1) {
            effectiveMultiPv = 1
            warnings += ConfigWarning(
                WarningCode.MULTIPV_STRENGTH_LOSS_IN_MAX_MODE,
                ConfigWarning.Severity.WARNING,
                "engine_warn_multipv_forced_one",
            )
        } else if (effectiveMultiPv >= 4) {
            warnings += ConfigWarning(
                WarningCode.MULTIPV_HIGH_DEPTH_PENALTY,
                ConfigWarning.Severity.INFO,
                "engine_warn_multipv_depth_loss",
            )
        }

        // Move Overhead & nodestime
        val effectiveOverhead = config.moveOverheadMs.coerceIn(
            StockfishProConfig.MIN_MOVE_OVERHEAD_MS,
            StockfishProConfig.MAX_MOVE_OVERHEAD_MS,
        )
        if (effectiveOverhead < 25) {
            warnings += ConfigWarning(
                WarningCode.OVERHEAD_TOO_LOW_FOR_ANDROID,
                ConfigWarning.Severity.INFO,
                "engine_warn_overhead_low",
            )
        }
        val effectiveNodesTime = config.nodesTime.coerceIn(
            StockfishProConfig.MIN_NODESTIME,
            StockfishProConfig.MAX_NODESTIME,
        )

        // Ponder
        val ponderBlocked = hw.thermalLevel >= ThermalLevel.MODERATE ||
            hw.isPowerSaveMode ||
            (hw.batteryPercent < 20 && !hw.isCharging)
        val effectivePonder = config.ponder && !ponderBlocked
        if (config.ponder && ponderBlocked) {
            warnings += ConfigWarning(
                WarningCode.PONDER_DISABLED_LOW_BATTERY_OR_THERMAL,
                ConfigWarning.Severity.INFO,
                "engine_warn_ponder_paused",
            )
        }

        // Debug log & custom NNUE
        if (config.debugLog.enabled) {
            warnings += ConfigWarning(
                WarningCode.DEBUG_LOG_CONTAINS_GAME_DATA,
                ConfigWarning.Severity.WARNING,
                "engine_warn_debug_log_privacy",
            )
        }
        if (!config.nnue.useBundledNetworks && config.nnue.customEvalFilePath != null) {
            warnings += ConfigWarning(
                WarningCode.NNUE_CUSTOM_PATH_UNVERIFIED,
                ConfigWarning.Severity.INFO,
                "engine_warn_custom_nnue_sha",
            )
        }

        // Syzygy clamp to installed table limit (SSoT: default 7, clamped to maxInstalledWdlPieces).
        val effectiveSyzygyPath = if (maxInstalledSyzygyPieces >= 3) config.syzygy.path else ""
        val effectiveProbeLimit = if (maxInstalledSyzygyPieces >= 3) {
            min(config.syzygy.probeLimit.coerceIn(0, 7), maxInstalledSyzygyPieces)
        } else {
            0
        }

        return ResolvedEngineConfig(
            effectiveThreads = effectiveThreads,
            effectiveHashMb = effectiveHash,
            hardHashCapMb = hardHashCap,
            effectiveMultiPv = effectiveMultiPv,
            effectiveMoveOverheadMs = effectiveOverhead,
            effectiveNodesTime = effectiveNodesTime,
            effectivePonder = effectivePonder,
            showWdl = config.showWdl,
            chess960 = config.chess960,
            limitStrength = config.limitStrength,
            uciElo = config.uciElo.coerceIn(StockfishProConfig.MIN_UCI_ELO, StockfishProConfig.MAX_UCI_ELO),
            skillLevel = config.skillLevel.coerceIn(
                StockfishProConfig.MIN_SKILL_LEVEL,
                StockfishProConfig.MAX_SKILL_LEVEL,
            ),
            nnue = config.nnue,
            syzygy = config.syzygy.copy(
                path = effectiveSyzygyPath,
                probeDepth = config.syzygy.probeDepth.coerceIn(1, 100),
                probeLimit = effectiveProbeLimit,
            ),
            debugLog = config.debugLog.copy(
                maxFileSizeMb = config.debugLog.maxFileSizeMb.coerceIn(1, 50),
                autoDeleteAfterHours = config.debugLog.autoDeleteAfterHours.coerceIn(1, 72),
            ),
            warnings = warnings,
        )
    }

    /**
     * Converts a resolved configuration into a safe UCI option map.
     * Never includes removed/unsupported options (UCI_AnalyseMode, UCI_ShowRefutations).
     */
    fun toUciOptions(
        resolved: ResolvedEngineConfig,
        activeSyzygyPath: String = resolved.syzygy.path,
    ): Map<String, String> = linkedMapOf<String, String>().apply {
        put("Threads", resolved.effectiveThreads.toString())
        put("Hash", resolved.effectiveHashMb.toString())
        put("MultiPV", resolved.effectiveMultiPv.toString())
        put("Move Overhead", resolved.effectiveMoveOverheadMs.toString())
        put("nodestime", resolved.effectiveNodesTime.toString())
        put("Ponder", resolved.effectivePonder.toString())
        put("UCI_ShowWDL", resolved.showWdl.toString())
        put("UCI_Chess960", resolved.chess960.toString())
        put("UCI_LimitStrength", resolved.limitStrength.toString())
        if (resolved.limitStrength) {
            put("UCI_Elo", resolved.uciElo.toString())
        } else {
            put("Skill Level", resolved.skillLevel.toString())
        }
        put("SyzygyPath", activeSyzygyPath)
        if (activeSyzygyPath.isNotBlank()) {
            put("SyzygyProbeDepth", resolved.syzygy.probeDepth.toString())
            put("Syzygy50MoveRule", resolved.syzygy.fiftyMoveRule.toString())
            put("SyzygyProbeLimit", resolved.syzygy.probeLimit.toString())
        }
    }
}
