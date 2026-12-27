# Архитектура системы, Quality Gate 1 и CI/CD (`CatChessCoach`)

**Агент 10:** Главный интегратор, архитектор, QA-инженер и DevOps (`System Integrator & CI/CD Engineer`)  
**Проект:** CatChessCoach (`ru.chezok.catchess`)  
**Статус:** Фаза 1 завершена — **Quality Gate 1: ПРОЙДЕН (с утверждённой гармонизацией констант)**

---

## 1. Итоги аудита Фазы 1 (Quality Gate 1)

Проверены все 9 исследовательских документов (11 950 строк вместе с `docs/README.md`).

| # | Документ | Агент | Строки | Эмодзи | Статус |
|---|----------|-------|--------|--------|--------|
| 0 | `docs/README.md` | Оркестратор | 70 | 0 | Принято |
| 1 | `docs/engine/01_native_uci_architecture.md` | Агент 1 | 805 | 0 | Принято (ADR-001) |
| 2 | `docs/engine/02_stockfish_tuning_guide.md` | Агент 2 | 1 034 | 0 | Принято |
| 3 | `docs/engine/03_syzygy_books_calibration.md` | Агент 3 | 1 183 | 0 | Принято |
| 4 | `docs/engine/04_eval_see_classification_math.md` | Агент 4 | 1 216 | 0 | Принято (палитра согласована ниже) |
| 5 | `docs/engine/05_rules_and_analysis_pipeline.md` | Агент 5 | 1 177 | 0 | Принято |
| 6 | `docs/ui/06_ui_architecture_and_invariants.md` | Агент 6 | 1 255 | 0 | Принято (эталон палитры WCAG AA) |
| 7 | `docs/assets/07_skin_loader_spec.md` | Агент 7 | 1 468 | 0 | Принято |
| 8 | `docs/ai/08_ai_coach_and_fallback_spec.md` | Агент 8 | 1 475 | 0 | Принято |
| 9 | `docs/data/09_database_and_journal_spec.md` | Агент 9 | 2 267 | 0 | Принято (палитра согласована ниже) |

### 1.1 Матрица гармонизации межмодульных расхождений (Single Source of Truth)

Аудит выявил 6 точечных расхождений между независимыми отчётами. Все они закрыты единым решением до начала Фазы 2:

| № | Область | Расхождение в отчётах | Утверждённое единое решение (SSoT) |
|---|---------|----------------------|------------------------------------|
| 1 | **Палитра 10 категорий классификации ходов** | `04` использовал `#CA3431` / `#1BB2A6`, `09` — `#CA3431` / `#1BADA6`, `06` — WCAG 2.1 AA палитру (`#FF6E5E`, `#26C2A3`, и т.д.) | **Эталон — палитра Агента 6 (`06`)**, гарантирующая контраст `>= 4.91:1` на `#312E2B` и `>= 6.83:1` для глифа `#121210` (единая для UI-бейджей, `EvalGraph`, таблиц и аналитики) |
| 2 | **Каталог хранения Syzygy** | `01` упомянул `filesDir/syzygy/`, `03` задал `getExternalFilesDir("syzygy")/{345,6man}` | **`context.getExternalFilesDir("syzygy")/{345,6man}`** (с fallback на `filesDir/syzygy` при `null`), поддержка нескольких POSIX-путей через `:` для microSD |
| 3 | **Дефолт `SyzygyProbeLimit`** | В справочниках встречаются `6` (SF16) и `7` (SF17+) | **Дефолт движка = `7`** (как в SF 17/17.1/18), эффективное значение в `StockfishProConfig` **автоматически ограничивается `maxWdlPieces`** реально установленных таблиц (если таблиц нет — `SyzygyPath = ""`) |
| 4 | **Перспектива оценки (`Score` / `WDL`)** | `01` отдаёт UCI `SIDE_TO_MOVE`, `04` считает `WHITE_POV` и `MOVER_POV` | Строгое разделение типов: `UciScore` (в `:core:engine`, всегда `SIDE_TO_MOVE`), `EvalPoint` (в `:core:analytics` / `:core:analysis`, явно хранит `whiteCp` / `whiteMate` / `moverWinPct`) |
| 5 | **Polyglot Zobrist turn XOR** | Уточнение по канонической спеке `book_format.html` | **`Random64[780]` XOR-ится ТОЛЬКО при ходе белых**; эталон `startpos = 0x463b96181691fc9cUL` обязателен в unit-тесте |
| 6 | **Хранение API-ключей и длина `CoachReply`** | `08` описал `Keystore + DataStore/Tink` с совместимостью с устаревающим `EncryptedSharedPreferences` | Каноническая реализация `ApiKeyVault` — **Android Keystore + Tink (AEAD) + Proto/Preferences DataStore**; `headline <= 45` символов, жёстко совместимо с `CoachBannerSlot (68dp)` и `MoveCard (76dp)` |

