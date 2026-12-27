package ru.chezok.catchess.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.chezok.catchess.R
import ru.chezok.catchess.core.designsystem.components.CatCard
import ru.chezok.catchess.core.designsystem.icons.CatChessIcons
import ru.chezok.catchess.core.designsystem.theme.CatChessPalette
import ru.chezok.catchess.core.designsystem.theme.CatChessShapeTokens
import ru.chezok.catchess.core.designsystem.theme.CatChessSpacing

@Composable
fun HomeScreen(
    onPlayClick: () -> Unit,
    onReviewLatestClick: () -> Unit,
    onJournalClick: () -> Unit,
    onStockfishProClick: () -> Unit,
    onSkinsClick: () -> Unit,
    onAiCoachClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CatChessPalette.BgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.cat_chess_logo),
                        contentDescription = "CatChessCoach",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, CatChessPalette.BorderSubtle, RoundedCornerShape(14.dp)),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "CatChessCoach",
                            style = MaterialTheme.typography.headlineSmall,
                            color = CatChessPalette.TextPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Stockfish ARM64 + ИИ-тренер",
                            style = MaterialTheme.typography.bodySmall,
                            color = CatChessPalette.TextSecondary,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CatChessShapeTokens.RadiusMd)
                        .background(CatChessPalette.BgSurface)
                        .border(1.dp, CatChessPalette.BorderSubtle, CatChessShapeTokens.RadiusMd)
                        .clickable(onClick = onSettingsClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = CatChessIcons.Settings,
                        contentDescription = "Настройки",
                        tint = CatChessPalette.TextPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onPlayClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = CatChessShapeTokens.RadiusMd,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CatChessPalette.AccentPrimary,
                    contentColor = CatChessPalette.OnAccent,
                ),
            ) {
                Icon(
                    imageVector = CatChessIcons.Play,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Играть с CatChessCoach",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeQuickTile(
                    title = "Разбор партии",
                    subtitle = "Game Review и SEE",
                    icon = CatChessIcons.Review,
                    accent = CatChessPalette.ClassBrilliant,
                    onClick = onReviewLatestClick,
                    modifier = Modifier.weight(1f),
                )
                HomeQuickTile(
                    title = "Журнал",
                    subtitle = "Партии и PGN",
                    icon = CatChessIcons.Journal,
                    accent = CatChessPalette.ClassGreat,
                    onClick = onJournalClick,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Инструменты и настройка",
                style = MaterialTheme.typography.titleSmall,
                color = CatChessPalette.TextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        item {
            HomeMenuRow(
                title = "Stockfish Pro",
                subtitle = "Потоки, Hash, MultiPV, NNUE и Syzygy",
                icon = CatChessIcons.Cpu,
                onClick = onStockfishProClick,
            )
        }

        item {
            HomeMenuRow(
                title = "Скины и звуки",
                subtitle = "Темы доски, импорт паков Chess.com и аудио",
                icon = CatChessIcons.Palette,
                onClick = onSkinsClick,
            )
        }

        item {
            HomeMenuRow(
                title = "Профили ИИ-тренера",
                subtitle = "CatChessCoach, Gemini fallback и офлайн-кэш",
                icon = CatChessIcons.Coach,
                onClick = onAiCoachClick,
            )
        }

        item {
            Spacer(Modifier.height(CatChessSpacing.Space2))
            CatCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Архитектурные инварианты",
                        style = MaterialTheme.typography.labelLarge,
                        color = CatChessPalette.TextPrimary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Zero-Jump доска, 100% векторная графика без эмодзи, локальный SQLite-кэш и нативный ARM64 движок с 16 KB выравниванием.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CatChessPalette.TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeQuickTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CatCard(
        modifier = modifier
            .height(112.dp)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CatChessShapeTokens.RadiusSm)
                    .background(CatChessPalette.BgRecessed),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = CatChessPalette.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = CatChessPalette.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun HomeMenuRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    CatCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CatChessShapeTokens.RadiusSm)
                    .background(CatChessPalette.BgRecessed),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = CatChessPalette.AccentPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = CatChessPalette.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = CatChessPalette.TextSecondary,
                )
            }
            Icon(
                imageVector = CatChessIcons.Next,
                contentDescription = null,
                tint = CatChessPalette.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
