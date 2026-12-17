package ru.chezok.catchess

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.PieceType
import com.github.bhlangonijr.chesslib.Side
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val AccentGreen = Color(0xFF7FA650)
private val BgDark = Color(0xFF0E1013)
private val CardDark = Color(0xFF1A1E25)

@Composable
fun GameScreen(
    ui: GameUiState,
    vm: ChessViewModel
) {
    val activeMove = if (ui.viewPlyIndex in ui.moves.indices) ui.moves[ui.viewPlyIndex] else null
    val isLivePosition = ui.viewPlyIndex == ui.moves.lastIndex

    val hintArrow = when {
        ui.manualHintArrowUci.isNotBlank() && isLivePosition -> ui.manualHintArrowUci
        ui.settings.showHintArrows && isLivePosition -> ui.hintArrowUci
        ui.settings.showHintArrows && activeMove != null -> activeMove.bestMoveUci
        else -> ""
    }
    val threatArrow = when {
        ui.settings.showThreatArrows && isLivePosition -> ui.threatArrowUci
        ui.settings.showThreatArrows && activeMove != null -> activeMove.threatMoveUci
        else -> ""
    }

    Box(modifier = Modifier.fillMaxSize().background(BgDark)) {
        val customBgFile = ui.settings.backgroundUri?.let { File(it) }?.takeIf { it.exists() }
        when {
            customBgFile != null -> {
                AsyncImage(
                    model = customBgFile,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = ui.settings.backgroundDim.coerceIn(0f, 0.85f))))
            }
            ui.skin.background != null -> {
                Image(
                    bitmap = ui.skin.background,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = ui.settings.backgroundDim.coerceIn(0f, 0.85f))))
            }
            else -> Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color(0xFF0A0C10), Color(0xFF161B26), Color(0xFF0A0C10)))
                )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CleanIconBtn(R.drawable.ic_history, "Журнал") { vm.openScreen(AppScreen.HISTORY) }
                CleanIconBtn(R.drawable.ic_new_game, "Новая партия") { vm.startNewGame() }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val eloStr = if (ui.settings.botUnlimited || ui.settings.botMode == "MAX") "MAX" else "${ui.settings.botElo}"
                    Text(
                        text = "${ui.activeCoach.name} · $eloStr",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val sub = when {
                        ui.gameResult != "*" -> "${ui.gameResult} · ${ui.gameTermination}"
                        ui.openingName.isNotBlank() -> "${ui.openingEco} ${ui.openingName}"
                        ui.settings.showWdl && ui.currentWdl.isNotBlank() -> "WDL: ${ui.currentWdl}"
                        else -> ui.engineStatus
                    }
                    Text(
                        text = sub,
                        color = Color(0xFFB5BDC9),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.width(36.dp))
                CleanIconBtn(R.drawable.ic_settings, "Настройки") { vm.openScreen(AppScreen.SETTINGS) }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                if (ui.settings.showEvalBar) {
                    HorizontalEvalBar(
                        evalCpWhite = ui.evalCpWhite,
                        mateWhite = ui.evalMateWhite
                    )
                }
            }

            Box(modifier = Modifier.fillMaxWidth().height(104.dp)) {
                if (ui.settings.showMoveComments) {
                    CoachBubbleBlock(
                        coach = ui.activeCoach,
                        skin = ui.skin,
                        message = ui.coachMessage,
                        source = ui.coachSource
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            ChessBoardView(
                fen = ui.displayFen,
                flipped = ui.playerSide == Side.BLACK,
                theme = ui.settings.boardTheme,
                skin = ui.skin,
                coordLightHex = ui.settings.coordLightHex,
                coordDarkHex = ui.settings.coordDarkHex,
                highlightHex = ui.settings.highlightHex,
                interactive = ui.gameResult == "*" && !ui.isBotThinking,
                selectedSquare = ui.selectedSquare,
                legalTargets = ui.legalTargets,
                showLegalMoves = ui.settings.showLegalMoves,
                lastMoveUci = activeMove?.uci.orEmpty(),
                moveBadge = activeMove?.moveClass ?: MoveClass.NONE,
                moveAnim = ui.moveAnim,
                hintArrowUci = hintArrow,
                threatArrowUci = threatArrow,
                onSquareTap = { vm.onSquareTap(it) },
                onPieceDrop = { f, t -> vm.onPieceDrop(f, t) }
            )

            Spacer(Modifier.weight(1f))

            MoveRibbonBar(
                moves = ui.moves,
                currentIndex = ui.viewPlyIndex,
                skin = ui.skin,
                onSelect = { vm.jumpToPly(it) },
                onPrev = { vm.stepPrev() },
                onNext = { vm.stepNext() }
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xD80A0C10))
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                BottomControlButton(R.drawable.ic_quick_settings, "Настройки") { vm.toggleQuickSettings(true) }
                BottomControlButton(R.drawable.ic_flag, if (ui.gameResult == "*") "Сдаться" else "Новая") {
                    if (ui.gameResult == "*") vm.toggleResignDialog(true) else vm.startNewGame()
                }
                BottomControlButton(R.drawable.ic_hint, "Подсказка") { vm.requestHint() }
                BottomControlButton(R.drawable.ic_undo, "Отменить") { vm.undoLastTurn() }
            }
        }

        if (ui.showQuickSettings) {
            QuickSettingsOverlay(
                settings = ui.settings,
                onDismiss = { vm.toggleQuickSettings(false) },
                onSave = { updated ->
                    vm.updateSettings { updated }
                    vm.toggleQuickSettings(false)
                }
            )
        }

        ui.pendingPromotion?.let { promo ->
            AlertDialog(
                onDismissRequest = { vm.dismissPromotion() },
                containerColor = CardDark,
                title = { Text("Превращение пешки", color = Color.White, fontWeight = FontWeight.Bold) },
                text = {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        val options = listOf(
                            PieceType.QUEEN to if (promo.isWhite) com.github.bhlangonijr.chesslib.Piece.WHITE_QUEEN else com.github.bhlangonijr.chesslib.Piece.BLACK_QUEEN,
                            PieceType.ROOK to if (promo.isWhite) com.github.bhlangonijr.chesslib.Piece.WHITE_ROOK else com.github.bhlangonijr.chesslib.Piece.BLACK_ROOK,
                            PieceType.BISHOP to if (promo.isWhite) com.github.bhlangonijr.chesslib.Piece.WHITE_BISHOP else com.github.bhlangonijr.chesslib.Piece.BLACK_BISHOP,
                            PieceType.KNIGHT to if (promo.isWhite) com.github.bhlangonijr.chesslib.Piece.WHITE_KNIGHT else com.github.bhlangonijr.chesslib.Piece.BLACK_KNIGHT
                        )
                        options.forEach { (type, piece) ->
                            Box(
                                modifier = Modifier
                                    .size(58.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF2B313C))
                                    .clickable { vm.confirmPromotion(type) }
                                    .padding(6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                ChessPieceGraphic(piece = piece, skin = ui.skin, modifier = Modifier.fillMaxSize())
                            }
                        }
                    }
                },
                confirmButton = {}
            )
        }

        if (ui.showResignDialog) {
            AlertDialog(
                onDismissRequest = { vm.toggleResignDialog(false) },
                containerColor = CardDark,
                title = { Text("Сдаться в этой партии?", color = Color.White, fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "Партия сохранится в журнал со всей аналитикой Stockfish и комментариями тренера.",
                        color = Color(0xFFBFC6D2)
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { vm.resignGame() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFCA3431))
                    ) { Text("Сдаться", color = Color.White) }
                },
                dismissButton = {
                    TextButton(onClick = { vm.toggleResignDialog(false) }) {
                        Text("Отмена", color = Color.White)
                    }
                }
            )
        }
    }
}