### 1.2 Каноническая таблица классификации ходов (единая для `04`, `06`, `08`, `09`)

| Код `MoveClassification` | Символ / бейдж | NAG | Цвет (WCAG AA) | Глиф | Условие / порог |
|--------------------------|----------------|-----|----------------|------|-----------------|
| `BOOK` | `BK` (контур книги) | — | `#D5A47D` | `#121210` | Найден в ECO / Polyglot |
| `BRILLIANT` | `!!` | `$3` | `#26C2A3` | `#121210` | Жертва (`SEE < -50` или тихая `<= -250`), не тривиальный разгром, `delta <= 2.5%`, `after >= 45%` |
| `GREAT` | `!` | `$1` | `#74A9D8` | `#121210` | `MultiPV >= 2`, `gap(PV1-PV2) >= 15%`, `delta <= 2.0%`, не `isForced` |
| `BEST` | `★` (5-конечная звезда) | — | `#81B64C` | `#121210` | `PV1` или `delta <= 0.5%` |
| `EXCELLENT` | `EX` (галочка) | — | `#9BC25B` | `#121210` | `0.5% < delta <= 2.0%` |
| `GOOD` | `GD` (круг-точка) | — | `#8DA870` | `#121210` | `2.0% < delta <= 5.0%` |
| `MISS` | `×` (косой крест) | — | `#FF8066` | `#121210` | `before >= 75%` или мат, `delta >= 15%`, `after >= 40%` |
| `INACCURACY` | `?!` | `$6` | `#F7C631` | `#121210` | `5.0% < delta <= 10.0%` |
| `MISTAKE` | `?` | `$2` | `#FFA459` | `#121210` | `10.0% < delta <= 20.0%` |
| `BLUNDER` | `??` | `$4` | `#FF6E5E` | `#121210` | `delta > 20.0%`, либо `after < 40%` при потере победы/мата, либо зевок мата |

---

## 2. Multi-Module архитектура Gradle и граф зависимостей

Для чистоты компиляции, отсутствия циклических зависимостей и мгновенного запуска JVM/Perft-тестов без Android-эмулятора утверждается структура с выделением чистых Kotlin/JVM-модулей:

