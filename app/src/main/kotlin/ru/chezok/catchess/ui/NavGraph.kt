package ru.chezok.catchess.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import ru.chezok.catchess.core.skins.BoardTheme
import ru.chezok.catchess.core.skins.PieceRendererCache
import ru.chezok.catchess.feature.journal.JournalRoute
import ru.chezok.catchess.feature.play.PlayRoute
import ru.chezok.catchess.feature.review.ReviewRoute
import ru.chezok.catchess.feature.settings.AiCoachSettingsRoute
import ru.chezok.catchess.feature.settings.SettingsHubRoute
import ru.chezok.catchess.feature.settings.SkinManagerRoute
import ru.chezok.catchess.feature.settings.StockfishProRoute

object CatChessRoutes {
    const val HOME = "home"
    const val PLAY = "play"
    const val REVIEW = "review/{gameId}"
    const val JOURNAL = "journal"
    const val SETTINGS_HUB = "settings"
    const val STOCKFISH_PRO = "settings/stockfish"
    const val SKINS = "settings/skins"
    const val AI_COACH = "settings/coach"

    fun review(gameId: Long): String = "review/$gameId"
}

@Composable
fun CatChessNavGraph(
    coachAvatarPainter: Painter,
    pieceRendererCache: PieceRendererCache,
    activeBoardTheme: BoardTheme,
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = CatChessRoutes.HOME,
        modifier = modifier,
    ) {
        composable(CatChessRoutes.HOME) {
            HomeScreen(
                onPlayClick = { navController.navigate(CatChessRoutes.PLAY) },
                onReviewLatestClick = { navController.navigate(CatChessRoutes.review(0L)) },
                onJournalClick = { navController.navigate(CatChessRoutes.JOURNAL) },
                onStockfishProClick = { navController.navigate(CatChessRoutes.STOCKFISH_PRO) },
                onSkinsClick = { navController.navigate(CatChessRoutes.SKINS) },
                onAiCoachClick = { navController.navigate(CatChessRoutes.AI_COACH) },
                onSettingsClick = { navController.navigate(CatChessRoutes.SETTINGS_HUB) },
            )
        }

        composable(CatChessRoutes.PLAY) {
            PlayRoute(
                onNavigateBack = { navController.popBackStack() },
                onOpenReview = { gameId ->
                    navController.navigate(CatChessRoutes.review(gameId))
                },
                onOpenSettings = { navController.navigate(CatChessRoutes.STOCKFISH_PRO) },
                coachAvatarPainter = coachAvatarPainter,
                pieceRendererCache = pieceRendererCache,
                boardTheme = activeBoardTheme,
            )
        }

        composable(
            route = CatChessRoutes.REVIEW,
            arguments = listOf(
                navArgument("gameId") {
                    type = NavType.LongType
                    defaultValue = 0L
                },
            ),
        ) {
            ReviewRoute(
                onNavigateBack = { navController.popBackStack() },
                pieceRendererCache = pieceRendererCache,
                boardTheme = activeBoardTheme,
            )
        }

        composable(CatChessRoutes.JOURNAL) {
            JournalRoute(
                onOpenReview = { gameId ->
                    navController.navigate(CatChessRoutes.review(gameId))
                },
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(CatChessRoutes.SETTINGS_HUB) {
            SettingsHubRoute(
                onOpenStockfishPro = { navController.navigate(CatChessRoutes.STOCKFISH_PRO) },
                onOpenSkinsAndSounds = { navController.navigate(CatChessRoutes.SKINS) },
                onOpenAiCoach = { navController.navigate(CatChessRoutes.AI_COACH) },
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(CatChessRoutes.STOCKFISH_PRO) {
            StockfishProRoute(
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(CatChessRoutes.SKINS) {
            SkinManagerRoute(
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(CatChessRoutes.AI_COACH) {
            AiCoachSettingsRoute(
                onNavigateBack = { navController.popBackStack() },
                coachAvatarPainter = coachAvatarPainter,
            )
        }
    }
}
