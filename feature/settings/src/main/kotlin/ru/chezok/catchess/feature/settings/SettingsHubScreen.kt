package ru.chezok.catchess.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.designsystem.components.CatCard
import ru.chezok.catchess.core.designsystem.icons.CatChessIcons
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme
import ru.chezok.catchess.core.engine.StockfishPreset
import ru.chezok.catchess.core.engine.SyzygyManager
import ru.chezok.catchess.core.engine.SyzygyTableSet
import ru.chezok.catchess.core.skins.SkinManager
import java.util.Locale
import javax.inject.Inject

data class SettingsHubUiState(
    val activePreset: StockfishPreset = StockfishPreset.BALANCED,
    val activeThemeName: String = "Walnut Dark",
    val activeProfileId: String = "cat_chess_coach",
    val syzygyTableSet: SyzygyTableSet = SyzygyTableSet(),
    val openingBookEnabled: Boolean = true,
)

@HiltViewModel
class SettingsHubViewModel @Inject constructor(
    private val preferencesStore: SettingsPreferencesStore,
    syzygyManager: SyzygyManager,
    skinManager: SkinManager,
) : ViewModel() {
    val uiState: StateFlow<SettingsHubUiState> = combine(
        preferencesStore.stockfishConfig,
        skinManager.activeSkin,
        preferencesStore.aiPreferences,
        syzygyManager.tableSetState,
        preferencesStore.openingBookEnabled,
    ) { sfConfig, activeSkin, aiPrefs, syzygy, bookEnabled ->
        SettingsHubUiState(
            activePreset = sfConfig.preset,
            activeThemeName = activeSkin.boardTheme.name,
            activeProfileId = aiPrefs.activeProfileId,
            syzygyTableSet = syzygy,
            openingBookEnabled = bookEnabled,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsHubUiState(),
    )

    fun setOpeningBookEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesStore.setOpeningBookEnabled(enabled)
        }
    }
}

@Composable
fun SettingsHubRoute(
    onOpenStockfishPro: () -> Unit,
    onOpenSkinsAndSounds: () -> Unit,
    onOpenAiCoach: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateBack: (() -> Unit)? = null,
    viewModel: SettingsHubViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appVersion = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
    } catch (_: Throwable) {
        "1.0.0"
    }

    SettingsHubScreen(
        state = state,
        appVersion = appVersion,
        onNavigateBack = onNavigateBack,
        onOpenStockfishPro = onOpenStockfishPro,
        onOpenSkinsAndSounds = onOpenSkinsAndSounds,
        onOpenAiCoach = onOpenAiCoach,
        onToggleOpeningBook = { enabled ->
            scope.launch { viewModel.setOpeningBookEnabled(enabled) }
        },
        modifier = modifier,
    )
}