```mermaid
flowchart TD
    app[":app (DI, Navigation, StrictMode)"]

    subgraph features["Feature layer (Compose, Zero-Jump)"]
        f_play[":feature:play"]
        f_review[":feature:review"]
        f_journal[":feature:journal"]
        f_settings[":feature:settings"]
    end

    subgraph ui_shared["Shared UI layer"]
        core_ui[":core:designsystem (Palette, Vectors, BoardCanvas, EvalBar)"]
    end

    subgraph core_android["Core Android modules"]
        core_engine[":core:engine (Stockfish ARM64, UCI FSM, Syzygy, Polyglot, ECO, Bots)"]
        core_skins[":core:skins (SkinLoader, SVG Cache, SoundPool)"]
        core_ai[":core:ai (Gemini Fallback, ApiKeyVault, CoachProfiles)"]
        core_data[":core:data (Room DB, FTS4, PGN I/O, Repositories)"]
    end

    subgraph core_jvm["Core Pure Kotlin/JVM modules (fast unit + Perft tests)"]
        core_chess[":core:chess (Bitboards, Zobrist, FEN/UCI/SAN/PGN, Perft)"]
        core_analytics[":core:analytics (WDL, Win%, Accuracy, SEE, Classifier, Motifs)"]
        core_analysis[":core:analysis (2-pass Game Review, Threat Arrow, Explorer)"]
    end

    app --> f_play & f_review & f_journal & f_settings
    app --> core_engine & core_skins & core_ai & core_data & core_analysis

    f_play --> core_ui & core_chess & core_engine & core_skins & core_ai & core_data & core_analytics
    f_review --> core_ui & core_chess & core_analysis & core_analytics & core_skins & core_ai & core_data
    f_journal --> core_ui & core_data & core_chess & core_analytics
    f_settings --> core_ui & core_engine & core_skins & core_ai & core_data

    core_ui --> core_chess & core_analytics & core_skins
    core_analysis --> core_chess & core_analytics
    core_analytics --> core_chess
    core_engine --> core_chess
    core_ai --> core_chess & core_analytics
    core_data --> core_chess & core_analytics & core_analysis & core_ai
```

**Ключевые архитектурные правила:**
1. **Pure JVM изоляция:** `:core:chess`, `:core:analytics` и `:core:analysis` **не имеют зависимости от Android SDK**. Это позволяет гонять Perft, SEE, классификатор ходов и двухпроходный пайплайн (на mock-порте `EngineAnalysisPort`) за секунды в CI.
2. **Порты и адаптеры:** `:core:analysis` объявляет `EngineAnalysisPort`, `AnalysisCacheRepository`, `OpeningBookPort`, `MoveClassifierPort`, а `:app` связывает их через Hilt с `:core:engine`, `:core:data` и `:core:analytics`.
3. **MVI / Unidirectional Data Flow:** каждый экран держит `StateFlow<UiState>` (`@Immutable` из `kotlinx.collections.immutable`), одноразовые события передаются через `Channel<UiEffect>`.
4. **Версии стека (фиксируются в `gradle/libs.versions.toml`):**
   - Kotlin `2.1.x`, AGP `8.7+` (или `8.8+`), Gradle `8.11+`, JDK `21` (JVM target `17` для максимальной совместимости Android).
   - `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26` (Android 8.0+; полноценная поддержка 10–17).
   - `ndkVersion = "28.x"` (16 KB ELF page alignment по умолчанию).
   - `abiFilters = listOf("arm64-v8a")` (плюс опциональный debug flavor при необходимости x86_64 эмулятора).
   - Jetpack Compose BOM, Material 3, Room + KSP (`exportSchema = true`), Paging 3, Coroutines, `kotlinx.serialization`, OkHttp, Tink, Hilt, AndroidSVG.
   - `packaging { jniLibs { useLegacyPackaging = true } }` — обязательно для `ProcessBuilder` из `nativeLibraryDir` согласно ADR-001.

---

## 3. Замороженные контракты для Фазы 2

Перед генерацией реализации (Фаза 3) в Фазе 2 создаются и фиксируются интерфейсы:

