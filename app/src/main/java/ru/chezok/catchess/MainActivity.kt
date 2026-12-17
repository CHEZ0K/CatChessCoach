package ru.chezok.catchess

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: ChessViewModel = viewModel()
            val ui by vm.ui.collectAsState()

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF7FA650),
                    background = Color(0xFF14161A),
                    surface = Color(0xFF1E222A)
                )
            ) {
                BackHandler(enabled = ui.screen != AppScreen.GAME || ui.showQuickSettings) {
                    when {
                        ui.showQuickSettings -> vm.toggleQuickSettings(false)
                        ui.screen == AppScreen.REVIEW -> vm.openScreen(AppScreen.HISTORY)
                        else -> vm.openScreen(AppScreen.GAME)
                    }
                }

                when (ui.screen) {
                    AppScreen.GAME -> GameScreen(ui = ui, vm = vm)
                    AppScreen.SETTINGS -> SettingsScreen(ui = ui, vm = vm)
                    AppScreen.HISTORY -> HistoryScreen(ui = ui, vm = vm)
                    AppScreen.REVIEW -> GameReviewScreen(ui = ui, vm = vm)
                }
            }
        }
    }
}
