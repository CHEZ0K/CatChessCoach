package ru.chezok.catchess.feature.settings

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.engine.ConfigWarning
import ru.chezok.catchess.core.engine.CpuCapabilities
import ru.chezok.catchess.core.engine.CpuDetector
import ru.chezok.catchess.core.engine.CpuTopologyClassifier
import ru.chezok.catchess.core.engine.HardwareCapabilities
import ru.chezok.catchess.core.engine.ResolvedEngineConfig
import ru.chezok.catchess.core.engine.StockfishConfigValidator
import ru.chezok.catchess.core.engine.StockfishPreset
import ru.chezok.catchess.core.engine.StockfishProConfig
import ru.chezok.catchess.core.engine.SyzygyImportProgress
import ru.chezok.catchess.core.engine.SyzygyImportResult
import ru.chezok.catchess.core.engine.SyzygyManager
import ru.chezok.catchess.core.engine.SyzygyTableSet
import ru.chezok.catchess.core.engine.ThermalLevel
import ru.chezok.catchess.core.engine.WarningCode
import java.io.File
import javax.inject.Inject

@Immutable
data class StockfishProUiState(
    val config: StockfishProConfig = StockfishProConfig(),
    val hardware: HardwareCapabilities? = null,
    val cpuCapabilities: CpuCapabilities? = null,
    val resolved: ResolvedEngineConfig? = null,
    val warnings: ImmutableList<ConfigWarning> = persistentListOf(),
    val syzygyTableSet: SyzygyTableSet = SyzygyTableSet(),
    val syzygyImportProgress: SyzygyImportProgress? = null,
    val hashOptionsMb: ImmutableList<Int> = persistentListOf(16, 32, 64, 128, 256),
    val maxThreads: Int = 4,
    val isMultiPvLocked: Boolean = false,
    val statusMessage: String? = null,
)