1. `:core:chess`: `Position`, `Move` (packed `Int`), `UndoState`, `BoardState`, `GameNode`, `PgnParser`, `FenCodec`, `SanCodec`, `PerftRunner`.
2. `:core:engine`: `ChessEngine`, `UciTransport`, `EngineState`, `EngineInfo`, `UciScore`, `WdlStats`, `GoParams`, `BestMoveResult`, `EngineCapabilities`, `StockfishProConfig`, `StockfishConfigValidator`, `SyzygyManager`, `PolyglotBookReader`, `PolyglotZobristHasher`, `EcoOpeningDetector`, `BotProfile`, `BotPersonalityEngine`.
3. `:core:analytics`: `WinProbabilityCalculator`, `AccuracyEngine`, `StaticExchangeEvaluator`, `MoveClassification`, `MoveClassifier`, `TacticalMotif`, `TacticalMotifDetector`, `EvalPoint`, `GameAccuracySummary`.
4. `:core:analysis`: `AnalysisPipeline`, `AnalysisConfig`, `AnalysisProgress`, `MoveEvaluation`, `ThreatInfo`, `ReviewResult`, `EngineAnalysisPort`, `AnalysisCacheRepository`, `OpeningBookPort`, `MoveClassifierPort`.
5. `:core:skins`: `PieceCode`, `SoundEvent`, `SkinPack`, `BoardTheme`, `SoundPack`, `ActiveSkin`, `SkinLoader`, `SkinImportResult`, `PieceRendererCache`, `ChessAudioEngine`.
6. `:core:ai`: `CoachContext`, `CoachReply`, `CoachToneMood`, `CoachProfile`, `LlmProvider`, `GeminiFallbackOrchestrator`, `CoachReplyValidator`, `OfflineTemplateCoach`, `ApiKeyVault`, `CoachRepository`.
7. `:core:data`: `CatChessDatabase` (8 таблиц + `games_fts`), `GameJournalRepository`, `PgnIoService`, `JournalStatsAggregator`.

---

## 4. Комплексный план QA и автотестов

### 4.1 Автоматический запрет на эмодзи (Lint / CI Gate)
Скрипт `scripts/check_no_emoji.py` запускается в CI до сборки и проверяет `.kt`, `.kts`, `.xml`, `.json`, `.md`, `.properties` по диапазонам:
- `U+1F000..U+1FAFF`, `U+1F1E6..U+1F1FF`, `U+2600..U+2604`, `U+2606..U+26FF`, `U+2700..U+27BF`, `U+2300..U+23FF`, `U+2B00..U+2BFF`, `U+FE0F`, `U+200D`.
- Единственный разрешённый текстовый символ — `★` (`U+2605`) и математический `×` (`U+00D7`). Любое другое совпадение ломает билд.

### 4.2 Обязательный набор тестов
| Уровень | Набор | Порог прохождения |
|---------|-------|-------------------|
| `:core:chess` | Perft (Startpos d1–4/5, Kiwipete d1–4, Pos 3 d1–5, Pos 4 d1–4, Pos 5 d1–4, Pos 6 d1–4) + horizontal en passant pin + mate-on-50th-move + `K+N+N vs K` + PGN Chess.com/Lichess round-trip | 100% точное совпадение |
| `:core:engine` | UCI FSM (handshake, `stop -> bestmove`, `searchGenerationId`, watchdog recovery, `(none)`, `mate 0`), `optimalThreads`/`computeHardHashCapMb`, Polyglot `startpos = 0x463b96181691fc9cUL` + 5 векторов, `BotPersonalityEngine` thinkTime/tier | 100% |
| `:core:analytics` | WDL/Lichess Win%, EvalBar monotonicity, Accuracy hybrid edge cases, SEE X-ray/pin/en-passant/promo, 10 эталонных PGN-позиций (`BRILLIANT`, `GREAT`, `BEST`, `MISS`, `BLUNDER`, вилка, связка, упущенный мат, жертва ладьи/ферзя, Syzygy TB win) | 100% |
| `:core:analysis` | Двухпроходный обратный пайплайн (mock engine), сохранение `Hash` (без лишних `ucinewgame`), пропуск внутренних `Book`, Threat Arrow с `halfMoveClock >= 99`, pause/resume/cancel, Sandbox preempt | 100% |
| `:core:skins` | Zip Slip, Zip Bomb (100:1, >50 MB), SVG XXE/`<script>`/`foreignObject`, PNG magic bytes, case-collision `wp`/`wP`, атомарный rollback | 100% |
| `:core:ai` | Каскад `429 -> Retry-After -> flash-lite -> key2 -> OfflineTemplateCoach`, `401/403` без retry, circuit breaker, запрет перезаписи `LLM` офлайн-шаблоном, `CoachReplyValidator` (`headline <= 45`) | 100% |
| `:core:data` | Room migrations + FTS4 search + keyset pagination + partial UNIQUE (`isMainLine=1`, `isActive=1`) + multi-game PGN dedup | 100% |
| Android UI / Native | `ZeroJumpBoardTest` (`boundsInRoot` с допуском `0f px`), StrictMode (debug), `llvm-objdump -p libstockfish_*.so | grep LOAD` (`align 2**14`), `zipalign -c -P 16` | 100% |