@Composable
private fun QuickSettingsOverlay(
    settings: AppSettings,
    onDismiss: () -> Unit,
    onSave: (AppSettings) -> Unit
) {
    var draft by remember(settings) { mutableStateOf(settings) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x8A000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xE81A1C20), Color(0xFA14161A))))
                .clickable(enabled = false) {}
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            QuickSwitchRow("Обучение допустимым ходам", draft.showLegalMoves) {
                draft = draft.copy(showLegalMoves = it)
            }
            QuickSwitchRow("Предлагать ходы, используя стрелки", draft.showHintArrows) {
                draft = draft.copy(showHintArrows = it)
            }
            QuickSwitchRow("Показывать угрозы, используя стрелки", draft.showThreatArrows) {
                draft = draft.copy(showThreatArrows = it)
            }
            QuickSwitchRow("Шкала оценки", draft.showEvalBar) {
                draft = draft.copy(showEvalBar = it)
            }
            QuickSwitchRow("Комментарии к ходам", draft.showMoveComments) {
                draft = draft.copy(showMoveComments = it)
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { onSave(draft) },
                colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                Text("Сохранить", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun QuickSwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = Color(0xFFECEFF4), fontSize = 15.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = AccentGreen,
                uncheckedThumbColor = Color(0xFFD0D5DD),
                uncheckedTrackColor = Color(0xFF474C57)
            )
        )
    }
}

