package ru.chezok.catchess

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.StrictMode
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import ru.chezok.catchess.core.engine.ChessEngine
import ru.chezok.catchess.core.engine.MemoryPressureLevel
import ru.chezok.catchess.core.skins.PieceRendererCache
import javax.inject.Inject

@HiltAndroidApp
class CatChessApplication : Application() {

    @Inject lateinit var pieceRendererCache: PieceRendererCache
    @Inject lateinit var chessEngine: ChessEngine

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedSqlLiteObjects()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build(),
            )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        pieceRendererCache.onTrimMemory(level)
        val pressure = when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> MemoryPressureLevel.CRITICAL
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> MemoryPressureLevel.MODERATE
            else -> MemoryPressureLevel.NONE
        }
        if (pressure != MemoryPressureLevel.NONE) {
            appScope.launch {
                chessEngine.onMemoryPressure(pressure)
            }
        }
    }
}
