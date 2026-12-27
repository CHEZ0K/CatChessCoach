package ru.chezok.catchess

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import ru.chezok.catchess.core.designsystem.theme.CatChessTheme
import ru.chezok.catchess.core.skins.PieceRendererCache
import ru.chezok.catchess.core.skins.SkinManager
import ru.chezok.catchess.ui.CatChessNavGraph
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var skinManager: SkinManager
    @Inject lateinit var pieceRendererCache: PieceRendererCache

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val activeSkin by skinManager.activeSkin.collectAsStateWithLifecycle()
            val coachAvatar = painterResource(R.drawable.cat_chess_avatar)
            CatChessTheme {
                CatChessNavGraph(
                    coachAvatarPainter = coachAvatar,
                    pieceRendererCache = pieceRendererCache,
                    activeBoardTheme = activeSkin.boardTheme,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