@Composable
fun SettingsHubScreen(
    state: SettingsHubUiState,
    appVersion: String,
    onNavigateBack: (() -> Unit)?,
    onOpenStockfishPro: () -> Unit,
    onOpenSkinsAndSounds: () -> Unit,
    onOpenAiCoach: () -> Unit,
    onToggleOpeningBook: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val syzygySummary = if (state.syzygyTableSet.isAvailable) {
        val sizeMb = state.syzygyTableSet.totalSizeBytes / (1024.0 * 1024.0)
        "До ${state.syzygyTableSet.maxWdlPieces} фигур  |  ${String.format(Locale.US, "%.0f МБ", sizeMb)}"
    } else {
        "Таблицы не установлены"
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CatChessPalette.BgApp,
        topBar = {
            SettingsTopBar(
                title = "Настройки",
                icon = CatChessIcons.Settings,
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
            item(key = "section_engine") {
                SectionLabel("Движок и базы")
            }

            item(key = "tile_stockfish") {
                SettingsHubTile(
                    icon = CatChessIcons.Cpu,
                    iconTint = CatChessPalette.AccentPrimary,
                    title = "Stockfish Pro",
                    subtitle = "Пресет: ${presetDisplayName(state.activePreset)}  |  Syzygy: $syzygySummary",
                    badge = "UCI",
                    onClick = onOpenStockfishPro,
                )
            }

            item(key = "tile_book_and_syzygy") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconContainer(icon = CatChessIcons.Journal, tint = CatChessPalette.ClassBook)
                        Spacer(modifier = Modifier.width(CatChessSpacing.Space3))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Дебютная книга (Polyglot / ECO)",
                                style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (state.openingBookEnabled) {
                                    "Активна: автоопределение дебютов и книжных ходов"
                                } else {
                                    "Отключена: движок считает с первого хода"
                                },
                                style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                            )
                        }
                        Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
                        Switch(
                            checked = state.openingBookEnabled,
                            onCheckedChange = onToggleOpeningBook,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = CatChessPalette.OnAccent,
                                checkedTrackColor = CatChessPalette.AccentPrimary,
                                uncheckedThumbColor = CatChessPalette.TextMuted,
                                uncheckedTrackColor = CatChessPalette.BgOverlay,
                            ),
                        )
                    }
                }
            }

            item(key = "section_appearance") {
                Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                SectionLabel("Внешний вид и звук")
            }

            item(key = "tile_skins") {
                SettingsHubTile(
                    icon = CatChessIcons.Palette,
                    iconTint = CatChessPalette.ClassGreat,
                    title = "Скины и звуки",
                    subtitle = "Активная тема: ${state.activeThemeName}  |  Импорт .zip через SAF",
                    badge = "HOT-SWAP",
                    onClick = onOpenSkinsAndSounds,
                )
            }

            item(key = "section_ai") {
                Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                SectionLabel("Интеллектуальный тренер")
            }

            item(key = "tile_ai_coach") {
                SettingsHubTile(
                    icon = CatChessIcons.Coach,
                    iconTint = CatChessPalette.ClassBrilliant,
                    title = "ИИ-тренер",
                    subtitle = "Профили, API-ключи Keystore/Tink, OpenAI-endpoint, кэш",
                    badge = "OFFLINE READY",
                    onClick = onOpenAiCoach,
                )
            }

            item(key = "app_info") {
                Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                CatCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = CatChessPalette.BgRecessed,
                    borderColor = CatChessPalette.BorderSubtle,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "CatChessCoach",
                                style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                            )
                            Text(
                                text = "Офлайн-архитектура  |  Zero-Jump Board",
                                style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                            )
                        }
                        Text(
                            text = "v$appVersion",
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextSecondary),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsTopBar(
    title: String,
    icon: ImageVector,
    onNavigateBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(CatChessPalette.BgCanvas)
            .padding(horizontal = CatChessSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onNavigateBack != null) {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    imageVector = CatChessIcons.Back,
                    contentDescription = "Назад",
                    tint = CatChessPalette.TextPrimary,
                )
            }
        } else {
            Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = CatChessPalette.AccentPrimary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(color = CatChessPalette.TextPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge.copy(color = CatChessPalette.TextMuted),
        modifier = Modifier.padding(horizontal = CatChessSpacing.Space1, vertical = 2.dp),
    )
}

@Composable
private fun SettingsHubTile(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    badge: String,
    onClick: () -> Unit,
) {
    CatCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconContainer(icon = icon, tint = iconTint)
            Spacer(modifier = Modifier.width(CatChessSpacing.Space3))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(iconTint.copy(alpha = 0.14f))
                            .border(1.dp, iconTint.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badge,
                            style = CatChessTheme.monoStyles.metric.copy(
                                color = iconTint,
                                fontSize = MaterialTheme.typography.labelSmall.fontSize,
                            ),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        color = CatChessPalette.TextSecondary,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
            Icon(
                imageVector = CatChessIcons.Next,
                contentDescription = null,
                tint = CatChessPalette.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun IconContainer(icon: ImageVector, tint: Color) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

internal fun presetDisplayName(preset: StockfishPreset): String = when (preset) {
    StockfishPreset.LIGHTNING -> "Молниеносный"
    StockfishPreset.BALANCED -> "Сбалансированный"
    StockfishPreset.MAX_STRENGTH -> "Максимальная сила"
    StockfishPreset.DEEP_ANALYSIS -> "Глубокий разбор"
    StockfishPreset.PRO_MANUAL -> "Pro — ручной режим"
}