@Composable
fun MoveRibbonBar(
    moves: List<MoveRecord>,
    currentIndex: Int,
    skin: SkinBundle,
    onSelect: (Int) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    val listState = rememberLazyListState()
    LaunchedEffect(moves.size, currentIndex) {
        if (currentIndex in moves.indices) listState.animateScrollToItem(currentIndex)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xB80B0D11))
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CleanIconBtn(R.drawable.ic_prev, "Назад", onPrev)
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (moves.isEmpty()) {
                item { Text("Начало партии", color = Color(0xFF8E96A4), fontSize = 12.sp) }
            } else {
                itemsIndexed(moves) { idx, rec ->
                    val isSelected = idx == currentIndex
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .border(
                                1.dp,
                                if (isSelected) Color(0x99FFFFFF) else Color.Transparent,
                                RoundedCornerShape(6.dp)
                            )
                            .background(if (isSelected) Color(0xFF282D36) else Color.Transparent)
                            .clickable { onSelect(idx) }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (idx % 2 == 0) {
                            Text("${idx / 2 + 1}. ", color = Color(0xFF8F99A8), fontSize = 12.sp)
                        }
                        Text(
                            text = rec.san,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                        if (rec.moveClass != MoveClass.NONE) {
                            Spacer(Modifier.width(3.dp))
                            MoveBadgeGraphic(moveClass = rec.moveClass, skin = skin, modifier = Modifier.size(13.dp))
                        }
                    }
                }
            }
        }
        CleanIconBtn(R.drawable.ic_next, "Вперёд", onNext)
    }
}