@HiltViewModel
class StockfishProViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesStore: SettingsPreferencesStore,
    private val syzygyManager: SyzygyManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(StockfishProUiState())
    val uiState: StateFlow<StockfishProUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val savedConfig = preferencesStore.stockfishConfig.first()
            val hw = inspectHardware()
            val cpuCaps = CpuDetector.detect(
                nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
                cpuCoreCount = hw.cpuTopology.cpuCores,
                totalRamMb = hw.totalMemMb,
            )
            val syzygySet = syzygyManager.revalidate()
            applyConfig(savedConfig, hw, cpuCaps, syzygySet, persist = false)
        }

        viewModelScope.launch {
            syzygyManager.tableSetState.collect { tableSet ->
                val current = _uiState.value
                val hw = current.hardware ?: return@collect
                applyConfig(
                    config = current.config,
                    hw = hw,
                    cpuCaps = current.cpuCapabilities,
                    syzygySet = tableSet,
                    persist = false,
                )
            }
        }

        viewModelScope.launch {
            syzygyManager.importProgress.collect { progress ->
                _uiState.update { it.copy(syzygyImportProgress = progress) }
            }
        }
    }

    fun selectPreset(preset: StockfishPreset) {
        val current = _uiState.value
        val base = StockfishProConfig.forPreset(preset).copy(
            syzygy = current.config.syzygy,
            nnue = current.config.nnue,
            debugLog = current.config.debugLog,
            showWdl = current.config.showWdl,
        )
        updateConfig(base)
    }

    fun setThreadsOverride(threads: Int?) {
        val current = _uiState.value.config
        updateConfig(
            current.copy(
                preset = if (current.preset == StockfishPreset.PRO_MANUAL) current.preset else StockfishPreset.PRO_MANUAL,
                threadsOverride = threads,
            ),
        )
    }

    fun setHashMbOverride(hashMb: Int?) {
        val current = _uiState.value.config
        updateConfig(
            current.copy(
                preset = if (current.preset == StockfishPreset.PRO_MANUAL) current.preset else StockfishPreset.PRO_MANUAL,
                hashMbOverride = hashMb,
            ),
        )
    }

    fun setMultiPv(multiPv: Int) {
        val current = _uiState.value.config
        if (current.preset == StockfishPreset.MAX_STRENGTH && !current.limitStrength) {
            _uiState.update {
                it.copy(statusMessage = "В режиме максимальной силы MultiPV зафиксирован на 1")
            }
            return
        }
        updateConfig(current.copy(multiPv = multiPv.coerceIn(1, 5)))
    }

    fun setMoveOverheadMs(overheadMs: Int) {
        updateConfig(_uiState.value.config.copy(moveOverheadMs = overheadMs.coerceIn(0, 5000)))
    }

    fun setNodesTime(nodesTime: Int) {
        updateConfig(_uiState.value.config.copy(nodesTime = nodesTime.coerceIn(0, 10_000)))
    }

    fun setPonder(enabled: Boolean) {
        updateConfig(_uiState.value.config.copy(ponder = enabled))
    }

    fun setShowWdl(enabled: Boolean) {
        updateConfig(_uiState.value.config.copy(showWdl = enabled))
    }

    fun setSyzygyProbeDepth(depth: Int) {
        val current = _uiState.value.config
        updateConfig(current.copy(syzygy = current.syzygy.copy(probeDepth = depth.coerceIn(1, 100))))
    }

    fun setSyzygyProbeLimit(limit: Int) {
        val current = _uiState.value.config
        updateConfig(current.copy(syzygy = current.syzygy.copy(probeLimit = limit.coerceIn(0, 7))))
    }

    fun setSyzygyFiftyMoveRule(enabled: Boolean) {
        val current = _uiState.value.config
        updateConfig(current.copy(syzygy = current.syzygy.copy(fiftyMoveRule = enabled)))
    }

    fun setDebugLogEnabled(enabled: Boolean) {
        val current = _uiState.value.config
        updateConfig(current.copy(debugLog = current.debugLog.copy(enabled = enabled)))
    }

    fun importSyzygyFolder(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            when (val result = syzygyManager.importFromSafTree(treeUri.toString())) {
                is SyzygyImportResult.Success -> {
                    val path = result.tableSet.directories.joinToString(":")
                    updateConfig(_uiState.value.config.copy(syzygy = _uiState.value.config.syzygy.copy(path = path)))
                    _uiState.update {
                        it.copy(statusMessage = "Импортировано таблиц Syzygy: до ${result.tableSet.maxWdlPieces} фигур")
                    }
                }
                is SyzygyImportResult.InsufficientSpace -> {
                    val reqMb = result.requiredBytes / (1024L * 1024L)
                    val availMb = result.availableBytes / (1024L * 1024L)
                    _uiState.update {
                        it.copy(statusMessage = "Недостаточно места: нужно $reqMb МБ, доступно $availMb МБ")
                    }
                }
                is SyzygyImportResult.InvalidSource -> {
                    _uiState.update { it.copy(statusMessage = result.reason) }
                }
                is SyzygyImportResult.Failure -> {
                    _uiState.update { it.copy(statusMessage = result.message) }
                }
                SyzygyImportResult.Cancelled -> {
                    _uiState.update { it.copy(statusMessage = "Импорт Syzygy отменён") }
                }
            }
        }
    }

    fun cleanupSyzygy() {
        viewModelScope.launch {
            val report = syzygyManager.cleanupInvalidFiles(removeOrphanDtz = true)
            _uiState.update {
                it.copy(
                    statusMessage = "Проверено: ${report.validTables} валидных, удалено повреждённых: ${report.corruptedFiles.size}",
                )
            }
        }
    }

    fun clearSyzygy() {
        viewModelScope.launch {
            syzygyManager.clearBucket(null)
            updateConfig(_uiState.value.config.copy(syzygy = _uiState.value.config.syzygy.copy(path = "")))
            _uiState.update { it.copy(statusMessage = "Таблицы Syzygy очищены") }
        }
    }

    fun dismissStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun updateConfig(config: StockfishProConfig) {
        val current = _uiState.value
        val hw = current.hardware ?: inspectHardware()
        applyConfig(config, hw, current.cpuCapabilities, current.syzygyTableSet, persist = true)
    }

    private fun applyConfig(
        config: StockfishProConfig,
        hw: HardwareCapabilities,
        cpuCaps: CpuCapabilities?,
        syzygySet: SyzygyTableSet,
        persist: Boolean,
    ) {
        val isMaxStrength = config.preset == StockfishPreset.MAX_STRENGTH && !config.limitStrength
        val resolved = StockfishConfigValidator.resolve(
            config = config,
            hw = hw,
            isUiInteractive = true,
            isMaxStrengthGame = isMaxStrength,
            maxInstalledSyzygyPieces = syzygySet.maxWdlPieces,
        )
        val hashOptions = buildPowerOfTwoOptions(resolved.hardHashCapMb).toImmutableList()

        _uiState.update {
            it.copy(
                config = config,
                hardware = hw,
                cpuCapabilities = cpuCaps,
                resolved = resolved,
                warnings = resolved.warnings.toImmutableList(),
                syzygyTableSet = syzygySet,
                hashOptionsMb = hashOptions,
                maxThreads = hw.cpuTopology.cpuCores.coerceAtLeast(1),
                isMultiPvLocked = isMaxStrength,
            )
        }

        if (persist) {
            viewModelScope.launch {
                preferencesStore.saveStockfishConfig(config)
            }
        }
    }

    private fun buildPowerOfTwoOptions(hardCapMb: Int): List<Int> {
        val cap = StockfishConfigValidator.floorToPowerOfTwoAtLeast16(hardCapMb)
        val list = ArrayList<Int>()
        var value = 16
        while (value <= cap) {
            list.add(value)
            value *= 2
        }
        return list.ifEmpty { listOf(16) }
    }

    private fun inspectHardware(): HardwareCapabilities {
        val topology = CpuTopologyClassifier.readFromSysfs()
        val thermal = CpuTopologyClassifier.readThermalLevel(context)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(2048L)
        val availMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(512L)
        val thresholdMb = (memInfo.threshold / (1024L * 1024L)).coerceAtLeast(0L)
        val isLowMemNow = memInfo.lowMemory
        val isLowRam = am?.isLowRamDevice ?: false

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = pm?.isPowerSaveMode ?: false

        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = (level * 100 / scale).coerceIn(0, 100)
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        return HardwareCapabilities(
            cpuTopology = topology,
            totalMemMb = totalMb,
            availMemMb = availMb,
            lowMemThresholdMb = thresholdMb,
            isLowMemoryNow = isLowMemNow,
            isLowRamDevice = isLowRam,
            thermalLevel = thermal,
            isPowerSaveMode = powerSave,
            batteryPercent = pct,
            isCharging = charging,
        )
    }

    companion object {
        fun warningTextRu(code: WarningCode): String = when (code) {
            WarningCode.THREADS_INCLUDE_EFFICIENCY_CORES ->
                "Задействованы энергоэффективные ядра (Little). Это может увеличить нагрев и снизить NPS."
            WarningCode.THREADS_THERMAL_THROTTLED ->
                "Обнаружен нагрев устройства. Потоки автоматически ограничены для защиты от троттлинга."
            WarningCode.HASH_CLAMPED_FOR_LMK ->
                "Размер Hash ограничен безопасным пределом RAM (защита от Android Low Memory Killer)."
            WarningCode.HASH_HIGH_MEMORY_PRESSURE ->
                "Крупный Hash (>= 512 МБ) повышает риск выгрузки приложения в фоне."
            WarningCode.MULTIPV_STRENGTH_LOSS_IN_MAX_MODE ->
                "В режиме максимальной силы MultiPV принудительно выставлен в 1 (иначе теряется глубина и Elo)."
            WarningCode.MULTIPV_HIGH_DEPTH_PENALTY ->
                "MultiPV >= 4 делит бюджет узлов между линиями и снижает глубину каждой ветки."
            WarningCode.PONDER_DISABLED_LOW_BATTERY_OR_THERMAL ->
                "Ponder временно приостановлен из-за нагрева, режима энергосбережения или заряда < 20%."
            WarningCode.DEBUG_LOG_CONTAINS_GAME_DATA ->
                "Debug Log записывает позиции и ходы в приватный кэш (лимит 10 МБ, автоудаление через 24 ч)."
            WarningCode.NNUE_CUSTOM_PATH_UNVERIFIED ->
                "Внешняя NNUE-сеть требует совпадения SHA-256 с именем nn-[12-hex].nnue."
            WarningCode.OVERHEAD_TOO_LOW_FOR_ANDROID ->
                "Move Overhead < 25 мс может привести к просрочке времени из-за задержек Android."
        }
    }
}
