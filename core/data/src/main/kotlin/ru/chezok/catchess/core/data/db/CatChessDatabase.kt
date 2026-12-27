package ru.chezok.catchess.core.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        GameEntity::class,
        GameFtsEntity::class,
        GameMoveEntity::class,
        MoveAnalysisEntity::class,
        PositionEvalCacheEntity::class,
        CoachProfileEntity::class,
        CoachCacheEntity::class,
        SkinEntity::class,
        UserStatsDailyEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(CatChessTypeConverters::class)
abstract class CatChessDatabase : RoomDatabase() {
    abstract fun gameDao(): GameDao
    abstract fun gameMoveDao(): GameMoveDao
    abstract fun moveAnalysisDao(): MoveAnalysisDao
    abstract fun positionEvalCacheDao(): PositionEvalCacheDao
    abstract fun coachProfileDao(): CoachProfileDao
    abstract fun coachCacheDao(): CoachCacheDao
    abstract fun skinDao(): SkinDao
    abstract fun userStatsDao(): UserStatsDao

    companion object {
        const val DB_NAME = "catchess_coach.db"
        const val BUILTIN_DEFAULT_SKIN_ID = "builtin_dark_classic"

        /**
         * Builds the Room database configured with WAL journaling, foreign keys,
         * partial unique indexes, and performance PRAGMAs.
         *
         * Destructive migration fallback is intentionally forbidden to prevent
         * any loss of user games or analyses.
         */
        fun create(context: Context): CatChessDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                CatChessDatabase::class.java,
                DB_NAME
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addCallback(DatabaseCallback())
                .build()

        internal class DatabaseCallback : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                db.execSQL("PRAGMA auto_vacuum = INCREMENTAL")
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS idx_game_moves_mainline_unique
                    ON game_moves(gameId, ply) WHERE isMainLine = 1
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE UNIQUE INDEX IF NOT EXISTS idx_skins_single_active
                    ON skins(isActive) WHERE isActive = 1
                    """.trimIndent()
                )
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                if (!db.isWriteAheadLoggingEnabled) {
                    db.enableWriteAheadLogging()
                }
                db.execSQL("PRAGMA foreign_keys = ON")
                db.execSQL("PRAGMA synchronous = NORMAL")
                db.execSQL("PRAGMA busy_timeout = 5000")
                db.execSQL("PRAGMA cache_size = -16384")
                db.execSQL("PRAGMA temp_store = MEMORY")
                db.execSQL("PRAGMA mmap_size = 67108864")
            }
        }
    }
}
