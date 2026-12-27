package ru.chezok.catchess.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.chezok.catchess.core.designsystem.components.CatCard
import ru.chezok.catchess.core.designsystem.icons.CatChessIcons
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme
import ru.chezok.catchess.core.engine.ConfigWarning
import ru.chezok.catchess.core.engine.StockfishPreset
import ru.chezok.catchess.core.engine.ThermalLevel
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun StockfishProRoute(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: StockfishProViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val syzygyPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            viewModel.importSyzygyFolder(uri)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.dismissStatusMessage()
    }

    StockfishProScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        onNavigateBack = onNavigateBack,
        onSelectPreset = viewModel::selectPreset,
        onSetThreadsOverride = viewModel::setThreadsOverride,
        onSetHashMbOverride = viewModel::setHashMbOverride,
        onSetMultiPv = viewModel::setMultiPv,
        onSetMoveOverheadMs = viewModel::setMoveOverheadMs,
        onSetNodesTime = viewModel::setNodesTime,
        onSetPonder = viewModel::setPonder,
        onSetShowWdl = viewModel::setShowWdl,
        onSetSyzygyProbeDepth = viewModel::setSyzygyProbeDepth,
        onSetSyzygyProbeLimit = viewModel::setSyzygyProbeLimit,
        onSetSyzygyFiftyMoveRule = viewModel::setSyzygyFiftyMoveRule,
        onSetDebugLogEnabled = viewModel::setDebugLogEnabled,
        onPickSyzygyFolder = { syzygyPicker.launch(null) },
        onCleanupSyzygy = viewModel::cleanupSyzygy,
        onClearSyzygy = viewModel::clearSyzygy,
        modifier = modifier,
    )
}

