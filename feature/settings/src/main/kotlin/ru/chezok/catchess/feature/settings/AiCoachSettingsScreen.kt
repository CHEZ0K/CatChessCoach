package ru.chezok.catchess.feature.settings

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.chezok.catchess.core.ai.BuiltInCoachProfiles
import ru.chezok.catchess.core.ai.KeySlotStatus
import ru.chezok.catchess.core.data.repository.CoachTone
import ru.chezok.catchess.core.data.repository.CoachVerbosity
import ru.chezok.catchess.core.designsystem.components.CatCard
import ru.chezok.catchess.core.designsystem.components.CoachAvatarBadge
import ru.chezok.catchess.core.designsystem.components.CoachToneMood
import ru.chezok.catchess.core.designsystem.icons.CatChessIcons
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme

@Composable
fun AiCoachSettingsRoute(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    coachAvatarPainter: Painter? = null,
    viewModel: AiCoachSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.dismissStatusMessage()
    }

    AiCoachSettingsScreen(
        state = state,
        coachAvatarPainter = coachAvatarPainter,
        snackbarHostState = snackbarHostState,
        onNavigateBack = onNavigateBack,
        onSelectProfile = viewModel::selectActiveProfile,
        onCreateProfile = viewModel::openCreateProfile,
        onEditProfile = viewModel::openEditProfile,
        onDeleteProfile = viewModel::deleteProfile,
        onDismissEditor = viewModel::dismissProfileEditor,
        onEditorNameChange = viewModel::onEditorNameChange,
        onEditorPromptChange = viewModel::onEditorPromptChange,
        onEditorToneChange = viewModel::onEditorToneChange,
        onEditorVerbosityChange = viewModel::onEditorVerbosityChange,
        onEditorMaxCharsChange = viewModel::onEditorMaxCharsChange,
        onSaveProfile = viewModel::saveProfile,
        onOpenKeyEditor = viewModel::openKeyEditor,
        onDismissKeyEditor = viewModel::dismissKeyEditor,
        onSaveApiKey = viewModel::saveApiKey,
        onClearApiKey = viewModel::clearApiKey,
        onClearAllKeys = viewModel::clearAllApiKeys,
        onUpdateOpenAiSettings = viewModel::updateOpenAiSettings,
        onClearCache = viewModel::clearCoachCache,
        onRefreshCacheStats = viewModel::refreshCacheStats,
        modifier = modifier,
    )
}

