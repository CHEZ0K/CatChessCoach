package ru.chezok.catchess.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import ru.chezok.catchess.core.ai.ApiKeyVault
import ru.chezok.catchess.core.ai.CoachCacheRepository
import ru.chezok.catchess.core.ai.CoachService
import ru.chezok.catchess.core.ai.GeminiFallbackOrchestrator
import ru.chezok.catchess.core.ai.GeminiProvider
import ru.chezok.catchess.core.ai.KeystoreTinkApiKeyVault
import ru.chezok.catchess.core.ai.LlmProvider
import ru.chezok.catchess.core.ai.OpenAiCompatibleProvider
import ru.chezok.catchess.core.ai.ProviderType
import ru.chezok.catchess.core.analysis.AnalysisCacheRepository
import ru.chezok.catchess.core.analysis.AnalysisPipeline
import ru.chezok.catchess.core.analysis.EngineAnalysisPort
import ru.chezok.catchess.core.analysis.OpeningBookPort
import ru.chezok.catchess.core.analytics.StaticExchangeEvaluator
import ru.chezok.catchess.core.analytics.TacticalMotifDetector
import ru.chezok.catchess.core.data.db.CatChessDatabase
import ru.chezok.catchess.core.data.db.CoachCacheDao
import ru.chezok.catchess.core.data.db.CoachProfileDao
import ru.chezok.catchess.core.data.db.PositionEvalCacheDao
import ru.chezok.catchess.core.data.repository.GameJournalRepository
import ru.chezok.catchess.core.data.repository.GameJournalRepositoryImpl
import ru.chezok.catchess.core.data.repository.JournalStatsAggregator
import ru.chezok.catchess.core.data.repository.PgnIoService
import ru.chezok.catchess.core.data.repository.RoomAnalysisCacheAdapter
import ru.chezok.catchess.core.engine.AndroidSyzygyManager
import ru.chezok.catchess.core.engine.BotPersonalityEngine
import ru.chezok.catchess.core.engine.BuiltInEcoOpeningDetector
import ru.chezok.catchess.core.engine.ChessEngine
import ru.chezok.catchess.core.engine.CpuDetector
import ru.chezok.catchess.core.engine.DefaultBotPersonalityEngine
import ru.chezok.catchess.core.engine.EcoOpeningDetector
import ru.chezok.catchess.core.engine.NnueAssetInstaller
import ru.chezok.catchess.core.engine.ProcessUciTransport
import ru.chezok.catchess.core.engine.StockfishEngine
import ru.chezok.catchess.core.engine.SyzygyManager
import ru.chezok.catchess.core.engine.UciTransportFactory
import ru.chezok.catchess.core.skins.ChessAudioEngine
import ru.chezok.catchess.core.skins.PieceRendererCache
import ru.chezok.catchess.core.skins.SkinLoader
import ru.chezok.catchess.core.skins.SkinManager
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModules {

    // --- Database & Repositories ---

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): CatChessDatabase =
        CatChessDatabase.create(context)

    @Provides
    fun provideCoachProfileDao(db: CatChessDatabase): CoachProfileDao = db.coachProfileDao()

    @Provides
    fun provideCoachCacheDao(db: CatChessDatabase): CoachCacheDao = db.coachCacheDao()

    @Provides
    fun providePositionEvalCacheDao(db: CatChessDatabase): PositionEvalCacheDao = db.positionEvalCacheDao()

    @Provides
    @Singleton
    fun provideStatsAggregator(db: CatChessDatabase): JournalStatsAggregator =
        JournalStatsAggregator(db)

    @Provides
    @Singleton
    fun provideGameJournalRepository(
        db: CatChessDatabase,
        statsAggregator: JournalStatsAggregator,
    ): GameJournalRepository = GameJournalRepositoryImpl(db, statsAggregator)

    @Provides
    @Singleton
    fun providePgnIoService(
        db: CatChessDatabase,
        statsAggregator: JournalStatsAggregator,
    ): PgnIoService = PgnIoService(db, statsAggregator)

    // --- Engine, Syzygy, Opening Book & Bots ---

    @Provides
    @Singleton
    fun provideUciTransportFactory(@ApplicationContext context: Context): UciTransportFactory =
        UciTransportFactory {
            ProcessUciTransport(
                nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
                workDir = File(context.filesDir, "engine").apply { mkdirs() },
                ioDispatcher = Dispatchers.IO,
            )
        }

    @Provides
    @Singleton
    fun provideChessEngine(
        @ApplicationContext context: Context,
        transportFactory: UciTransportFactory,
    ): ChessEngine = StockfishEngine(
        transportFactory = transportFactory,
        cpuCapabilitiesProvider = {
            CpuDetector.detect(File(context.applicationInfo.nativeLibraryDir))
        },
        nnuePathsProvider = {
            NnueAssetInstaller.installFromAssets(context)
        },
    )

    @Provides
    @Singleton
    fun provideSyzygyManager(
        @ApplicationContext context: Context,
        chessEngine: ChessEngine,
    ): SyzygyManager = AndroidSyzygyManager(
        context = context,
        beforeDirectoryMutation = {
            // Protect Stockfish from SIGBUS if tablebases are mutated while loaded.
            chessEngine.applyOptions(mapOf("SyzygyPath" to ""))
        },
    )

    @Provides
    @Singleton
    fun provideEcoOpeningDetector(): EcoOpeningDetector = BuiltInEcoOpeningDetector()

    @Provides
    @Singleton
    fun provideBotPersonalityEngine(): BotPersonalityEngine = DefaultBotPersonalityEngine()

    // --- Analysis Pipeline ---

    @Provides
    @Singleton
    fun provideEngineAnalysisPort(chessEngine: ChessEngine): EngineAnalysisPort =
        EngineAnalysisAdapter(chessEngine)

    @Provides
    @Singleton
    fun provideOpeningBookPort(ecoOpeningDetector: EcoOpeningDetector): OpeningBookPort =
        EcoOpeningBookAdapter(ecoOpeningDetector)

    @Provides
    @Singleton
    fun provideAnalysisCacheRepository(dao: PositionEvalCacheDao): AnalysisCacheRepository =
        RoomAnalysisCacheAdapter(dao)

    @Provides
    @Singleton
    fun provideAnalysisPipeline(
        enginePort: EngineAnalysisPort,
        cacheRepository: AnalysisCacheRepository,
        openingBookPort: OpeningBookPort,
    ): AnalysisPipeline {
        val see = StaticExchangeEvaluator()
        val motifDetector = TacticalMotifDetector(see)
        return AnalysisPipeline(
            engine = enginePort,
            cacheRepository = cacheRepository,
            openingBook = openingBookPort,
            seeProvider = { posBefore, move -> see.evaluate(posBefore, move) },
            motifProvider = { posBefore, posAfter, move, _, _, _, _ ->
                motifDetector.detect(posBefore, posAfter, move).map { it.motif }
            },
        )
    }

    // --- Skins & Audio ---

    @Provides
    @Singleton
    fun provideSkinLoader(@ApplicationContext context: Context): SkinLoader = SkinLoader(context)

    @Provides
    @Singleton
    fun providePieceRendererCache(@ApplicationContext context: Context): PieceRendererCache =
        PieceRendererCache(context)

    @Provides
    @Singleton
    fun provideChessAudioEngine(@ApplicationContext context: Context): ChessAudioEngine =
        ChessAudioEngine(context)

    @Provides
    @Singleton
    fun provideSkinManager(
        @ApplicationContext context: Context,
        skinLoader: SkinLoader,
        rendererCache: PieceRendererCache,
        audioEngine: ChessAudioEngine,
    ): SkinManager = SkinManager(
        context = context,
        skinLoader = skinLoader,
        rendererCache = rendererCache,
        audioEngine = audioEngine,
    )

    // --- AI Coach & Secure Vault ---

    @Provides
    @Singleton
    fun provideApiKeyVault(@ApplicationContext context: Context): ApiKeyVault =
        KeystoreTinkApiKeyVault(context)

    @Provides
    @Singleton
    fun provideLlmProviders(): Map<ProviderType, @JvmSuppressWildcards LlmProvider> = mapOf(
        ProviderType.GEMINI to GeminiProvider(),
        ProviderType.OPENAI_COMPATIBLE to OpenAiCompatibleProvider(),
    )

    @Provides
    @Singleton
    fun provideFallbackOrchestrator(
        providers: Map<ProviderType, @JvmSuppressWildcards LlmProvider>,
        apiKeyVault: ApiKeyVault,
    ): GeminiFallbackOrchestrator = GeminiFallbackOrchestrator(
        providers = providers,
        apiKeyVault = apiKeyVault,
    )

    @Provides
    @Singleton
    fun provideCoachCacheRepository(dao: CoachCacheDao): CoachCacheRepository =
        AiRoomCoachCacheRepository(dao)

    @Provides
    @Singleton
    fun provideCoachService(
        orchestrator: GeminiFallbackOrchestrator,
        cacheRepository: CoachCacheRepository,
    ): CoachService = CoachService(
        orchestrator = orchestrator,
        cacheRepository = cacheRepository,
    )
}