---

## 5. Пайплайн облачной сборки GitHub Actions (`.github/workflows/build-apk.yml`)

Так как локальное окружение не содержит Android SDK/NDK, облачная сборка APK является единственным эталонным источником релизного артефакта `CatChessCoach-arm64.apk`.

### Этапы workflow:
1. **`lint-and-emoji-gate`:** проверка `scripts/check_no_emoji.py`, валидация JSON Schema скинов.
2. **`jvm-tests`:** `./gradlew :core:chess:test :core:analytics:test :core:analysis:test` (с кэшем Gradle и отчётом JUnit).
3. **`build-stockfish-arm64` (кэшируемый job с NDK r28+):**
   - Клонирование зафиксированного тега `official-stockfish/Stockfish` (проверка SHA).
   - Проверка / скачивание двух эталонных `.nnue` сетей с верификацией полного SHA-256 -> `app/src/main/assets/nnue/`.
   - Компиляция 3 PIE-бинарников с `-DNNUE_EMBEDDING_OFF -fPIE -pie -static-libstdc++ -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384`:
     - `libstockfish_base.so` (`armv8-a`)
     - `libstockfish_dotprod.so` (`armv8.2-a+dotprod`)
     - `libstockfish_i8mm.so` (`armv8.2-a+dotprod+i8mm`)
   - Проверка выравнивания `llvm-objdump -p` -> обязательный `align 2**14` для каждого `.so`.
   - Загрузка готовых `.so` и `.nnue` как кэша/артефакта этапа.
4. **`build-android-apk`:**
   - Сборка `libcpudetect.so` через CMake/NDK.
   - Прогон Android unit-тестов (`testDebugUnitTest`).
   - Если заданы GitHub Secrets (`ANDROID_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) — сборка подписанного `assembleRelease`; иначе (на PR / без секретов) — безопасный fallback на `assembleDebug`.
   - Проверка `zipalign -c -P 16` (и/или `apksigner verify`), переименование в `CatChessCoach-arm64.apk`.
   - Публикация в GitHub Actions Artifacts (срок 30 дней) и, при push тега `v*`, автоматическое создание **GitHub Release**.

---

## 6. Протокол перехода к Фазам 2–4

**Quality Gate 1: ПРОЙДЕН.** Все 9 спецификаций согласованы, критические технические риски закрыты на этапе исследования (SELinux `execute_no_trans`, `16 KB` page alignment, `-DNNUE_EMBEDDING_OFF`, Polyglot turn XOR = White, отсутствие `UCI_AnalyseMode`, `SIGBUS` при изменении `SyzygyPath`, `halfMoveClock >= 99` для null-move, WCAG 2.1 AA палитра, Zero-Jump `8 px` rounding, `thinkingBudget = 0`, anti-Zip-Bomb / anti-XXE).

Следующие шаги после утверждения пользователем:
1. **Фаза 2:** инициализация Gradle multi-module проекта, `libs.versions.toml`, `scripts/check_no_emoji.py`, общих интерфейсов и контрактов (Quality Gate 2).
2. **Фаза 3:** параллельная реализация всех модулей (`:core:chess`, `:core:engine`, `:core:analytics`, `:core:analysis`, `:core:skins`, `:core:ai`, `:core:data`, `:core:designsystem`, `:feature:*`).
3. **Фаза 4:** интеграция `:app`, набор автотестов (включая Perft, SEE/классификацию на 10+ позициях и `ZeroJumpBoardTest`), `.github/workflows/build-apk.yml` и проверка сборки APK.