@Composable
fun AiCoachSettingsScreen(
    state: AiCoachSettingsUiState,
    coachAvatarPainter: Painter?,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onCreateProfile: () -> Unit,
    onEditProfile: (CoachProfileItemUi) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onDismissEditor: () -> Unit,
    onEditorNameChange: (String) -> Unit,
    onEditorPromptChange: (String) -> Unit,
    onEditorToneChange: (CoachTone) -> Unit,
    onEditorVerbosityChange: (CoachVerbosity) -> Unit,
    onEditorMaxCharsChange: (Int) -> Unit,
    onSaveProfile: () -> Unit,
    onOpenKeyEditor: (ApiKeySlotUi) -> Unit,
    onDismissKeyEditor: () -> Unit,
    onSaveApiKey: (slotId: String, rawKey: String) -> Unit,
    onClearApiKey: (slotId: String) -> Unit,
    onClearAllKeys: () -> Unit,
    onUpdateOpenAiSettings: (CustomOpenAiSettings) -> Unit,
    onClearCache: () -> Unit,
    onRefreshCacheStats: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = CatChessPalette.BgApp,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            SettingsTopBar(
                title = "ИИ-тренер",
                icon = CatChessIcons.Coach,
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
            // Coach profiles
            item(key = "profiles_section") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Профили тренера",
                            style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                        )
                        OutlinedButton(
                            onClick = onCreateProfile,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Создать", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Column(verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                        for (profile in state.profiles) {
                            CoachProfileRow(
                                profile = profile,
                                isActive = profile.id == state.activeProfileId,
                                coachAvatarPainter = if (profile.id == BuiltInCoachProfiles.DEFAULT_PROFILE_ID) {
                                    coachAvatarPainter
                                } else {
                                    null
                                },
                                onSelect = { onSelectProfile(profile.id) },
                                onEdit = if (!profile.isBuiltIn) { { onEditProfile(profile) } } else null,
                                onDelete = if (!profile.isBuiltIn) { { onDeleteProfile(profile.id) } } else null,
                            )
                        }
                    }
                }
            }

            // ApiKeyVault section
            item(key = "keys_section") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
                        ) {
                            Icon(
                                imageVector = CatChessIcons.Shield,
                                contentDescription = null,
                                tint = CatChessPalette.AccentPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "API-ключи (Keystore / Tink)",
                                style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                            )
                        }
                        TextButton(onClick = onClearAllKeys) {
                            Text("Очистить все", color = CatChessPalette.StatusDanger)
                        }
                    }
                    Text(
                        text = "Ключи шифруются AES256-GCM через Android Keystore. Никогда не попадают в логи, кэш БД или экспорт.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextMuted),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Column(verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                        for (slot in state.keySlots) {
                            ApiKeySlotRow(
                                slot = slot,
                                onEdit = { onOpenKeyEditor(slot) },
                                onClear = { onClearApiKey(slot.slotId) },
                            )
                        }
                    }
                }
            }

            // OpenAI-compatible endpoint
            item(key = "openai_section") {
                OpenAiEndpointCard(
                    settings = state.openAi,
                    onUpdate = onUpdateOpenAiSettings,
                )
            }

            // SQLite coach_cache management
            item(key = "cache_section") {
                CatCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "SQLite-кэш объяснений (coach_cache)",
                                style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
                            )
                            Text(
                                text = "Записей в кэше: ${state.cacheRowCount}",
                                style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space1))
                    Text(
                        text = "Позволяет мгновенно показывать готовые разборы офлайн. LLM-ответы имеют приоритет над шаблонами.",
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                    )
                    Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
                    Row(horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                        OutlinedButton(onClick = onRefreshCacheStats) {
                            Text("Обновить")
                        }
                        OutlinedButton(
                            onClick = onClearCache,
                        ) {
                            Icon(
                                imageVector = CatChessIcons.Trash,
                                contentDescription = null,
                                tint = CatChessPalette.StatusDanger,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Очистить кэш", color = CatChessPalette.StatusDanger)
                        }
                    }
                }
            }
        }
    }

    if (state.editor.isVisible) {
        ProfileEditorDialog(
            state = state.editor,
            onDismiss = onDismissEditor,
            onNameChange = onEditorNameChange,
            onPromptChange = onEditorPromptChange,
            onToneChange = onEditorToneChange,
            onVerbosityChange = onEditorVerbosityChange,
            onMaxCharsChange = onEditorMaxCharsChange,
            onSave = onSaveProfile,
        )
    }

    state.editingKeySlot?.let { slot ->
        ApiKeyInputDialog(
            slot = slot,
            onDismiss = onDismissKeyEditor,
            onSave = { raw -> onSaveApiKey(slot.slotId, raw) },
        )
    }
}