@Composable
fun StockfishProScreen(
    state: StockfishProUiState,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onSelectPreset: (StockfishPreset) -> Unit,
    onSetThreadsOverride: (Int?) -> Unit,
    onSetHashMbOverride: (Int?) -> Unit,
    onSetMultiPv: (Int) -> Unit,
    onSetMoveOverheadMs: (Int) -> Unit,
    onSetNodesTime: (Int) -> Unit,
    onSetPonder: (Boolean) -> Unit,
    onSetShowWdl: (Boolean) -> Unit,
    onSetSyzygyProbeDepth: (Int) -> Unit,
    onSetSyzygyProbeLimit: (Int) -> Unit,
    onSetSyzygyFiftyMoveRule: (Boolean) -> Unit,
    onSetDebugLogEnabled: (Boolean) -> Unit,
    onPickSyzygyFolder: () -> Unit,
    onCleanupSyzygy: () -> Unit,
    onClearSyzygy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val resolved = state.resolved
    val effectiveThreads = resolved?.effectiveThreads ?: (state.config.threadsOverride ?: 1)
    val effectiveHash = resolved?.effectiveHashMb ?: (state.config.hashMbOverride ?: 64)
    val hardHashCap = resolved?.hardHashCapMb ?: 256
    val effectiveMultiPv = resolved?.effectiveMultiPv ?: state.config.multiPv

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CatChessPalette.BgApp,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            SettingsTopBar(
                title = "Stockfish Pro",
                icon = CatChessIcons.Cpu,
                onNavigateBack = onNavigateBack,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                horizontal = CatChessSpacing.Space4,
                vertical = CatChessSpacing.Space3,
            ),
            verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space3),
        ) {
            // Hardware summary
            state.hardware?.let { hw ->
                item(key = "hardware_summary") {
                    CatCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = CatChessPalette.BgRecessed,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Телеметрия устройства",
                                style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                            )
                            ThermalBadge(level = hw.thermalLevel)
                        }
                        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            MetricColumn(
                                label = "Ядра CPU",
                                value = if (hw.cpuTopology.sysfsReadable) {
                                    "${hw.cpuTopology.cpuCores} (${hw.cpuTopology.primeCount}P+${hw.cpuTopology.bigCount}B+${hw.cpuTopology.littleCount}L)"
                                } else {
                                    "${hw.cpuTopology.cpuCores}"
                                },
                            )
                            MetricColumn(
                                label = "RAM (доступно)",
                                value = "${hw.availMemMb} / ${hw.totalMemMb} МБ",
                            )
                            MetricColumn(
                                label = "LMK-лимит Hash",
                                value = "$hardHashCap МБ",
                            )
                        }
                        state.cpuCapabilities?.let { caps ->
                            Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                            val simd = buildList {
                                if (caps.hasI8mm) add("I8MM")
                                if (caps.hasDotProd) add("DOTPROD")
                                add("NEON")
                            }.joinToString(" / ")
                            Text(
                                text = "SIMD: $simd  |  Вариант: ${caps.preferredVariant.binaryName}",
                                style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextSecondary),
                            )
                        }
                    }
                }
            }

            // Warnings banner
            if (state.warnings.isNotEmpty()) {
                item(key = "warnings") {
                    Column(verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                        for (warning in state.warnings) {
                            WarningRow(warning = warning)
                        }
                    }
                }
            }

            // 5 Presets
            item(key = "presets") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Профиль производительности",
                        style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Column(verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                        for (preset in StockfishPreset.entries) {
                            PresetOptionRow(
                                preset = preset,
                                selected = state.config.preset == preset,
                                onClick = { onSelectPreset(preset) },
                            )
                        }
                    }
                }
            }

            // Core UCI Sliders
            item(key = "core_sliders") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Параметры поиска UCI",
                        style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))

                    // Threads
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Threads (потоки)",
                            style = MaterialTheme.typography.bodyLarge.copy(color = CatChessPalette.TextPrimary),
                        )
                        Text(
                            text = if (state.config.threadsOverride == null) {
                                "Авто ($effectiveThreads)"
                            } else {
                                "$effectiveThreads / ${state.maxThreads}"
                            },
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                        )
                    }
                    Slider(
                        value = effectiveThreads.toFloat(),
                        onValueChange = { onSetThreadsOverride(it.roundToInt().coerceIn(1, state.maxThreads)) },
                        valueRange = 1f..state.maxThreads.coerceAtLeast(2).toFloat(),
                        steps = (state.maxThreads - 2).coerceAtLeast(0),
                        colors = sliderColors(),
                    )
                    Text(
                        text = "Оптимум для смартфона: только Prime/Big ядра, 1 ядро оставить для плавного UI.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                    )

                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))

                    // Hash (power-of-two LMK-clamped)
                    val hashIndex = state.hashOptionsMb.indexOfFirst { it >= effectiveHash }
                        .takeIf { it >= 0 } ?: 0
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Hash (таблица TT)",
                            style = MaterialTheme.typography.bodyLarge.copy(color = CatChessPalette.TextPrimary),
                        )
                        Text(
                            text = "$effectiveHash МБ (лимит $hardHashCap МБ)",
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                        )
                    }
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
                    ) {
                        val autoSelected = state.config.hashMbOverride == null
                        SelectChip(
                            label = "Авто",
                            selected = autoSelected,
                            onClick = { onSetHashMbOverride(null) },
                        )
                        state.hashOptionsMb.forEachIndexed { idx, mb ->
                            SelectChip(
                                label = "$mb МБ",
                                selected = !autoSelected && idx == hashIndex,
                                onClick = { onSetHashMbOverride(mb) },
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                    Text(
                        text = "Ограничение защищает от Android Low Memory Killer (LMK), чтобы ОС не убила движок при нехватке RAM.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                    )

                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))

                    // MultiPV
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "MultiPV (линии анализа)",
                            style = MaterialTheme.typography.bodyLarge.copy(color = CatChessPalette.TextPrimary),
                        )
                        Text(
                            text = if (state.isMultiPvLocked) "1 (заблок.)" else "$effectiveMultiPv",
                            style = CatChessTheme.monoStyles.metric.copy(
                                color = if (state.isMultiPvLocked) CatChessPalette.StatusWarning else CatChessPalette.AccentHover,
                            ),
                        )
                    }
                    Slider(
                        value = effectiveMultiPv.toFloat(),
                        onValueChange = { onSetMultiPv(it.roundToInt()) },
                        valueRange = 1f..5f,
                        steps = 3,
                        enabled = !state.isMultiPvLocked,
                        colors = sliderColors(),
                    )
                    Text(
                        text = if (state.isMultiPvLocked) {
                            "Запрещено > 1 в пресете \"Максимальная сила\", чтобы не терять Elo."
                        } else {
                            "Повышение MultiPV делит узлы между вариантами: 3 линии дают примерно -1..2 полухода глубины."
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = if (state.isMultiPvLocked) CatChessPalette.StatusWarning else CatChessPalette.TextMuted,
                        ),
                    )

                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))

                    // Move Overhead
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Move Overhead",
                            style = MaterialTheme.typography.bodyLarge.copy(color = CatChessPalette.TextPrimary),
                        )
                        Text(
                            text = "${state.config.moveOverheadMs} мс",
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                        )
                    }
                    Slider(
                        value = state.config.moveOverheadMs.coerceIn(0, 500).toFloat(),
                        onValueChange = { onSetMoveOverheadMs((it / 5f).roundToInt() * 5) },
                        valueRange = 0f..500f,
                        colors = sliderColors(),
                    )
                    Text(
                        text = "Запас времени для компенсации задержек канала UCI/JNI и GC на Android (рек. 40–80 мс).",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                    )

                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))

                    // nodestime
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "nodestime (детерм. поиск)",
                            style = MaterialTheme.typography.bodyLarge.copy(color = CatChessPalette.TextPrimary),
                        )
                        Text(
                            text = if (state.config.nodesTime == 0) "Выкл." else "${state.config.nodesTime} к/мс",
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                        )
                    }
                    Slider(
                        value = state.config.nodesTime.coerceIn(0, 5000).toFloat(),
                        onValueChange = { onSetNodesTime((it / 100f).roundToInt() * 100) },
                        valueRange = 0f..5000f,
                        colors = sliderColors(),
                    )
                    Text(
                        text = "Если > 0, время измеряется в узлах (независимо от троттлинга CPU).",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                    )
                }
            }

            // Switches
            item(key = "switches") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    SwitchSettingRow(
                        title = "Ponder (думать на ходу соперника)",
                        subtitle = "Повышает нагрев и расход батареи; автопауза при заряде < 20% или нагреве.",
                        checked = state.config.ponder,
                        onCheckedChange = onSetPonder,
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    SwitchSettingRow(
                        title = "UCI_ShowWDL",
                        subtitle = "Включает точные вероятности победа/ничья/поражение для точности Accuracy.",
                        checked = state.config.showWdl,
                        onCheckedChange = onSetShowWdl,
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    SwitchSettingRow(
                        title = "Debug Log File (opt-in)",
                        subtitle = "Пишет UCI-команды (содержит позиции партий!) в приватный кэш до 10 МБ, удаление через 24 ч.",
                        checked = state.config.debugLog.enabled,
                        onCheckedChange = onSetDebugLogEnabled,
                    )
                }
            }

            // Syzygy Section
            item(key = "syzygy") {
                val tb = state.syzygyTableSet
                val sizeMb = tb.totalSizeBytes / (1024.0 * 1024.0)
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Эндшпильные таблицы Syzygy",
                            style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                        )
                        Text(
                            text = if (tb.isAvailable) "До ${tb.maxWdlPieces} фиг." else "Нет",
                            style = CatChessTheme.monoStyles.metric.copy(
                                color = if (tb.isAvailable) CatChessPalette.ClassBest else CatChessPalette.TextMuted,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                    Text(
                        text = if (tb.isAvailable) {
                            "Таблиц: ${tb.tables.size}  |  Размер: ${String.format(Locale.US, "%.1f МБ", sizeMb)}  |  Путь: ${tb.directories.joinToString(":")}"
                        } else {
                            "Выберите папку с файлами .rtbw и .rtbz через SAF для идеального эндшпиля."
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = CatChessPalette.TextSecondary,
                            fontFeatureSettings = "tnum",
                        ),
                    )

                    state.syzygyImportProgress?.let { progress ->
                        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                        val frac = if (progress.bytesTotal > 0L) {
                            (progress.bytesCopied.toFloat() / progress.bytesTotal.toFloat()).coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        if (frac != null) {
                            LinearProgressIndicator(
                                progress = { frac },
                                modifier = Modifier.fillMaxWidth(),
                                color = CatChessPalette.AccentPrimary,
                                trackColor = CatChessPalette.BgOverlay,
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = CatChessPalette.AccentPrimary,
                                trackColor = CatChessPalette.BgOverlay,
                            )
                        }
                        Text(
                            text = "${progress.phase.name}: ${progress.filesDone}/${progress.filesTotal} ${progress.currentFileName}",
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextMuted),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
                    ) {
                        Button(
                            onClick = onPickSyzygyFolder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CatChessPalette.AccentPrimary,
                                contentColor = CatChessPalette.OnAccent,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(CatChessIcons.Import, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Импорт SAF", maxLines = 1)
                        }
                        OutlinedButton(onClick = onCleanupSyzygy) {
                            Text("Проверка", maxLines = 1)
                        }
                        if (tb.isAvailable) {
                            OutlinedButton(onClick = onClearSyzygy) {
                                Text("Сброс", maxLines = 1, color = CatChessPalette.StatusDanger)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "SyzygyProbeDepth",
                            style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextPrimary),
                        )
                        Text(
                            text = "${state.config.syzygy.probeDepth}",
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                        )
                    }
                    Slider(
                        value = state.config.syzygy.probeDepth.coerceIn(1, 20).toFloat(),
                        onValueChange = { onSetSyzygyProbeDepth(it.roundToInt()) },
                        valueRange = 1f..20f,
                        steps = 18,
                        colors = sliderColors(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "SyzygyProbeLimit",
                            style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextPrimary),
                        )
                        Text(
                            text = "${state.config.syzygy.probeLimit} фигур",
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                        )
                    }
                    Slider(
                        value = state.config.syzygy.probeLimit.coerceIn(3, 7).toFloat(),
                        onValueChange = { onSetSyzygyProbeLimit(it.roundToInt()) },
                        valueRange = 3f..7f,
                        steps = 3,
                        colors = sliderColors(),
                    )
                    SwitchSettingRow(
                        title = "Syzygy50MoveRule",
                        subtitle = "Учитывать cursed win / blessed loss по правилу 50 ходов.",
                        checked = state.config.syzygy.fiftyMoveRule,
                        onCheckedChange = onSetSyzygyFiftyMoveRule,
                    )
                }
            }
        }
    }
}

