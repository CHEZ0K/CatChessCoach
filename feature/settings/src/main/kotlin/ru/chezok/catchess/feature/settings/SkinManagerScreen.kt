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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.chess.FenCodec
import ru.chezok.catchess.core.chess.Square
import ru.chezok.catchess.core.designsystem.board.ArrowKind
import ru.chezok.catchess.core.designsystem.board.BoardArrow
import ru.chezok.catchess.core.designsystem.board.BoardBadge
import ru.chezok.catchess.core.designsystem.board.BoardUiState
import ru.chezok.catchess.core.designsystem.board.ChessBoardCanvas
import ru.chezok.catchess.core.designsystem.board.toPieceCodeList
import ru.chezok.catchess.core.designsystem.components.CatCard
import ru.chezok.catchess.core.designsystem.icons.CatChessIcons
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme
import ru.chezok.catchess.core.skins.BoardTheme
import ru.chezok.catchess.core.skins.BuiltInSkins
import ru.chezok.catchess.core.skins.PieceRendererCache
import ru.chezok.catchess.core.skins.SkinPack
import ru.chezok.catchess.core.skins.SkinSource
import ru.chezok.catchess.core.skins.SoundEvent
import kotlin.math.roundToInt

@Composable
fun SkinManagerRoute(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SkinManagerViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val zipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.onZipSelected(uri)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.dismissStatusMessage()
    }

    SkinManagerScreen(
        state = state,
        pieceRendererCache = viewModel.pieceRendererCache,
        snackbarHostState = snackbarHostState,
        onNavigateBack = onNavigateBack,
        onSelectTheme = viewModel::selectTheme,
        onSelectFullSkin = viewModel::selectFullSkin,
        onDeleteSkin = viewModel::deleteSkin,
        onImportZip = {
            zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        },
        onPlayTestSound = viewModel::playTestSound,
        onSetVolume = viewModel::setVolume,
        onSetMuted = viewModel::setMuted,
        onSetHapticsEnabled = viewModel::setHapticsEnabled,
        onSetRespectSilentMode = viewModel::setRespectSilentMode,
        onDismissImportError = viewModel::dismissImportError,
        onToggleConsentAccepted = viewModel::onToggleConsentAccepted,
        onToggleReplaceExisting = viewModel::onToggleReplaceExisting,
        onConfirmConsentImport = viewModel::onConfirmConsentImport,
        onDismissConsentDialog = viewModel::onDismissConsentDialog,
        modifier = modifier,
    )
}