@Composable
fun SettingsScreen(
    ui: GameUiState,
    vm: ChessViewModel
) {
    val s = ui.settings
    val clipboard = LocalClipboardManager.current
    var editingCoach by remember { mutableStateOf<CoachProfile?>(null) }
    var cacheToast by remember { mutableStateOf("") }
    var importDialogOpen by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }

    val bgPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            vm.copyImageToInternalStorage(uri, "bg")?.let { path ->
                vm.updateSettings { it.copy(backgroundUri = path) }
            }
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = editingCoach
        if (uri != null && target != null) {
            vm.copyImageToInternalStorage(uri, "coach")?.let { path ->
                editingCoach = target.copy(avatarUri = path)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CleanIconBtn(R.drawable.ic_back, "Назад") { vm.openScreen(AppScreen.GAME) }
            Spacer(Modifier.width(8.dp))
            Text("Настройки и Stockfish Pro", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsSectionCard("Stockfish Pro — Бот и сила") {
                Text("Режим силы бота", color = Color(0xFFB5BDC9), fontSize = 12.sp)
                Row(
                    modifier = Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BotMode.entries.forEach { mode ->
                        val active = (s.botUnlimited && mode == BotMode.MAX) || (!s.botUnlimited && s.botMode == mode.code)
                        SelectableChip(mode.titleRu, active) {
                            vm.updateSettings { cur ->
                                cur.copy(botMode = mode.code, botUnlimited = (mode == BotMode.MAX))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                if (s.botMode != "MAX" && !s.botUnlimited && s.botMode != "SKILL_LEVEL") {
                    Text("Рейтинг бота: ${s.botElo} Эло", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = s.botElo.toFloat(),
                        onValueChange = { v ->
                            val snapped = ((v / 50f).toInt() * 50).coerceIn(400, 3200)
                            vm.updateSettings { cur -> cur.copy(botElo = snapped) }
                        },
                        valueRange = 400f..3200f,
                        colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                    )
                }

                if (s.botMode == "SKILL_LEVEL") {
                    Text("Skill Level: ${s.botSkillLevel}", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = s.botSkillLevel.toFloat(),
                        onValueChange = { vm.updateSettings { cur -> cur.copy(botSkillLevel = it.toInt().coerceIn(0, 20)) } },
                        valueRange = 0f..20f,
                        colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                    )
                }

                if (s.botMode == "HUMANIZED") {
                    Text("Шум человечности: ${String.format(Locale.US, "%.2f", s.botHumanNoise)}", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = s.botHumanNoise,
                        onValueChange = { vm.updateSettings { cur -> cur.copy(botHumanNoise = it) } },
                        valueRange = 0.25f..2.0f,
                        colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                    )
                }

                Text("Время хода бота: ${s.botMoveTimeMs} мс", color = Color.White, fontSize = 13.sp)
                Slider(
                    value = s.botMoveTimeMs.toFloat(),
                    onValueChange = { vm.updateSettings { cur -> cur.copy(botMoveTimeMs = ((it / 100).toInt() * 100).coerceIn(300, 5000)) } },
                    valueRange = 300f..5000f,
                    colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                )

                Text("Глубина бота: ${s.botDepth}", color = Color.White, fontSize = 13.sp)
                Slider(
                    value = s.botDepth.toFloat(),
                    onValueChange = { vm.updateSettings { cur -> cur.copy(botDepth = it.toInt().coerceIn(4, 18)) } },
                    valueRange = 4f..18f,
                    colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                )

                Text("Дебютная книга бота (полуходов): ${s.botBookMaxPly}", color = Color.White, fontSize = 13.sp)
                Slider(
                    value = s.botBookMaxPly.toFloat(),
                    onValueChange = { vm.updateSettings { cur -> cur.copy(botBookMaxPly = it.toInt().coerceIn(0, 16)) } },
                    valueRange = 0f..16f,
                    colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                )

                Text("Цвет игрока в новой партии", color = Color(0xFFB5BDC9), fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    listOf("WHITE" to "Белые", "BLACK" to "Чёрные", "RANDOM" to "Случайно").forEach { (code, label) ->
                        SelectableChip(label, s.playerSide == code) {
                            vm.updateSettings { cur -> cur.copy(playerSide = code) }
                        }
                    }
                }
            }

            SettingsSectionCard("Stockfish Pro — Аналитик и UCI") {
                QuickSwitchRow("Детерминированный анализ (1 поток)", s.deterministicAnalysis) {
                    vm.updateSettings { cur -> cur.copy(deterministicAnalysis = it) }
                }
                QuickSwitchRow("Красные стрелки угроз (SEE)", s.computeThreats) {
                    vm.updateSettings { cur -> cur.copy(computeThreats = it) }
                }
                QuickSwitchRow("Показывать WDL (UCI_ShowWDL)", s.showWdl) {
                    vm.updateSettings { cur -> cur.copy(showWdl = it) }
                }
                QuickSwitchRow("Ponder (думать во время хода игрока)", s.ponderEnabled) {
                    vm.updateSettings { cur -> cur.copy(ponderEnabled = it) }
                }

                Text("Глубина анализа: ${s.analysisDepth}", color = Color.White, fontSize = 13.sp)
                Slider(
                    value = s.analysisDepth.toFloat(),
                    onValueChange = { vm.updateSettings { cur -> cur.copy(analysisDepth = it.toInt().coerceIn(8, 22)) } },
                    valueRange = 8f..22f,
                    colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                )

                if (!s.deterministicAnalysis) {
                    Text("Макс. время анализа: ${s.analysisMoveTimeMs} мс", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = s.analysisMoveTimeMs.toFloat(),
                        onValueChange = { vm.updateSettings { cur -> cur.copy(analysisMoveTimeMs = ((it / 100).toInt() * 100).coerceIn(300, 5000)) } },
                        valueRange = 300f..5000f,
                        colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                    )
                }

                Text("MultiPV (линий для анализа): ${s.analysisMultiPv}", color = Color.White, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                    listOf(2, 3, 4, 5).forEach { m ->
                        SelectableChip("$m", s.analysisMultiPv == m) {
                            vm.updateSettings { cur -> cur.copy(analysisMultiPv = m) }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text("Потоки CPU (Threads): ${s.engineThreads}", color = Color.White, fontSize = 13.sp)
                Slider(
                    value = s.engineThreads.toFloat(),
                    onValueChange = { vm.updateSettings { cur -> cur.copy(engineThreads = it.toInt().coerceIn(1, 8)) } },
                    valueRange = 1f..8f,
                    steps = 6,
                    colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                )

                Text("Hash (МБ): ${s.engineHashMb}", color = Color.White, fontSize = 13.sp)
                Row(
                    modifier = Modifier.padding(vertical = 4.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(64, 128, 256, 512, 1024, 2048).forEach { mb ->
                        SelectableChip("$mb", s.engineHashMb == mb) {
                            vm.updateSettings { cur -> cur.copy(engineHashMb = mb) }
                        }
                    }
                }

                Text("Move Overhead: ${s.moveOverheadMs} мс | Slow Mover: ${s.slowMover}", color = Color.White, fontSize = 13.sp)
                Slider(
                    value = s.moveOverheadMs.toFloat(),
                    onValueChange = { vm.updateSettings { cur -> cur.copy(moveOverheadMs = it.toInt().coerceIn(0, 500)) } },
                    valueRange = 0f..500f,
                    colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                )
                Slider(
                    value = s.slowMover.toFloat(),
                    onValueChange = { vm.updateSettings { cur -> cur.copy(slowMover = it.toInt().coerceIn(10, 300)) } },
                    valueRange = 10f..300f,
                    colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                )

                var syzField by remember(s.syzygyPath) { mutableStateOf(s.syzygyPath) }
                var customUciField by remember(s.customUciCommands) { mutableStateOf(s.customUciCommands) }
                DarkTextField("Путь к таблицам Syzygy", syzField) {
                    syzField = it
                    vm.updateSettings { cur -> cur.copy(syzygyPath = it.trim()) }
                }
                Spacer(Modifier.height(6.dp))
                Text("Syzygy Probe Depth: ${s.syzygyProbeDepth} | Limit: ${s.syzygyProbeLimit}", color = Color(0xFFB5BDC9), fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                DarkTextField(
                    "Произвольные UCI-команды (по одной на строку)",
                    customUciField,
                    singleLine = false,
                    minLines = 3
                ) {
                    customUciField = it
                    vm.updateSettings { cur -> cur.copy(customUciCommands = it) }
                }
            }

            SettingsSectionCard("Скин Chess.com и оформление") {
                QuickSwitchRow("Загружать внешний скин (files/skin)", s.useExternalSkin) {
                    vm.updateSettings { cur -> cur.copy(useExternalSkin = it) }
                }
                QuickSwitchRow("Обрезать верхний квадрат mipmap-фигур", s.skinPieceCropSquare) {
                    vm.updateSettings { cur -> cur.copy(skinPieceCropSquare = it) }
                }
                Text(ui.skin.statusText, color = Color(0xFF9FB0C8), fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { vm.reloadSkin() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Перечитать скин из памяти", color = AccentGreen)
                }

                Spacer(Modifier.height(10.dp))
                Text("Тема доски (GLASS использует board.png из скина)", color = Color(0xFFB5BDC9), fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    listOf("GLASS" to "Стекло/Скин", "CLASSIC" to "Классика", "WOOD" to "Дерево", "DARK" to "Тёмная")
                        .forEach { (code, title) ->
                            SelectableChip(title, s.boardTheme == code) {
                                vm.updateSettings { cur -> cur.copy(boardTheme = code) }
                            }
                        }
                }

                Spacer(Modifier.height(10.dp))
                var cLight by remember(s.coordLightHex) { mutableStateOf(s.coordLightHex) }
                var cDark by remember(s.coordDarkHex) { mutableStateOf(s.coordDarkHex) }
                var cHi by remember(s.highlightHex) { mutableStateOf(s.highlightHex) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        DarkTextField("Коорд. свет.", cLight) {
                            cLight = it; vm.updateSettings { cur -> cur.copy(coordLightHex = it) }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        DarkTextField("Коорд. тёмн.", cDark) {
                            cDark = it; vm.updateSettings { cur -> cur.copy(coordDarkHex = it) }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        DarkTextField("Подсветка", cHi) {
                            cHi = it; vm.updateSettings { cur -> cur.copy(highlightHex = it) }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { bgPicker.launch("image/*") },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2D333F)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Image(painter = painterResource(R.drawable.ic_gallery), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Свой фон", color = Color.White, fontSize = 13.sp)
                    }
                    if (s.backgroundUri != null) {
                        OutlinedButton(onClick = { vm.updateSettings { cur -> cur.copy(backgroundUri = null) } }) {
                            Text("Скин", color = Color(0xFFE07A5F))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Затемнение фона: ${(s.backgroundDim * 100).toInt()}%", color = Color.White, fontSize = 12.sp)
                Slider(
                    value = s.backgroundDim,
                    onValueChange = { vm.updateSettings { cur -> cur.copy(backgroundDim = it) } },
                    valueRange = 0f..0.85f,
                    colors = SliderDefaults.colors(thumbColor = AccentGreen, activeTrackColor = AccentGreen)
                )
            }

            SettingsSectionCard("Тренер: характер и картинка") {
                ui.coaches.forEach { coach ->
                    val isSelected = coach.id == ui.activeCoach.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) Color(0xFF263024) else Color(0xFF232831))
                            .border(1.dp, if (isSelected) AccentGreen else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable { vm.updateSettings { cur -> cur.copy(activeCoachId = coach.id) } }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val file = coach.avatarUri?.let { File(it) }?.takeIf { it.exists() }
                        when {
                            file != null -> AsyncImage(
                                model = file, contentDescription = coach.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))
                            )
                            coach.isDefault && ui.skin.coachAvatar != null -> Image(
                                bitmap = ui.skin.coachAvatar, contentDescription = coach.name,
                                modifier = Modifier.size(44.dp)
                            )
                            else -> Image(
                                painter = painterResource(R.drawable.ic_coach_cat),
                                contentDescription = coach.name, modifier = Modifier.size(44.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(coach.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                coach.systemPrompt.replace("\n", " "),
                                color = Color(0xFFA6AFBE), fontSize = 12.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = { editingCoach = coach }) {
                            Text("Изменить", color = AccentGreen, fontSize = 13.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                OutlinedButton(
                    onClick = {
                        editingCoach = CoachProfile(
                            id = 0L,
                            name = "Новый тренер",
                            systemPrompt = "Ты шахматный тренер. Пиши 1 короткое предложение на русском (до 105 символов, без эмодзи), опираясь на роли ИГРОК и ТЫ (бот) от Stockfish."
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_plus), contentDescription = null,
                        colorFilter = ColorFilter.tint(AccentGreen), modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Добавить тренера", color = AccentGreen)
                }
            }

            SettingsSectionCard("Gemini API (онлайн-тренер)") {
                var apiKeyField by remember(s.apiKey) { mutableStateOf(s.apiKey) }
                var modelField by remember(s.apiModel) { mutableStateOf(s.apiModel) }
                var endpointField by remember(s.apiEndpoint) { mutableStateOf(s.apiEndpoint) }

                DarkTextField("API-ключ", apiKeyField) {
                    apiKeyField = it; vm.updateSettings { cur -> cur.copy(apiKey = it.trim()) }
                }
                Spacer(Modifier.height(8.dp))
                DarkTextField("Основная модель", modelField) {
                    modelField = it; vm.updateSettings { cur -> cur.copy(apiModel = it.trim()) }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("gemini-3.5-flash-lite", "gemma-4-26b-a4b-it").forEach { preset ->
                        SelectableChip(preset, modelField == preset) {
                            modelField = preset; vm.updateSettings { cur -> cur.copy(apiModel = preset) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                DarkTextField("Endpoint URL", endpointField) {
                    endpointField = it; vm.updateSettings { cur -> cur.copy(apiEndpoint = it.trim()) }
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { vm.testApi() },
                    enabled = !ui.isTestingApi,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentGreen),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (ui.isTestingApi) "Проверка..." else "Тест API", color = Color.White, fontWeight = FontWeight.Bold)
                }
                if (ui.apiTestResult.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(ui.apiTestResult, color = Color(0xFFD5DCE8), fontSize = 12.sp)
                }
            }

            SettingsSectionCard("Оффлайн-кэш фраз LLM") {
                Text("Сохранено реплик: ${ui.cacheCount}", color = Color.White, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(vm.exportCacheJson()))
                            cacheToast = "Кэш скопирован (JSON)"
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Экспорт", color = Color.White, fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = { importDialogOpen = true },
                        modifier = Modifier.weight(1f)
                    ) { Text("Импорт", color = Color.White, fontSize = 12.sp) }
                    OutlinedButton(onClick = { vm.clearPhraseCache(); cacheToast = "Кэш очищен" }) {
                        Text("Очистить", color = Color(0xFFE07A5F), fontSize = 12.sp)
                    }
                }
                if (cacheToast.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(cacheToast, color = AccentGreen, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    editingCoach?.let { draft ->
        var name by remember(draft.id) { mutableStateOf(draft.name) }
        var prompt by remember(draft.id) { mutableStateOf(draft.systemPrompt) }

        AlertDialog(
            onDismissRequest = { editingCoach = null },
            containerColor = CardDark,
            title = { Text(if (draft.id == 0L) "Новый тренер" else "Редактор тренера", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val file = draft.avatarUri?.let { File(it) }?.takeIf { it.exists() }
                        if (file != null) {
                            AsyncImage(
                                model = file, contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp))
                            )
                        } else {
                            Image(painter = painterResource(R.drawable.ic_coach_cat), contentDescription = null, modifier = Modifier.size(64.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = { avatarPicker.launch("image/*") },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2D333F))
                            ) { Text("Выбрать картинку", color = Color.White, fontSize = 12.sp) }
                            if (draft.avatarUri != null) {
                                Text(
                                    "Вернуть котика", color = Color(0xFFE07A5F), fontSize = 12.sp,
                                    modifier = Modifier.clickable { editingCoach = draft.copy(avatarUri = null) }
                                )
                            }
                        }
                    }
                    DarkTextField("Имя тренера", name) { name = it }
                    DarkTextField("System Prompt (характер)", prompt, singleLine = false, minLines = 5) { prompt = it }
                    if (draft.id > 1L) {
                        TextButton(onClick = { vm.deleteCoachProfile(draft.id); editingCoach = null }) {
                            Text("Удалить тренера", color = Color(0xFFCA3431))
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { vm.saveCoachProfile(draft.copy(name = name, systemPrompt = prompt)); editingCoach = null },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentGreen)
                ) { Text("Сохранить", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { editingCoach = null }) { Text("Отмена", color = Color.White) }
            }
        )
    }

    if (importDialogOpen) {
        AlertDialog(
            onDismissRequest = { importDialogOpen = false },
            containerColor = CardDark,
            title = { Text("Импорт кэша JSON", color = Color.White) },
            text = { DarkTextField("Вставьте JSON", importText, singleLine = false, minLines = 4) { importText = it } },
            confirmButton = {
                Button(
                    onClick = { cacheToast = vm.importCacheJson(importText); importDialogOpen = false; importText = "" },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentGreen)
                ) { Text("Импортировать", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { importDialogOpen = false }) { Text("Отмена", color = Color.White) }
            }
        )
    }
}

@Composable
fun HistoryScreen(
    ui: GameUiState,
    vm: ChessViewModel
) {
    val fmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CleanIconBtn(R.drawable.ic_back, "Назад") { vm.openScreen(AppScreen.GAME) }
            Spacer(Modifier.width(8.dp))
            Text("Журнал партий", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }

        if (ui.savedGames.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Сыгранных партий пока нет.", color = Color(0xFF9AA4B4), fontSize = 14.sp)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(ui.savedGames, key = { it.id }) { game ->
                    val eloStr = if (game.botElo == 0) "MAX" else "${game.botElo}"
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CardDark)
                            .border(1.dp, Color(0xFF2E3440), RoundedCornerShape(12.dp))
                            .clickable { vm.openGameReview(game.id) }
                            .padding(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${game.coachName} ($eloStr)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Text(game.result, color = AccentGreen, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Spacer(Modifier.width(8.dp))
                            Image(
                                painter = painterResource(R.drawable.ic_trash),
                                contentDescription = "Удалить",
                                colorFilter = ColorFilter.tint(Color(0xFF9AA4B4)),
                                modifier = Modifier.size(20.dp).clickable { vm.deleteSavedGame(game.id) }
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("${fmt.format(Date(game.createdAt))} · ${game.termination} · Ходов: ${(game.movesCount + 1) / 2}", color = Color(0xFFA0A9B8), fontSize = 12.sp)
                        if (game.openingName.isNotBlank()) {
                            Text("${game.openingEco} ${game.openingName}", color = Color(0xFFD0D7E2), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("Белые: ${game.whiteAccuracy.toInt()}%", color = Color(0xFFECEFF4), fontSize = 12.sp)
                            Text("Чёрные: ${game.blackAccuracy.toInt()}%", color = Color(0xFFB5BDC9), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GameReviewScreen(
    ui: GameUiState,
    vm: ChessViewModel
) {
    val game = ui.reviewGame ?: return
    val clipboard = LocalClipboardManager.current
    var copyInfo by remember { mutableStateOf("") }

    val idx = ui.reviewPlyIndex
    val rec = if (idx in game.moves.indices) game.moves[idx] else null
    val fen = rec?.fenAfter ?: Board().fen
    val coach = ui.coaches.firstOrNull { it.id == game.coachId } ?: ui.activeCoach

    val statsOrder = listOf(
        MoveClass.BRILLIANT, MoveClass.GREAT, MoveClass.BEST, MoveClass.EXCELLENT,
        MoveClass.GOOD, MoveClass.FORCED, MoveClass.BOOK,
        MoveClass.INACCURACY, MoveClass.MISTAKE, MoveClass.MISS, MoveClass.BLUNDER
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CleanIconBtn(R.drawable.ic_back, "К журналу") { vm.openScreen(AppScreen.HISTORY) }
            Spacer(Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Разбор · ${game.coachName} (${if (game.botElo == 0) "MAX" else game.botElo})",
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp
                )
                Text(
                    "${game.result} · ${game.termination} · W ${game.whiteAccuracy.toInt()}% / B ${game.blackAccuracy.toInt()}%",
                    color = Color(0xFFA8B1C0), fontSize = 11.sp
                )
            }
            TextButton(onClick = { clipboard.setText(AnnotatedString(game.pgn)); copyInfo = "PGN скопирован" }) {
                Text("PGN", color = AccentGreen, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = { clipboard.setText(AnnotatedString(vm.exportReviewGameJson())); copyInfo = "JSON скопирован" }) {
                Text("JSON", color = Color(0xFF7FA9E8), fontWeight = FontWeight.Bold)
            }
        }

        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (copyInfo.isNotBlank()) {
                Text(copyInfo, color = AccentGreen, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp))
            }

            HorizontalEvalBar(
                evalCpWhite = rec?.evalCpAfter ?: 20,
                mateWhite = rec?.mateAfter,
                modifier = Modifier.padding(horizontal = 10.dp)
            )

            CoachBubbleBlock(
                coach = coach,
                skin = ui.skin,
                message = rec?.coachText?.ifBlank {
                    "Ход ${rec.san}: ${rec.moveClass.titleRu} (точность ${rec.accuracy.toInt()}%)."
                } ?: "Начальная позиция. Листайте ходы или нажмите на график.",
                source = rec?.coachSource ?: "CACHE"
            )

            ChessBoardView(
                fen = fen,
                flipped = game.playerColor == "B",
                theme = ui.settings.boardTheme,
                skin = ui.skin,
                coordLightHex = ui.settings.coordLightHex,
                coordDarkHex = ui.settings.coordDarkHex,
                highlightHex = ui.settings.highlightHex,
                interactive = false,
                selectedSquare = null,
                legalTargets = emptySet(),
                showLegalMoves = false,
                lastMoveUci = rec?.uci.orEmpty(),
                moveBadge = rec?.moveClass ?: MoveClass.NONE,
                moveAnim = null,
                hintArrowUci = rec?.bestMoveUci.orEmpty(),
                threatArrowUci = rec?.threatMoveUci.orEmpty(),
                onSquareTap = {},
                onPieceDrop = { _, _ -> }
            )

            MoveRibbonBar(
                moves = game.moves,
                currentIndex = idx,
                skin = ui.skin,
                onSelect = { vm.setReviewPly(it) },
                onPrev = { vm.setReviewPly(idx - 1) },
                onNext = { vm.setReviewPly(idx + 1) }
            )

            if (rec != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CardDark)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MoveBadgeGraphic(rec.moveClass, ui.skin, Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("${rec.san} — ${rec.moveClass.titleRu}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Text(
                        "Оценка: ${MoveAnalyzer.formatEval(rec.evalCpBefore, rec.mateBefore)} -> ${MoveAnalyzer.formatEval(rec.evalCpAfter, rec.mateAfter)} · Глубина: ${rec.depth} · Точность: ${rec.accuracy.toInt()}%",
                        color = Color(0xFFB5BDC9), fontSize = 12.sp
                    )
                    if (rec.wdl.isNotBlank() || rec.pv2DiffWin > 0.0 || rec.seeSac != 0) {
                        Text(
                            buildString {
                                if (rec.wdl.isNotBlank()) append("WDL: ${rec.wdl}  ")
                                if (rec.pv2DiffWin > 0.0) append("PV2: -${String.format(Locale.US, "%.1f", rec.pv2DiffWin)}%  ")
                                if (rec.seeSac != 0) append("SEE: ${rec.seeSac}")
                            }.trim(),
                            color = Color(0xFF9FB0C8), fontSize = 11.sp
                        )
                    }
                    if (rec.bestMoveSan.isNotBlank()) {
                        Text("Лучший ход: ${rec.bestMoveSan}", color = Color(0xFF81B64C), fontSize = 12.sp)
                    }
                    if (rec.threatMoveSan.isNotBlank()) {
                        Text("Угроза соперника: ${rec.threatMoveSan}", color = Color(0xFFE57373), fontSize = 12.sp)
                    }
                    Text("Источник реплики: ${rec.coachSource}", color = Color(0xFF8D96A5), fontSize = 11.sp)
                }
            }

            Column(modifier = Modifier.padding(horizontal = 12.dp)) {
                Text("График оценки Stockfish", color = Color(0xFFB5BDC9), fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                EvalHistoryGraph(moves = game.moves, selectedIndex = idx, onSelectPly = { vm.setReviewPly(it) })
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CardDark)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("Классификация", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("Белые", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.width(54.dp))
                    Text("Чёрные", color = Color(0xFFB5BDC9), fontWeight = FontWeight.Bold, modifier = Modifier.width(60.dp))
                }
                HorizontalDivider(color = Color(0xFF2E3440))
                statsOrder.forEach { cls ->
                    val wCnt = game.moves.count { it.side == "W" && it.moveClass == cls }
                    val bCnt = game.moves.count { it.side == "B" && it.moveClass == cls }
                    if (wCnt > 0 || bCnt > 0) {
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            MoveBadgeGraphic(cls, ui.skin, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(cls.titleRu, color = Color(0xFFDCE2EC), fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text("$wCnt", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(54.dp))
                            Text("$bCnt", color = Color(0xFFB5BDC9), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(60.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CleanIconBtn(resId: Int, desc: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Image(painter = painterResource(resId), contentDescription = desc, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun BottomControlButton(resId: Int, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Image(painter = painterResource(resId), contentDescription = label, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = Color(0xFFD5DCE6), fontSize = 11.sp)
    }
}

@Composable
private fun SettingsSectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardDark)
            .border(1.dp, Color(0xFF2B313C), RoundedCornerShape(14.dp))
            .padding(14.dp)
    ) {
        Text(title, color = AccentGreen, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun SelectableChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) AccentGreen else Color(0xFF2A303C))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun DarkTextField(
    label: String,
    value: String,
    singleLine: Boolean = true,
    minLines: Int = 1,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 11.sp) },
        singleLine = singleLine,
        minLines = minLines,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color(0xFFE0E5EE),
            focusedBorderColor = AccentGreen,
            unfocusedBorderColor = Color(0xFF3E4554),
            focusedLabelColor = AccentGreen,
            unfocusedLabelColor = Color(0xFF9AA4B4)
        ),
        modifier = Modifier.fillMaxWidth()
    )
}