@Composable
private fun ThermalBadge(level: ThermalLevel) {
    val (label, color) = when (level) {
        ThermalLevel.NOMINAL -> "Температура: норма" to CatChessPalette.ClassBest
        ThermalLevel.MODERATE -> "Нагрев: умеренный" to CatChessPalette.StatusWarning
        ThermalLevel.SEVERE -> "Перегрев: троттлинг" to CatChessPalette.StatusDanger
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(color = color),
            maxLines = 1,
        )
    }
}

@Composable
private fun MetricColumn(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(color = CatChessPalette.TextMuted),
        )
        Text(
            text = value,
            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextPrimary),
        )
    }
}

@Composable
private fun WarningRow(warning: ConfigWarning) {
    val color = when (warning.severity) {
        ConfigWarning.Severity.INFO -> CatChessPalette.StatusInfo
        ConfigWarning.Severity.WARNING -> CatChessPalette.StatusWarning
        ConfigWarning.Severity.CRITICAL -> CatChessPalette.StatusDanger
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .padding(CatChessSpacing.Space3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
    ) {
        Icon(
            imageVector = CatChessIcons.Threat,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = StockfishProViewModel.warningTextRu(warning.code),
            style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextPrimary),
        )
    }
}

@Composable
private fun PresetOptionRow(
    preset: StockfishPreset,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val description = when (preset) {
        StockfishPreset.LIGHTNING -> "1 поток, малый Hash, мгновенные ходы для слабого железа."
        StockfishPreset.BALANCED -> "Prime/Big ядра с запасом под UI и умеренным нагревом."
        StockfishPreset.MAX_STRENGTH -> "Максимум Elo, MultiPV жёстко зафиксирован в 1."
        StockfishPreset.DEEP_ANALYSIS -> "MultiPV = 3, увеличенный Hash для разбора партий."
        StockfishPreset.PRO_MANUAL -> "Полный ручной контроль потоков, памяти и UCI-опций."
    }
    val bg = if (selected) CatChessPalette.AccentMuted else CatChessPalette.BgRecessed
    val border = if (selected) CatChessPalette.AccentPrimary else CatChessPalette.BorderSubtle
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = CatChessSpacing.Space3, vertical = CatChessSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = presetDisplayName(preset),
                style = MaterialTheme.typography.labelLarge.copy(
                    color = if (selected) CatChessPalette.AccentHover else CatChessPalette.TextPrimary,
                ),
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
            )
        }
        if (selected) {
            Icon(
                imageVector = CatChessIcons.Check,
                contentDescription = "Выбрано",
                tint = CatChessPalette.AccentHover,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun SwitchSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(color = CatChessPalette.TextPrimary),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
            )
        }
        Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = CatChessPalette.OnAccent,
                checkedTrackColor = CatChessPalette.AccentPrimary,
                uncheckedThumbColor = CatChessPalette.TextMuted,
                uncheckedTrackColor = CatChessPalette.BgOverlay,
            ),
        )
    }
}

@Composable
internal fun SelectChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) CatChessPalette.AccentMuted else CatChessPalette.BgRecessed
    val border = if (selected) CatChessPalette.AccentPrimary else CatChessPalette.BorderDefault
    val textColor = if (selected) CatChessPalette.AccentHover else CatChessPalette.TextSecondary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = CatChessSpacing.Space3, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                color = textColor,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = CatChessPalette.AccentPrimary,
    activeTrackColor = CatChessPalette.AccentPrimary,
    inactiveTrackColor = CatChessPalette.BgOverlay,
    disabledThumbColor = CatChessPalette.TextDisabled,
    disabledActiveTrackColor = CatChessPalette.BorderStrong,
)