@Composable
fun SkinManagerScreen(
    state: SkinManagerUiState,
    pieceRendererCache: PieceRendererCache?,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onSelectTheme: (String) -> Unit,
    onSelectFullSkin: (String) -> Unit,
    onDeleteSkin: (String) -> Unit,
    onImportZip: () -> Unit,
    onPlayTestSound: (SoundEvent) -> Unit,
    onSetVolume: (Float) -> Unit,
    onSetMuted: (Boolean) -> Unit,
    onSetHapticsEnabled: (Boolean) -> Unit,
    onSetRespectSilentMode: (Boolean) -> Unit,
    onDismissImportError: () -> Unit,
    onToggleConsentAccepted: (Boolean) -> Unit,
    onToggleReplaceExisting: (Boolean) -> Unit,
    onConfirmConsentImport: () -> Unit,
    onDismissConsentDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewBoardState = remember { buildPreviewBoardState() }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CatChessPalette.BgApp,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            SettingsTopBar(
                title = "Скины и звуки",
                icon = CatChessIcons.Palette,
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
            // Live mini-board preview
            item(key = "preview") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Живой предпросмотр",
                                style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                            )
                            Text(
                                text = "Тема: ${state.activeSkin.boardTheme.name}  |  Hot-Swap без перезапуска",
                                style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChessBoardCanvas(
                            state = previewBoardState,
                            pieceRendererCache = pieceRendererCache,
                            boardTheme = state.activeSkin.boardTheme,
                            modifier = Modifier
                                .size(216.dp)
                                .clip(RoundedCornerShape(8.dp)),
                            boardContentDescription = "Предпросмотр активного скина доски",
                        )
                    }
                }
            }

            // Built-in 5 themes
            item(key = "builtin_themes") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Встроенные темы доски (5)",
                        style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
                    ) {
                        for (theme in state.builtInThemes) {
                            ThemeSwatchCard(
                                theme = theme,
                                selected = state.activeSkin.boardThemeOwnerId == theme.id,
                                onClick = { onSelectTheme(theme.id) },
                            )
                        }
                    }
                }
            }

            // Import ZIP via SAF + error banner
            item(key = "import_zip") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Импорт пользовательского скина (.zip)",
                        style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                    Text(
                        text = "Поддерживаются наборы фигур SVG/WebP/PNG (Chess.com / Lichess), темы досок и звуки OGG/WAV/MP3.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                    )
                    if (state.isImporting) {
                        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = CatChessPalette.AccentPrimary,
                            trackColor = CatChessPalette.BgOverlay,
                        )
                    }
                    state.importErrorText?.let { err ->
                        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(CatChessPalette.StatusDangerContainer)
                                .border(1.dp, CatChessPalette.StatusDanger.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(CatChessSpacing.Space2),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = CatChessIcons.Threat,
                                contentDescription = null,
                                tint = CatChessPalette.StatusDanger,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.StatusDangerContent),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = onDismissImportError, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    imageVector = CatChessIcons.Close,
                                    contentDescription = "Скрыть ошибку",
                                    tint = CatChessPalette.StatusDangerContent,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Button(
                        onClick = onImportZip,
                        enabled = !state.isImporting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CatChessPalette.AccentPrimary,
                            contentColor = CatChessPalette.OnAccent,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(CatChessIcons.Import, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
                        Text("Выбрать .zip через SAF")
                    }
                }
            }

            // Installed skins list
            item(key = "installed_skins") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Установленные наборы (${state.installedSkins.size})",
                        style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Column(verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                        for (skin in state.installedSkins) {
                            InstalledSkinRow(
                                skin = skin,
                                isActive = state.activeSkin.pieceSetOwnerId == skin.id ||
                                    state.activeSkin.soundPackOwnerId == skin.id,
                                onActivate = { onSelectFullSkin(skin.id) },
                                onDelete = if (skin.source != SkinSource.BUILTIN && skin.id != BuiltInSkins.DEFAULT_SKIN_ID) {
                                    { onDeleteSkin(skin.id) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }

            // Sound settings & test buttons
            item(key = "sounds") {
                val audio = state.audioState
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Звуки и тактильный отклик",
                            style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                        )
                        IconButton(onClick = { onSetMuted(!audio.isMuted) }) {
                            Icon(
                                imageVector = if (audio.isMuted) CatChessIcons.VolumeOff else CatChessIcons.VolumeOn,
                                contentDescription = if (audio.isMuted) "Включить звук" else "Выключить звук",
                                tint = if (audio.isMuted) CatChessPalette.StatusDanger else CatChessPalette.AccentPrimary,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Громкость эффектов",
                            style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                        )
                        Text(
                            text = if (audio.isMuted) "Mute" else "${(audio.volume * 100).roundToInt()}%",
                            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                        )
                    }
                    Slider(
                        value = audio.volume,
                        onValueChange = onSetVolume,
                        valueRange = 0f..1f,
                        enabled = !audio.isMuted,
                        colors = SliderDefaults.colors(
                            thumbColor = CatChessPalette.AccentPrimary,
                            activeTrackColor = CatChessPalette.AccentPrimary,
                            inactiveTrackColor = CatChessPalette.BgOverlay,
                        ),
                    )

                    SwitchSettingRow(
                        title = "Без звука (Mute)",
                        subtitle = "Отключить звуки ходов без влияния на системную музыку.",
                        checked = audio.isMuted,
                        onCheckedChange = onSetMuted,
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    SwitchSettingRow(
                        title = "Тактильный отклик (Haptics)",
                        subtitle = "Короткая вибрация на ходах, взятиях и шахах.",
                        checked = audio.hapticEnabled,
                        onCheckedChange = onSetHapticsEnabled,
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    SwitchSettingRow(
                        title = "Уважать беззвучный режим ОС",
                        subtitle = "Автоматически приглушать звуки в режиме Silent/Vibrate.",
                        checked = audio.respectSilentMode,
                        onCheckedChange = onSetRespectSilentMode,
                    )

                    Spacer(modifier = Modifier.height(CatChessSpacing.Space3))
                    HorizontalDivider(color = CatChessPalette.BorderSubtle)
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))

                    Text(
                        text = "Проверка звуков",
                        style = MaterialTheme.typography.labelLarge.copy(color = CatChessPalette.TextSecondary),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
                    ) {
                        SoundTestButton("move-self", SoundEvent.MOVE_SELF, onPlayTestSound)
                        SoundTestButton("capture", SoundEvent.CAPTURE, onPlayTestSound)
                        SoundTestButton("castle", SoundEvent.CASTLE, onPlayTestSound)
                        SoundTestButton("move-check", SoundEvent.MOVE_CHECK, onPlayTestSound)
                        SoundTestButton("promote", SoundEvent.PROMOTE, onPlayTestSound)
                    }
                }
            }
        }
    }

    state.consentDialog?.let { consent ->
        CopyrightConsentDialog(
            dialogState = consent,
            onToggleAccepted = onToggleConsentAccepted,
            onToggleReplaceExisting = onToggleReplaceExisting,
            onConfirm = onConfirmConsentImport,
            onDismiss = onDismissConsentDialog,
        )
    }
}