@Composable
private fun CoachProfileRow(
    profile: CoachProfileItemUi,
    isActive: Boolean,
    coachAvatarPainter: Painter?,
    onSelect: () -> Unit,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val bg = if (isActive) CatChessPalette.AccentMuted else CatChessPalette.BgRecessed
    val border = if (isActive) CatChessPalette.AccentPrimary else CatChessPalette.BorderSubtle
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onSelect)
            .padding(CatChessSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoachAvatarBadge(
            mood = if (isActive) CoachToneMood.HAPPY else CoachToneMood.IDLE,
            painter = coachAvatarPainter,
            size = 40.dp,
            avatarContentDescription = profile.name,
        )
        Spacer(modifier = Modifier.width(CatChessSpacing.Space2))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = if (isActive) CatChessPalette.AccentHover else CatChessPalette.TextPrimary,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (profile.isBuiltIn) {
                    Text(
                        text = "Встроенный",
                        style = MaterialTheme.typography.labelSmall.copy(color = CatChessPalette.TextMuted),
                    )
                }
            }
            Text(
                text = "${toneLabelRu(profile.tone)}  |  ${verbosityLabelRu(profile.verbosity)}  |  до ${profile.maxChars} симв.",
                style = CatChessTheme.monoStyles.metric.copy(
                    color = CatChessPalette.TextSecondary,
                    fontSize = MaterialTheme.typography.labelSmall.fontSize,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onEdit != null) {
            IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = CatChessIcons.Settings,
                    contentDescription = "Изменить профиль",
                    tint = CatChessPalette.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = CatChessIcons.Trash,
                    contentDescription = "Удалить профиль",
                    tint = CatChessPalette.TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (isActive) {
            Icon(
                imageVector = CatChessIcons.Check,
                contentDescription = "Активный профиль",
                tint = CatChessPalette.AccentHover,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ApiKeySlotRow(
    slot: ApiKeySlotUi,
    onEdit: () -> Unit,
    onClear: () -> Unit,
) {
    val (statusLabel, statusColor) = when (slot.status) {
        KeySlotStatus.CONFIGURED -> "VALID" to CatChessPalette.ClassBest
        KeySlotStatus.INVALID -> "INVALID" to CatChessPalette.StatusDanger
        KeySlotStatus.COOLDOWN -> "RATE_LIMITED" to CatChessPalette.StatusWarning
        KeySlotStatus.MISSING -> "НЕ ЗАДАН" to CatChessPalette.TextMuted
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(CatChessPalette.BgRecessed)
            .border(1.dp, CatChessPalette.BorderSubtle, RoundedCornerShape(8.dp))
            .padding(CatChessSpacing.Space2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
            ) {
                Text(
                    text = slot.title,
                    style = MaterialTheme.typography.labelLarge.copy(color = CatChessPalette.TextPrimary),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(statusColor.copy(alpha = 0.14f))
                        .border(1.dp, statusColor.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = statusLabel,
                        style = CatChessTheme.monoStyles.metric.copy(
                            color = statusColor,
                            fontSize = MaterialTheme.typography.labelSmall.fontSize,
                        ),
                    )
                }
            }
            Text(
                text = slot.maskedPreview ?: slot.subtitle,
                style = CatChessTheme.monoStyles.metric.copy(
                    color = if (slot.maskedPreview != null) CatChessPalette.TextSecondary else CatChessPalette.TextMuted,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text(if (slot.maskedPreview == null) "Задать" else "Изменить", color = CatChessPalette.AccentHover)
        }
        if (slot.maskedPreview != null) {
            IconButton(onClick = onClear, modifier = Modifier.size(30.dp)) {
                Icon(
                    imageVector = CatChessIcons.Trash,
                    contentDescription = "Удалить ключ",
                    tint = CatChessPalette.TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun OpenAiEndpointCard(
    settings: CustomOpenAiSettings,
    onUpdate: (CustomOpenAiSettings) -> Unit,
) {
    CatCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "OpenAI-compatible endpoint",
            style = MaterialTheme.typography.titleMedium.copy(color = CatChessPalette.TextPrimary),
        )
        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
        SwitchSettingRow(
            title = "Использовать пользовательский шлюз",
            subtitle = "Поддерживаются Ollama, vLLM, LM Studio и совместимые /v1/chat/completions.",
            checked = settings.enabled,
            onCheckedChange = { onUpdate(settings.copy(enabled = it)) },
        )
        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
        OutlinedTextField(
            value = settings.baseUrl,
            onValueChange = { onUpdate(settings.copy(baseUrl = it)) },
            label = { Text("Base URL") },
            singleLine = true,
            enabled = settings.enabled,
            modifier = Modifier.fillMaxWidth(),
            textStyle = CatChessTheme.monoStyles.notation.copy(color = CatChessPalette.TextPrimary),
            colors = outlinedFieldColors(),
        )
        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
        OutlinedTextField(
            value = settings.model,
            onValueChange = { onUpdate(settings.copy(model = it)) },
            label = { Text("Модель") },
            singleLine = true,
            enabled = settings.enabled,
            modifier = Modifier.fillMaxWidth(),
            textStyle = CatChessTheme.monoStyles.notation.copy(color = CatChessPalette.TextPrimary),
            colors = outlinedFieldColors(),
        )
        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
        SwitchSettingRow(
            title = "Требуется Bearer API-ключ",
            subtitle = "Использует слот \"OpenAI-compatible Key\" из Keystore/Tink.",
            checked = settings.requiresApiKey,
            onCheckedChange = { onUpdate(settings.copy(requiresApiKey = it)) },
        )
        Spacer(modifier = Modifier.height(CatChessSpacing.Space2))
        SwitchSettingRow(
            title = "Поддержка JSON Schema",
            subtitle = "Отключите, если сервер поддерживает только response_format: json_object.",
            checked = settings.supportsJsonSchema,
            onCheckedChange = { onUpdate(settings.copy(supportsJsonSchema = it)) },
        )
    }
}

@Composable
private fun ProfileEditorDialog(
    state: ProfileEditorState,
    onDismiss: () -> Unit,
    onNameChange: (String) -> Unit,
    onPromptChange: (String) -> Unit,
    onToneChange: (CoachTone) -> Unit,
    onVerbosityChange: (CoachVerbosity) -> Unit,
    onMaxCharsChange: (Int) -> Unit,
    onSave: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CatChessPalette.BgElevated,
        title = {
            Text(
                text = if (state.editingId == null) "Новый профиль тренера" else "Редактировать профиль",
                color = CatChessPalette.TextPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2),
            ) {
                OutlinedTextField(
                    value = state.name,
                    onValueChange = onNameChange,
                    label = { Text("Имя тренера") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = outlinedFieldColors(),
                )
                OutlinedTextField(
                    value = state.systemPrompt,
                    onValueChange = onPromptChange,
                    label = { Text("Системный промпт") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp),
                    colors = outlinedFieldColors(),
                )
                Text(
                    text = "Тон общения",
                    style = MaterialTheme.typography.labelMedium.copy(color = CatChessPalette.TextSecondary),
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (tone in CoachTone.entries) {
                        SelectChip(
                            label = toneLabelRu(tone),
                            selected = state.tone == tone,
                            onClick = { onToneChange(tone) },
                        )
                    }
                }
                Text(
                    text = "Глубина разбора",
                    style = MaterialTheme.typography.labelMedium.copy(color = CatChessPalette.TextSecondary),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (verb in CoachVerbosity.entries) {
                        SelectChip(
                            label = verbosityLabelRu(verb),
                            selected = state.verbosity == verb,
                            onClick = { onVerbosityChange(verb) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Макс. длина (Zero-Jump)",
                        style = MaterialTheme.typography.labelMedium.copy(color = CatChessPalette.TextSecondary),
                    )
                    Text(
                        text = "${state.maxChars} симв.",
                        style = CatChessTheme.monoStyles.metric.copy(color = CatChessPalette.AccentHover),
                    )
                }
                Slider(
                    value = state.maxChars.toFloat(),
                    onValueChange = { onMaxCharsChange(it.toInt()) },
                    valueRange = 120f..480f,
                    colors = SliderDefaults.colors(
                        thumbColor = CatChessPalette.AccentPrimary,
                        activeTrackColor = CatChessPalette.AccentPrimary,
                        inactiveTrackColor = CatChessPalette.BgOverlay,
                    ),
                )
                state.validationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.StatusDanger),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onSave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CatChessPalette.AccentPrimary,
                    contentColor = CatChessPalette.OnAccent,
                ),
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = CatChessPalette.TextSecondary)
            }
        },
    )
}

@Composable
private fun ApiKeyInputDialog(
    slot: ApiKeySlotUi,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var rawInput by remember(slot.slotId) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CatChessPalette.BgElevated,
        title = {
            Text(text = slot.title, color = CatChessPalette.TextPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(CatChessSpacing.Space2)) {
                Text(
                    text = "Введите новый API-ключ. Он будет зашифрован в Android Keystore/Tink без сохранения открытого текста.",
                    style = MaterialTheme.typography.bodyMedium.copy(color = CatChessPalette.TextSecondary),
                )
                OutlinedTextField(
                    value = rawInput,
                    onValueChange = { rawInput = it },
                    label = { Text("API-ключ") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = CatChessTheme.monoStyles.notation.copy(color = CatChessPalette.TextPrimary),
                    colors = outlinedFieldColors(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(rawInput) },
                enabled = rawInput.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CatChessPalette.AccentPrimary,
                    contentColor = CatChessPalette.OnAccent,
                ),
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = CatChessPalette.TextSecondary)
            }
        },
    )
}

@Composable
private fun outlinedFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = CatChessPalette.BgRecessed,
    unfocusedContainerColor = CatChessPalette.BgRecessed,
    focusedBorderColor = CatChessPalette.AccentPrimary,
    unfocusedBorderColor = CatChessPalette.BorderDefault,
    focusedTextColor = CatChessPalette.TextPrimary,
    unfocusedTextColor = CatChessPalette.TextPrimary,
    cursorColor = CatChessPalette.AccentPrimary,
)

private fun toneLabelRu(tone: CoachTone): String = when (tone) {
    CoachTone.SUPPORTIVE -> "Поддерживающий"
    CoachTone.ANALYTICAL -> "Аналитический"
    CoachTone.STRICT -> "Строгий"
    CoachTone.CONCISE -> "Краткий"
    CoachTone.STORYTELLER -> "Образный"
}

private fun verbosityLabelRu(verbosity: CoachVerbosity): String = when (verbosity) {
    CoachVerbosity.SHORT -> "Коротко"
    CoachVerbosity.MEDIUM -> "Средне"
    CoachVerbosity.DETAILED -> "Подробно"
}
