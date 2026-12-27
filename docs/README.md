# CatChessCoach (`ru.chezok.catchess`) — Фаза 1: Исследовательская документация и контракты

Проект разрабатывается командой из 10 специализированных агентов по принципу **Research-First**: сначала исчерпывающее исследование и фиксация архитектурных решений (ADR), согласование контрактов (Quality Gate 1), затем каркас (Quality Gate 2), параллельная реализация (Quality Gate 3) и интеграция с CI/CD-сборкой ARM64 APK через GitHub Actions.

## Обязательные инварианты проекта

1. **Стек:** Kotlin, Jetpack Compose, Coroutines/Flow, Room (SQLite), нативный Stockfish ARM64 (`armv8-a`, `dotprod`, `i8mm`, `NEON`), GitHub Actions CI/CD для сборки `CatChessCoach-arm64.apk`.
2. **Строгий тёмный UI и 100% векторная графика:** чистая тёмная эстетика уровня Chess.com, **абсолютный запрет на эмодзи** во всём коде, строках, кнопках, классификации ходов (`!!`, `!`, `★`, `?!`, `?`, `??`), статусах и иконках. Только SVG / Jetpack Compose Vector / Canvas.
3. **Zero-Jump Board:** координаты и размер шахматной доски жёстко зафиксированы. Динамический текст ИИ-тренера, баннеры, строки оценки, дебюты и PV-варианты никогда не сдвигают доску даже на 1 px.
4. **Skin Loader:** импорт, валидация, кэширование и переключение скинов формата Chess.com (и Lichess/custom manifest) на лету.
5. **Stockfish Pro:** полный контроль UCI-параметров с автодетектом железа и пресетами.
6. **Game Journal & Game Review:** векторный Eval Graph, Accuracy/CAPS, классификация на базе SEE, детектор угроз и стрелок лучших линий.
7. **AI Coach:** Gemini API с каскадным автофолбэком, локальным SQLite-кэшем и настраиваемыми профилями тренера (базовый маскот — CatChessCoach).

## Структура репозитория (утверждённая для Фаз 2–4)

```text
CatChessCoach/
├── .github/workflows/build-apk.yml
├── docs/
│   ├── README.md
│   ├── 10_system_architecture_and_ci.md
│   ├── engine/
│   │   ├── 01_native_uci_architecture.md
│   │   ├── 02_stockfish_tuning_guide.md
│   │   ├── 03_syzygy_books_calibration.md
│   │   ├── 04_eval_see_classification_math.md
│   │   └── 05_rules_and_analysis_pipeline.md
│   ├── ui/
│   │   └── 06_ui_architecture_and_invariants.md
│   ├── assets/
│   │   └── 07_skin_loader_spec.md
│   ├── ai/
│   │   └── 08_ai_coach_and_fallback_spec.md
│   └── data/
│       └── 09_database_and_journal_spec.md
├── app/                     # Точка входа, навигация, DI, интеграция
├── core/
│   ├── chess/               # Правила, bitboards, Zobrist, FEN/UCI/SAN/PGN, Perft
│   ├── engine/              # Нативный Stockfish ARM64, UCI FSM, конфиг, Syzygy, Polyglot, ECO, боты
│   ├── analytics/           # WDL, Win%, Accuracy, SEE, классификатор, детектор мотивов
│   ├── analysis/            # Двухпроходный Game Review pipeline, Threat Arrow, кэш оценок
│   ├── skins/               # Skin Loader, SVG/Bitmap GPU-кэш, SoundPool Audio Engine
│   ├── ai/                  # Zero-Hallucination grounding, Gemini fallback client, профили
│   └── data/                # Room/SQLite схема, репозитории, PGN I/O, статистика журнала
└── feature/
    ├── play/                # Игровой экран с Zero-Jump доской и панелью кота-тренера
    ├── review/              # Game Review, Eval Graph, ветки анализа
    ├── journal/             # Журнал партий, фильтры, аналитика прогресса
    └── settings/            # Stockfish Pro, Skin Manager, AI Coach Profiles, кэш
```

## Реестр 10 агентов

| # | Роль | Документ | Целевые модули |
|---|------|----------|----------------|
| 1 | Engine Core & UCI Bridge | `docs/engine/01_native_uci_architecture.md` | `:core:engine` (транспорт, FSM, парсер) |
| 2 | Stockfish Tuning & Performance | `docs/engine/02_stockfish_tuning_guide.md` | `:core:engine` (`StockfishProConfig`, пресеты) |
| 3 | Syzygy, Books & Humanized Play | `docs/engine/03_syzygy_books_calibration.md` | `:core:engine` (`Syzygy`, `Polyglot`, `ECO`, `BotPersonality`) |
| 4 | Eval, WDL, Accuracy & SEE Analyst | `docs/engine/04_eval_see_classification_math.md` | `:core:analytics` |
| 5 | Chess Rules & Game Review Pipeline | `docs/engine/05_rules_and_analysis_pipeline.md` | `:core:chess`, `:core:analysis` |
| 6 | Jetpack Compose UI Architect | `docs/ui/06_ui_architecture_and_invariants.md` | `:feature:*`, UI design system |
| 7 | Skin Loader & Asset Engine | `docs/assets/07_skin_loader_spec.md` | `:core:skins` |
| 8 | AI Coach & Offline Cache Engineer | `docs/ai/08_ai_coach_and_fallback_spec.md` | `:core:ai` |
| 9 | Database & Game Journal Engineer | `docs/data/09_database_and_journal_spec.md` | `:core:data`, `:feature:journal` |
| 10 | System Integrator & CI/CD Engineer | `docs/10_system_architecture_and_ci.md` | `:app`, Gradle, tests, GitHub Actions |

## Окружение разработки

Локальная машина: Linux, OpenJDK 21, `git 2.56.1`, `adb`. Android SDK / Gradle локально не предустановлены — сборка APK и прогон Android-задач выполняются через облачный пайплайн **GitHub Actions** (с возможностью запуска JVM/Kotlin unit- и Perft-тестов в CI).