@Composable
private fun ThemeSwatchCard(
    theme: BoardTheme,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val border = if (selected) CatChessPalette.AccentPrimary else CatChessPalette.BorderSubtle
    val bg = if (selected) CatChessPalette.AccentMuted else CatChessPalette.BgRecessed
    Column(
        modifier = Modifier
            .width(108.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.5.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(CatChessSpacing.Space2),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, Color(theme.boardBorderArgb), RoundedCornerShape(6.dp)),
        ) {
            Row(modifier = Modifier.weight(1f)) {
                Box(modifier = Modifier.weight(1f).fillMaxSize().background(Color(theme.lightSquareArgb)))
                Box(modifier = Modifier.weight(1f).fillMaxSize().background(Color(theme.darkSquareArgb)))
            }
            Row(modifier = Modifier.weight(1f)) {
                Box(modifier = Modifier.weight(1f).fillMaxSize().background(Color(theme.darkSquareArgb)))
                Box(modifier = Modifier.weight(1f).fillMaxSize().background(Color(theme.lightSquareArgb)))
            }
        }
        Text(
            text = theme.name,
            style = MaterialTheme.typography.labelSmall.copy(
                color = if (selected) CatChessPalette.AccentHover else CatChessPalette.TextPrimary,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InstalledSkinRow(
    skin: SkinPack,
    isActive: Boolean,
    onActivate: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val bg = if (isActive) CatChessPalette.AccentMuted else CatChessPalette.BgRecessed
    val border = if (isActive) CatChessPalette.AccentPrimary else CatChessPalette.BorderSubtle
    val parts = buildList {
        if (skin.pieceSet != null) add("Фигуры")
        if (skin.boardTheme != null) add("Доска")
        if (skin.soundPack != null) add("Звуки")
    }.joinToString(" / ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onActivate)
            .padding(horizontal = CatChessSpacing.Space3, vertical = CatChessSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = skin.name,
                style = MaterialTheme.typography.labelLarge.copy(
                    color = if (isActive) CatChessPalette.AccentHover else CatChessPalette.TextPrimary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${skin.author}  |  $parts",
                style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isActive) {
            Icon(
                imageVector = CatChessIcons.Check,
                contentDescription = "Активен",
                tint = CatChessPalette.AccentHover,
                modifier = Modifier.size(18.dp),
            )
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = CatChessIcons.Trash,
                    contentDescription = "Удалить скин",
                    tint = CatChessPalette.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SoundTestButton(
    label: String,
    event: SoundEvent,
    onPlay: (SoundEvent) -> Unit,
) {
    OutlinedButton(
        onClick = { onPlay(event) },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        shape = RoundedCornerShape(8.dp),
    ) {
        Icon(
            imageVector = CatChessIcons.Play,
            contentDescription = null,
            tint = CatChessPalette.AccentPrimary,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.TextPrimary),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun CopyrightConsentDialog(
    dialogState: SkinConsentDialogState,
    onToggleAccepted: (Boolean) -> Unit,
    onToggleReplaceExisting: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val preview = dialogState.preview
    val contentSummary = buildList {
        if (preview.hasPieces) add("фигуры")
        if (preview.hasBoardTheme) add("тема доски")
        if (preview.hasSounds) add("звуки")
    }.joinToString(", ").ifBlank { "не определено" }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CatChessPalette.BgElevated,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
            ) {
                Icon(
                    imageVector = CatChessIcons.Shield,
                    contentDescription = null,
                    tint = CatChessPalette.StatusWarning,
                )
                Text(
                    text = "Согласие по авторским правам",
                    style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
            ) {
                Text(
                    text = "Пакет: ${preview.detectedName}",
                    style = MaterialTheme.typography.labelLarge.copy(color = CatChessPalette.TextPrimary),
                )
                preview.author?.let { author ->
                    Text(
                        text = "Автор: $author",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                    )
                }
                Text(
                    text = "Состав: $contentSummary  |  Манифест: ${if (preview.hasManifest) "да" else "эвристика"}",
                    style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                )
                preview.licenseNote?.let { note ->
                    Text(
                        text = "Лицензия: $note",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                    )
                }
                if (preview.warnings.isNotEmpty()) {
                    Text(
                        text = "Предупреждения валидации: ${preview.warnings.joinToString(", ") { it.name }}",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.StatusWarning),
                    )
                }

                HorizontalDivider(color = CatChessPalette.BorderSubtle)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleAccepted(!dialogState.accepted) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = dialogState.accepted,
                        onCheckedChange = onToggleAccepted,
                        colors = CheckboxDefaults.colors(
                            checkedColor = CatChessPalette.AccentPrimary,
                            checkmarkColor = CatChessPalette.OnAccent,
                        ),
                    )
                    Text(
                        text = "Я подтверждаю, что имею законное право локально импортировать и использовать этот пакет ресурсов.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextPrimary),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleReplaceExisting(!dialogState.replaceExisting) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = dialogState.replaceExisting,
                        onCheckedChange = onToggleReplaceExisting,
                        colors = CheckboxDefaults.colors(
                            checkedColor = CatChessPalette.AccentPrimary,
                            checkmarkColor = CatChessPalette.OnAccent,
                        ),
                    )
                    Text(
                        text = "Заменить существующий скин при совпадении ID",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = dialogState.accepted,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CatChessPalette.AccentPrimary,
                    contentColor = CatChessPalette.OnAccent,
                ),
            ) {
                Text("Импортировать")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = CatChessPalette.TextSecondary)
            }
        },
    )
}

private fun buildPreviewBoardState(): BoardUiState {
    val fen = "r1bqkb1r/pppp1ppp/2n2n2/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4"
    val pos = FenCodec.decodeOrNull(fen) ?: FenCodec.decode(FenCodec.STARTPOS_FEN)
    return BoardUiState(
        pieces = pos.toPieceCodeList(),
        isFlipped = false,
        sideToMove = pos.sideToMove,
        lastMoveFrom = Square.indexFromName("f1"),
        lastMoveTo = Square.indexFromName("c4"),
        legalTargets = persistentSetOf(),
        arrows = persistentListOf(
            BoardArrow(
                fromSquare = Square.indexFromName("f3"),
                toSquare = Square.indexFromName("g5"),
                kind = ArrowKind.BEST_MOVE,
            ),
        ),
        badge = BoardBadge(
            square = Square.indexFromName("c4"),
            classification = MoveClassification.BEST,
        ),
        showCoordinates = true,
        interactionEnabled = false,
    )
}
