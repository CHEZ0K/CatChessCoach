# 09. Спецификация базы данных, Журнала партий, PGN I/O и аналитических отчётов

> **Проект:** CatChessCoach (`ru.chezok.catchess`)
> **Модули:** `:core:data`, `:feature:journal` (контракты для `:core:analysis`, `:core:analytics`, `:core:ai`, `:core:skins`, `:feature:review`)
> **Агент:** 9 — Database & Game Journal Engineer
> **Статус:** Фаза 1 — Архитектурная спецификация (Quality Gate 1)
> **Стек:** Kotlin, Coroutines/Flow, Room (SQLite WAL), Paging 3, Android Storage Access Framework (SAF), `kotlinx.serialization`

---

## Содержание

1. [Цели, инварианты и бюджет производительности](#1-цели-инварианты-и-бюджет-производительности)
2. [ER-диаграмма (`CatChessDatabase`, schemaVersion = 1)](#2-er-диаграмма-catchessdatabase-schemaversion--1)
3. [Полная схема Room / SQLite](#3-полная-схема-room--sqlite)
   - 3.1. Соглашения об именовании, типах и единицах измерения
   - 3.2. Таблица `games` и FTS-индекс `games_fts`
   - 3.3. Таблица `game_moves` (дерево ходов и вариантов)
   - 3.4. Таблица `move_analyses` и обоснование нормализации
   - 3.5. Таблица `position_eval_cache` (межпартийный кэш оценок)
   - 3.6. Таблица `coach_profiles`
   - 3.7. Таблица `coach_cache` (кэш ответов ИИ-тренера и шаблонов)
   - 3.8. Таблица `skins` (реестр встроенных и импортированных скинов)
   - 3.9. Таблица `user_stats_daily` (дневные агрегаты прогресса)
   - 3.10. Внешние ключи и политика удаления
   - 3.11. Сводная карта индексов (`CREATE INDEX`)
   - 3.12. Настройка SQLite PRAGMA, WAL и транзакции
   - 3.13. Стратегия миграций Room и обслуживание БД
4. [Журнал партий (`GameJournalRepository`)](#4-журнал-партий-gamejournalrepository)
   - 4.1. Автосохранение завершённых и восстановление прерванных партий
   - 4.2. Постраничная загрузка: Keyset Pagination и Paging 3
   - 4.3. Фильтрация, сортировка и полнотекстовый поиск
   - 4.4. Управление жизненным циклом, тегами и массовыми операциями
5. [PGN / FEN I/O (`:core:data`)](#5-pgn--fen-io-coredata)
   - 5.1. Потоковый импорт PGN (буфер обмена, SAF, multi-game)
   - 5.2. Дедупликация и обработка ошибок грязных PGN
   - 5.3. Экспорт PGN и настраиваемые опции вывода
   - 5.4. Импорт/экспорт FEN и Android Share (`ACTION_SEND`)
6. [Спецификация аналитики партии и прогресса игрока](#6-спецификация-аналитики-партии-и-прогресса-игрока)
   - 6.1. Интерактивный векторный Eval Graph
   - 6.2. Единая таблица классификации ходов (10 категорий)
   - 6.3. Сводный отчёт партии (`GameSummaryReport`)
   - 6.4. Аналитика прогресса по журналу (`JournalProgressStats`)
7. [Kotlin-контракты модуля `:core:data`](#7-kotlin-контракты-модуля-coredata)
   - 7.1. Перечисления и общие DTO
   - 7.2. Room Entities и FTS
   - 7.3. TypeConverters
   - 7.4. Проекции (Tuples) и агрегатные модели
   - 7.5. DAO-интерфейсы
   - 7.6. Database класс и конфигурация фабрики
   - 7.7. Repository-интерфейсы и контракты PGN I/O
8. [Матрица интеграции с соседними агентами](#8-матрица-интеграции-с-соседними-агентами)
9. [План верификации и тестирования](#9-план-верификации-и-тестирования)

---

## 1. Цели, инварианты и бюджет производительности

Модуль `:core:data` выступает единым источником истины (Single Source of Truth) для локального хранения партий, дерева вариантов, результатов разбора Stockfish, межпартийного кэша позиций, профилей и кэша ИИ-тренера, реестра скинов и предрассчитанных агрегатов статистики.

### Архитектурные инварианты

1. **Строгий оффлайн-first:** чтение журнала, разборов, графиков, профилей и статистики не требует сети и работает полностью из локальной SQLite БД через Room.
2. **Масштабируемость без тормозов:** схема и индексы спроектированы под **5 000+ партий** (~400 000 полуходов, ~100 000 записей в кэше оценок) на бюджетном и среднем ARM64-смартфоне без OOM, ANR и деградации прокрутки.
3. **Никаких тяжёлых выборок на главном потоке:** все запросы DAO — `suspend` или `Flow` с исполнением на `Dispatchers.IO`; списочные запросы используют узкие проекции (`*Tuple`) без чтения `pgnFull`, `notes` и `pv*Json`.
4. **Нулевая потеря пользовательских данных:** `exportSchema = true` обязательно; `fallbackToDestructiveMigration()` **строго запрещён в release-сборках**.
5. **Единые знаковые соглашения:** оценки `scoreValue` и WDL в БД всегда хранятся с точки зрения **белых** (для однозначной отрисовки Eval Graph), а метрики качества хода (`winPctBefore`, `winPctAfter`, `deltaWinPct`, `moveAccuracy`) — с точки зрения **ходившей стороны**.
6. **Без эмодзи:** ни в данных по умолчанию, ни в категориях ходов, ни в шаблонных комментариях тренера, ни в именах встроенных скинов эмодзи не используются.

### Целевой бюджет производительности (Reference: 5 000 партий / 400 000 полуходов)

| Операция | Целевой бюджет | Механизм обеспечения |
|---|---|---|
| Загрузка первой страницы журнала (30 строк) | <= 12 мс | Покрывающий индекс `idx_games_started_id`, узкая проекция `GameListItemTuple` |
| Переход к странице #100 (keyset cursor) | <= 12 мс | Keyset pagination `(startedAt, id)` без `OFFSET` |
| Поиск FTS по 5 000 партиям | <= 20 мс | Виртуальная таблица `games_fts` (`@Fts4`, `unicode61`) |
| Открытие партии (загрузка главной линии, 100 ходов) | <= 15 мс | `idx_game_moves_game_mainline_ply`, `LEFT JOIN move_analyses` |
| Построение данных Eval Graph (100 ходов) | <= 8 мс | Одиночный запрос узкого `EvalPointTuple` (без JSON PV) |
| Скраббинг по Eval Graph (60/120 Гц) | 0 запросов к БД | Предзагруженный `List<EvalGraphPoint>` в памяти |
| График прогресса за 12 месяцев | <= 5 мс | Чтение `user_stats_daily` (~365 строк вместо scan 5 000 партий) |
| Hit в `position_eval_cache` | <= 1 мс | PK-lookup по `cacheKey` |
| Импорт multi-game PGN (500 партий) | <= 6 с, RAM <= 24 МБ | Потоковый парсер + батчевые транзакции по 25 партий |
| Ориентировочный размер БД (5 000 игр, 50% с разбором) | 120–180 МБ | Нормализация, сжатый JSON PV, LRU-ограничение кэшей |

---

## 2. ER-диаграмма (`CatChessDatabase`, schemaVersion = 1)

```mermaid
erDiagram
    GAMES {
        INTEGER id PK
        TEXT gameUuid UK
        TEXT dedupHash UK
        TEXT source
        TEXT whiteName
        TEXT blackName
        INTEGER whiteElo
        INTEGER blackElo
        TEXT playerColor
        TEXT result
        TEXT termination
        TEXT timeControl
        TEXT ecoCode
        TEXT openingName
        INTEGER startedAt
        INTEGER endedAt
        INTEGER plyCount
        INTEGER isInterrupted
        INTEGER isReviewed
        TEXT reviewEngineVersion
        INTEGER reviewDepth
        REAL whiteAccuracy
        REAL blackAccuracy
        REAL whiteOpeningAcc
        REAL whiteMiddlegameAcc
        REAL whiteEndgameAcc
        REAL blackOpeningAcc
        REAL blackMiddlegameAcc
        REAL blackEndgameAcc
        INTEGER whiteEstElo
        INTEGER blackEstElo
        INTEGER isFavorite
        TEXT tagsJson
        TEXT pgnFull
        TEXT initialFen
        TEXT notes
        INTEGER updatedAt
    }

    GAMES_FTS {
        TEXT whiteName
        TEXT blackName
        TEXT ecoCode
        TEXT openingName
        TEXT notes
        TEXT tagsJson
    }

    GAME_MOVES {
        INTEGER id PK
        INTEGER gameId FK
        INTEGER parentMoveId FK
        INTEGER ply
        INTEGER isMainLine
        INTEGER branchOrder
        TEXT uci
        TEXT san
        TEXT fenAfter
        INTEGER zobristHash
        INTEGER clockRemainingMs
        INTEGER thinkTimeMs
        TEXT ecoCode
        TEXT phase
        TEXT userComment
    }

    MOVE_ANALYSES {
        INTEGER id PK
        INTEGER moveId FK,UK
        TEXT positionCacheKey
        TEXT engineVersion
        TEXT scoreType
        INTEGER scoreValue
        INTEGER wdlWin
        INTEGER wdlDraw
        INTEGER wdlLoss
        REAL winPctBefore
        REAL winPctAfter
        REAL deltaWinPct
        REAL moveAccuracy
        TEXT classification
        TEXT bestMoveUci
        TEXT bestMoveSan
        TEXT pv1Json
        TEXT pv2Json
        TEXT pv3Json
        TEXT threatUci
        TEXT threatSan
        INTEGER seeValue
        INTEGER isSacrifice
        TEXT motifsJson
        INTEGER depth
        INTEGER multiPv
        INTEGER nodes
        INTEGER analyzedAt
    }

    POSITION_EVAL_CACHE {
        TEXT cacheKey PK
        INTEGER zobristHash
        TEXT normalizedFen
        TEXT engineVersion
        INTEGER depth
        INTEGER multiPv
        TEXT scoreType
        INTEGER scoreValue
        INTEGER wdlW
        INTEGER wdlD
        INTEGER wdlL
        TEXT bestMoveUci
        TEXT pvsJson
        INTEGER tbHits
        INTEGER nodes
        INTEGER createdAt
        INTEGER lastAccessedAt
    }

    COACH_PROFILES {
        TEXT id PK
        TEXT name
        INTEGER isBuiltIn
        TEXT avatarKey
        TEXT avatarUri
        TEXT systemPrompt
        TEXT tone
        TEXT verbosity
        INTEGER maxChars
        INTEGER promptRevision
        INTEGER createdAt
        INTEGER updatedAt
    }

    COACH_CACHE {
        TEXT cacheKey PK
        INTEGER positionHash
        TEXT moveUci
        TEXT classification
        TEXT coachProfileId FK
        INTEGER promptVersion
        TEXT locale
        TEXT headline
        TEXT explanation
        TEXT keyTakeaway
        TEXT toneMood
        TEXT source
        TEXT modelId
        INTEGER createdAt
        INTEGER lastAccessedAt
    }

    SKINS {
        TEXT id PK
        TEXT name
        TEXT author
        TEXT source
        TEXT installPath
        INTEGER hasPieces
        INTEGER hasBoard
        INTEGER hasSounds
        INTEGER schemaVersion
        INTEGER isActive
        INTEGER installedAt
    }

    USER_STATS_DAILY {
        TEXT statDate PK
        TEXT source PK
        TEXT playerColor PK
        INTEGER gamesPlayed
        INTEGER gamesReviewed
        INTEGER wins
        INTEGER draws
        INTEGER losses
        REAL accuracySum
        INTEGER accuracyCount
        REAL openingAccSum
        INTEGER openingAccCount
        REAL middlegameAccSum
        INTEGER middlegameAccCount
        REAL endgameAccSum
        INTEGER endgameAccCount
        INTEGER estEloSum
        INTEGER estEloCount
        INTEGER totalMoves
        INTEGER brilliantCount
        INTEGER greatCount
        INTEGER bestCount
        INTEGER excellentCount
        INTEGER goodCount
        INTEGER bookCount
        INTEGER inaccuracyCount
        INTEGER mistakeCount
        INTEGER missCount
        INTEGER blunderCount
        TEXT motifCountsJson
        INTEGER updatedAt
    }

    GAMES ||--o| GAMES_FTS : "FTS4 content-sync"
    GAMES ||--o{ GAME_MOVES : "gameId CASCADE"
    GAME_MOVES ||--o{ GAME_MOVES : "parentMoveId CASCADE"
    GAME_MOVES ||--o| MOVE_ANALYSES : "moveId CASCADE UNIQUE"
    POSITION_EVAL_CACHE |o..o{ MOVE_ANALYSES : "logical ref (no CASCADE)"
    COACH_PROFILES ||--o{ COACH_CACHE : "coachProfileId CASCADE"
```

> **Примечание:** связь `POSITION_EVAL_CACHE` -> `MOVE_ANALYSES` намеренно является **логической** (без FK `ON DELETE CASCADE`), чтобы LRU-вытеснение старых записей из межпартийного кэша никогда не удаляло сохранённый разбор завершённых партий пользователя.

---

## 3. Полная схема Room / SQLite

### 3.1. Соглашения об именовании, типах и единицах измерения

- **Временные метки:** `INTEGER` — Unix epoch в миллисекундах (`Long`, UTC).
- **Булевы флаги:** Room хранит `Boolean` как `INTEGER` (`0` / `1`).
- **Перечисления (`enum`):** хранятся как `TEXT` с верхним регистром (`PLAYED`, `WHITE`, `OPENING`, `BLUNDER` и т. д.) через `TypeConverter` — устойчиво к изменению порядка enum-значений и читаемо при отладке SQL.
- **Zobrist-хэш:** `Long` (`INTEGER` 64-bit signed; для форматирования в ключ кэша используется беззнаковое 16-символьное hex-представление `hash.toULong().toString(16).padStart(16, '0')`).
- **Оценки позиции (`scoreValue`):**
  - `scoreType = CP`: сантипешки (`Int`), **с перспективы белых** (`+150` = `+1.50` в пользу белых, `-320` = `-3.20` в пользу чёрных).
  - `scoreType = MATE`: полуходы/ходы до мата в принятом UCI-стандарте (полные ходы до мата: `+3` = мат белых в 3 хода, `-2` = мат чёрных в 2 хода; `0` не допускается для `MATE`, финальная матовая позиция маркируется отдельно).
  - `scoreType = TB`: нормализованное значение Syzygy (`+20000` выигрыш, `0` ничья/cursed, `-20000` проигрыш, либо DTZ-закодированное по контракту Агента 3/4).
- **WDL:** пермилле `0..1000`, `wdlWin + wdlDraw + wdlLoss == 1000` (допустимо `null`, если движок запущен без WDL). **С перспективы белых** (`wdlWin` = вероятность победы белых).
- **Метрики хода:**
  - `winPctBefore`, `winPctAfter`: `0.0 .. 100.0` с перспективы **игрока, сделавшего ход**.
  - `deltaWinPct`: `winPctBefore - winPctAfter` (положительное число означает потерю шансов; для идеального хода `>= 0.0`, отрицательные шумы поиска клампятся к `0.0`).
  - `moveAccuracy`: `0.0 .. 100.0` (CAPS-подобная экспоненциальная шкала Агента 4).
- **Идентификаторы:**
  - Высокочастотные иерархические таблицы (`games`, `game_moves`, `move_analyses`) используют `INTEGER PRIMARY KEY AUTOINCREMENT` (`Long`, 8 байт на FK) — минимальный размер B-tree индексов на 400k+ строках и мгновенные сравнения в keyset pagination.
  - Внешняя/экспортная идентичность партии обеспечивается колонкой `gameUuid` (`TEXT UNIQUE`, UUID v4).
  - Кэши (`position_eval_cache`, `coach_cache`) и каталоги (`coach_profiles`, `skins`) используют детерминированный `TEXT PRIMARY KEY`.

---

### 3.2. Таблица `games` и FTS-индекс `games_fts`

Хранит метаданные, сводные результаты разбора и исходный PGN каждой партии.

| Колонка | SQLite тип | Constraints | Описание |
|---|---|---|---|
| `id` | `INTEGER` | `PK AUTOINCREMENT` | Внутренний компактный ID для FK и keyset pagination |
| `gameUuid` | `TEXT` | `NOT NULL UNIQUE` | Стабильный UUID v4 для экспорта и ссылок между экранами |
| `dedupHash` | `TEXT` | `NULL UNIQUE` | SHA-256 `(normalized headers + mainline moves)` для дедупликации импорта. `NULL` допускается для незавершённых локальных черновиков (в SQLite несколько `NULL` допустимы в `UNIQUE`) |
| `source` | `TEXT` | `NOT NULL` | `PLAYED \| IMPORTED \| PUZZLE` |
| `whiteName` | `TEXT` | `NOT NULL` | Имя игравшего белыми |
| `blackName` | `TEXT` | `NOT NULL` | Имя игравшего чёрными |
| `whiteElo` | `INTEGER` | `NULL` | Рейтинг белых (если известен) |
| `blackElo` | `INTEGER` | `NULL` | Рейтинг чёрных (если известен) |
| `playerColor` | `TEXT` | `NOT NULL` | `WHITE \| BLACK \| BOTH` (для импортированных сторонних партий `BOTH`) |
| `result` | `TEXT` | `NOT NULL` | `1-0 \| 0-1 \| 1/2-1/2 \| *` |
| `termination` | `TEXT` | `NULL` | `CHECKMATE`, `RESIGNATION`, `TIMEOUT`, `STALEMATE`, `REPETITION`, `FIFTY_MOVE`, `INSUFFICIENT_MATERIAL`, `AGREEMENT`, `ABANDONED`, `INTERRUPTED` |
| `timeControl` | `TEXT` | `NULL` | Строка формата PGN (`"600+0"`, `"180+2"`, `"-"`) |
| `ecoCode` | `TEXT` | `NULL` | Код дебюта (`"B90"`, `"C65"`) |
| `openingName` | `TEXT` | `NULL` | Полное название дебюта |
| `startedAt` | `INTEGER` | `NOT NULL` | Время старта партии (UTC ms) |
| `endedAt` | `INTEGER` | `NULL` | Время окончания (`NULL`, если `*` / прервана) |
| `plyCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Число полуходов в **главной линии** |
| `isInterrupted` | `INTEGER` | `NOT NULL DEFAULT 0` | Флаг автосохранённой прерванной партии для диалога восстановления |
| `isReviewed` | `INTEGER` | `NOT NULL DEFAULT 0` | Завершён ли полный Game Review |
| `reviewEngineVersion` | `TEXT` | `NULL` | Например, `"stockfish-17-arm64-dotprod"` |
| `reviewDepth` | `INTEGER` | `NULL` | Глубина разбора (например, `16`) |
| `whiteAccuracy` | `REAL` | `NULL` | Общая точность белых (`0..100`) |
| `blackAccuracy` | `REAL` | `NULL` | Общая точность чёрных (`0..100`) |
| `whiteOpeningAcc` | `REAL` | `NULL` | Денормализованная точность белых в дебюте (для мгновенного журнала) |
| `whiteMiddlegameAcc` | `REAL` | `NULL` | Точность белых в миттельшпиле |
| `whiteEndgameAcc` | `REAL` | `NULL` | Точность белых в эндшпиле |
| `blackOpeningAcc` | `REAL` | `NULL` | Точность чёрных в дебюте |
| `blackMiddlegameAcc` | `REAL` | `NULL` | Точность чёрных в миттельшпиле |
| `blackEndgameAcc` | `REAL` | `NULL` | Точность чёрных в эндшпиле |
| `whiteEstElo` | `INTEGER` | `NULL` | Ориентировочный рейтинг партии белых |
| `blackEstElo` | `INTEGER` | `NULL` | Ориентировочный рейтинг партии чёрных |
| `isFavorite` | `INTEGER` | `NOT NULL DEFAULT 0` | Отметка «Избранное» |
| `tagsJson` | `TEXT` | `NOT NULL DEFAULT '[]'` | JSON-массив нормализованных тегов (`["tournament","blunder_review"]`) |
| `pgnFull` | `TEXT` | `NOT NULL DEFAULT ''` | Полный исходный или сгенерированный PGN (читается только на экране партии/экспорта, не в списках) |
| `initialFen` | `TEXT` | `NOT NULL` | Начальная позиция (для обычной партии — стандартный стартовый FEN) |
| `notes` | `TEXT` | `NOT NULL DEFAULT ''` | Пользовательские текстовые заметки к партии |
| `updatedAt` | `INTEGER` | `NOT NULL` | Метка последнего изменения метаданных/заметок/разбора |

**Обоснование `games_fts` (`@Fts4`):**
- В Android SDK (API 24+) **FTS4** гарантированно скомпилирован во всех системных сборках SQLite (в отличие от FTS5, который отсутствует на части старых OEM-прошивок).
- Room автоматически генерирует триггеры синхронизации `contentEntity = GameEntity::class` с токенизатором `unicode61` (корректная работа с кириллицей и латиницей, регистронезависимый поиск).
- Индексируемые поля: `whiteName`, `blackName`, `ecoCode`, `openingName`, `notes`, `tagsJson`.
- Поиск выполняется через `JOIN games_fts ON games.id = games_fts.rowid WHERE games_fts MATCH :sanitizedQuery`.

---

### 3.3. Таблица `game_moves` (дерево ходов и вариантов)

Поддерживает как плоскую главную линию, так и произвольные вложенные ветки анализа (RAV) через самоссылку `parentMoveId`.

| Колонка | SQLite тип | Constraints | Описание |
|---|---|---|---|
| `id` | `INTEGER` | `PK AUTOINCREMENT` | Уникальный ID узла хода |
| `gameId` | `INTEGER` | `NOT NULL FK -> games(id) ON DELETE CASCADE` | Владелец дерева ходов |
| `parentMoveId` | `INTEGER` | `NULL FK -> game_moves(id) ON DELETE CASCADE` | Предыдущий ход (`NULL` только для первого полухода партии из `initialFen`) |
| `ply` | `INTEGER` | `NOT NULL` | Номер полухода (начиная с `1` для первого хода белых из стартовой позиции; для позиции с ходом чёрных определяется от смещения `initialFen` или счётчика полуходов `1..N`) |
| `isMainLine` | `INTEGER` | `NOT NULL DEFAULT 1` | `1` — главная линия партии; `0` — побочный вариант/ветка |
| `branchOrder` | `INTEGER` | `NOT NULL DEFAULT 0` | Порядок сиблингов при одном `parentMoveId` (`0` = главная ветка/первый вариант) |
| `uci` | `TEXT` | `NOT NULL` | Ход в UCI (`"e2e4"`, `"e7e8q"`) |
| `san` | `TEXT` | `NOT NULL` | Ход в SAN (`"e4"`, `"Qxf7+"`, `"O-O"`) |
| `fenAfter` | `TEXT` | `NOT NULL` | Полный FEN позиции **после** выполнения хода |
| `zobristHash` | `INTEGER` | `NOT NULL` | 64-битный Zobrist-хэш позиции `fenAfter` |
| `clockRemainingMs` | `INTEGER` | `NULL` | Остаток времени игрока после хода (из часов игры или `[%clk]`) |
| `thinkTimeMs` | `INTEGER` | `NULL` | Время на обдумывание хода (из игры или `[%emt]`) |
| `ecoCode` | `TEXT` | `NULL` | Код дебюта на этом полуходе (для определения выхода из книги) |
| `phase` | `TEXT` | `NOT NULL` | `OPENING \| MIDDLEGAME \| ENDGAME` (по правилам Агента 4/5) |
| `userComment` | `TEXT` | `NULL` | Пользовательский комментарий к конкретному ходу (не путать с LLM-кэшем) |

**Как представляется дерево вариантов:**
- Для линейной партии все ходы имеют `isMainLine = 1`, `branchOrder = 0`, и `move[i].parentMoveId = move[i-1].id`.
- Когда пользователь в режиме анализа пробует альтернативу вместо хода `ply = 14`, создаётся новый узел с `parentMoveId = move[ply=13].id`, `ply = 14`, `isMainLine = 0`, `branchOrder = 1`, а последующие ходы варианта цепляются к нему.
- При удалении узла варианта каскадно удаляется вся его подветка (`parentMoveId ON DELETE CASCADE`).
- **Важно про вставку партии:** сначала вставляются ходы в топологическом порядке (родитель перед потомком), чтобы получить реальные `id` для `parentMoveId`. Для главной линии из 120 ходов батч-вставка в одной транзакции занимает ~3–6 мс.
- **Частичный уникальный индекс** `idx_game_moves_mainline_unique`: гарантирует ровно один ход главной линии на `(gameId, ply)` при `isMainLine = 1`.

---

### 3.4. Таблица `move_analyses` и обоснование нормализации

Хранит результат анализа **конкретного сделанного хода** в контексте конкретной партии.

| Колонка | SQLite тип | Constraints | Описание |
|---|---|---|---|
| `id` | `INTEGER` | `PK AUTOINCREMENT` | Первичный ключ |
| `moveId` | `INTEGER` | `NOT NULL UNIQUE FK -> game_moves(id) ON DELETE CASCADE` | Ровно одна запись анализа на ход |
| `positionCacheKey` | `TEXT` | `NULL` | Логическая ссылка на `position_eval_cache.cacheKey` (без FK CASCADE) |
| `engineVersion` | `TEXT` | `NOT NULL` | Версия движка, выполнившего разбор |
| `scoreType` | `TEXT` | `NOT NULL` | `CP \| MATE \| TB` |
| `scoreValue` | `INTEGER` | `NOT NULL` | Оценка позиции `fenAfter` (с перспективы белых) |
| `wdlWin` | `INTEGER` | `NULL` | Пермилле победы белых (`0..1000`) |
| `wdlDraw` | `INTEGER` | `NULL` | Пермилле ничьей (`0..1000`) |
| `wdlLoss` | `INTEGER` | `NULL` | Пермилле победы чёрных (`0..1000`) |
| `winPctBefore` | `REAL` | `NOT NULL` | Шанс на победу (`0..100`) **ходившей стороны до хода** |
| `winPctAfter` | `REAL` | `NOT NULL` | Шанс на победу (`0..100`) **ходившей стороны после хода** |
| `deltaWinPct` | `REAL` | `NOT NULL` | Потеря шансов (`>= 0.0`, `winPctBefore - winPctAfter` с клампингом снизу к `0.0`) |
| `moveAccuracy` | `REAL` | `NOT NULL` | Точность хода (`0..100`) |
| `classification` | `TEXT` | `NOT NULL` | Одно из 10 значений (см. раздел 6.2) |
| `bestMoveUci` | `TEXT` | `NULL` | Лучший ход движка в позиции **до** сделанного хода (UCI) |
| `bestMoveSan` | `TEXT` | `NULL` | Лучший ход в SAN |
| `pv1Json` | `TEXT` | `NULL` | JSON-массив SAN/UCI ходов главной линии PV1 (ограничен, напр., до 12 полуходов) |
| `pv2Json` | `TEXT` | `NULL` | JSON-массив PV2 (если `multiPv >= 2`) |
| `pv3Json` | `TEXT` | `NULL` | JSON-массив PV3 (если `multiPv >= 3`) |
| `threatUci` | `TEXT` | `NULL` | Лучший ответ/угроза соперника после сделанного хода (для Threat Arrow) |
| `threatSan` | `TEXT` | `NULL` | Угроза в SAN |
| `seeValue` | `INTEGER` | `NULL` | Static Exchange Evaluation (в сантипешках, с перспективы ходившей стороны) |
| `isSacrifice` | `INTEGER` | `NOT NULL DEFAULT 0` | Флаг реальной жертвы материала (контракт Агента 4) |
| `motifsJson` | `TEXT` | `NOT NULL DEFAULT '[]'` | JSON-массив тактических мотивов (`["fork","hanging_piece","missed_mate"]`) |
| `depth` | `INTEGER` | `NOT NULL` | Фактическая глубина оценки |
| `multiPv` | `INTEGER` | `NOT NULL DEFAULT 1` | Использованный MultiPV |
| `nodes` | `INTEGER` | `NOT NULL DEFAULT 0` | Количество просчитанных узлов |
| `analyzedAt` | `INTEGER` | `NOT NULL` | Время сохранения анализа (UTC ms) |

#### Почему выбрана связка `move_analyses(moveId UNIQUE)` + `position_eval_cache`, а не ключ `(zobristHash, engineVersion, depth)` в `move_analyses`?

1. **Контекстная зависимость классификации хода:** одна и та же позиция `fenAfter` (с идентичным `zobristHash`) может возникнуть из разных позиций `fenBefore`, разными ходами, в разных фазах партии и с разным прошлым ходом соперника.
   - `winPctBefore`, `deltaWinPct`, `moveAccuracy` зависят от **пары** `(fenBefore, movePlayed)`.
   - `BOOK` зависит от предыстории дебюта; `MISS` зависит от того, ошибся ли соперник на предыдущем ходу; `BRILLIANT` / `GREAT` зависят от `isSacrifice`, разрыва между PV1 и PV2 и единственности хода до `fenAfter`.
   - `bestMoveUci`, `seeValue` и `motifsJson` принадлежат **переходу**, а не статическому листу `fenAfter`.
2. **Неизменность отчёта при росте глубины и очистке кэша:** пользователь ожидает, что ранее разобранная партия сохранит стабильную точность и график даже после LRU-очистки временного кэша движка.
3. **Максимальное переиспользование CPU:** вся тяжёлая часть — сырые оценки Stockfish `(score, WDL, PV1..PV3, bestMove)` для конкретной статической позиции `FEN` — вынесена в `position_eval_cache`. При повторном разборе партии, анализе веток или перестановках ходов в дебюте Game Review сначала делает O(1)-запрос в `position_eval_cache` и вызывает Stockfish только при cache miss или недостаточной глубине.
4. **Простота SQL-запросов:** `game_moves LEFT JOIN move_analyses ON game_moves.id = move_analyses.moveId` гарантирует строгую связь 1:0..1 без дублирования строк при наличии нескольких глубин в кэше.

---

### 3.5. Таблица `position_eval_cache` (межпартийный кэш оценок)

Чистый кэш статических позиций для ускорения Stockfish и защиты от повторных вычислений.

| Колонка | SQLite тип | Constraints | Описание |
|---|---|---|---|
| `cacheKey` | `TEXT` | `PK` | Формат: `"${zobristHex}|${normalizedFenKey}|${engineVersion}"` |
| `zobristHash` | `INTEGER` | `NOT NULL` | 64-битный Zobrist-хэш для быстрой диагностики/индексации |
| `normalizedFen` | `TEXT` | `NOT NULL` | Первые 4 поля FEN (расстановка, очередь хода, рокировки, en passant). Исключает halfmove/fullmove ради переиспользования транспозиций |
| `engineVersion` | `TEXT` | `NOT NULL` | Строка версии/профиля движка (смена весов NNUE автоматически изолирует кэш) |
| `depth` | `INTEGER` | `NOT NULL` | Максимальная достигнутая глубина |
| `multiPv` | `INTEGER` | `NOT NULL` | Число линий в `pvsJson` (`1..5`) |
| `scoreType` | `TEXT` | `NOT NULL` | `CP \| MATE \| TB` |
| `scoreValue` | `INTEGER` | `NOT NULL` | Лучшая оценка (с перспективы белых) |
| `wdlW` | `INTEGER` | `NULL` | Пермилле победы белых |
| `wdlD` | `INTEGER` | `NULL` | Пермилле ничьей |
| `wdlL` | `INTEGER` | `NULL` | Пермилле победы чёрных |
| `bestMoveUci` | `TEXT` | `NULL` | Лучший ход в данной позиции |
| `pvsJson` | `TEXT` | `NOT NULL` | JSON-список объектов `{rank, scoreType, scoreValue, wdlW, wdlD, wdlL, movesUci[]}` |
| `tbHits` | `INTEGER` | `NOT NULL DEFAULT 0` | Число обращений к Syzygy |
| `nodes` | `INTEGER` | `NOT NULL DEFAULT 0` | Просчитанные узлы |
| `createdAt` | `INTEGER` | `NOT NULL` | Время создания записи (UTC ms) |
| `lastAccessedAt` | `INTEGER` | `NOT NULL` | Время последнего чтения/обновления (для LRU) |

**Правила записи и вытеснения (LRU):**
- **Защита от перезаписи более глубокой оценки мелкой:** upsert перезаписывает существующую запись только если:
  `(newDepth > existing.depth) OR (newDepth == existing.depth AND newMultiPv >= existing.multiPv)`.
- **Безопасность коллизий:** включение `normalizedFen` в `cacheKey` исключает теоретические коллизии 64-битного Zobrist-хэша.
- **Оговорка о правиле 50 ходов:** для позиций с `halfmoveClock >= 80` (риск ничьей по 50 ходам) Game Review обязан пропускать чтение `position_eval_cache` (или форсировать пересчёт), так как нормализованный ключ намеренно игнорирует счётчик полуходов.
- **Политика LRU-очистки:** фоновая задача (после завершения Game Review или через `WorkManager` при idle/charging) проверяет `COUNT(*)`. При превышении лимита (по умолчанию `MAX_EVAL_CACHE_ROWS = 100_000`, настраиваемо в Settings) удаляются самые старые записи по индексу `idx_pos_cache_lru (lastAccessedAt ASC)` до уровня `80%` лимита (`80_000`).
- **Оптимизация записи `lastAccessedAt`:** чтобы не вызывать лишний `UPDATE` на каждое чтение внутри цикла разбора, `lastAccessedAt` обновляется не чаще раза в 24 часа для конкретной строки (`WHERE cacheKey = :key AND lastAccessedAt < :threshold`).

---

### 3.6. Таблица `coach_profiles`

Хранит встроенного маскота (`CatChessCoach`) и пользовательские профили ИИ-тренера.

| Колонка | SQLite тип | Constraints | Описание |
|---|---|---|---|
| `id` | `TEXT` | `PK` | Slug для встроенных (например, `"cat_coach_default"`) или UUID v4 для пользовательских |
| `name` | `TEXT` | `NOT NULL` | Отображаемое имя тренера |
| `isBuiltIn` | `INTEGER` | `NOT NULL DEFAULT 0` | Защита встроенного профиля от удаления |
| `avatarKey` | `TEXT` | `NULL` | Ключ встроенного векторного аватара |
| `avatarUri` | `TEXT` | `NULL` | Локальный путь/URI пользовательского аватара |
| `systemPrompt` | `TEXT` | `NOT NULL` | Системная инструкция тренера |
| `tone` | `TEXT` | `NOT NULL` | `SUPPORTIVE \| ANALYTICAL \| STRICT \| CONCISE \| STORYTELLER` |
| `verbosity` | `TEXT` | `NOT NULL` | `SHORT \| MEDIUM \| DETAILED` |
| `maxChars` | `INTEGER` | `NOT NULL DEFAULT 280` | Лимит длины ответа (инвариант Zero-Jump карточки тренера) |
| `promptRevision` | `INTEGER` | `NOT NULL DEFAULT 1` | Инкрементируется при любом редактировании `systemPrompt`/`tone`/`verbosity`/`maxChars` для мгновенной инвалидации `coach_cache` |
| `createdAt` | `INTEGER` | `NOT NULL` | UTC ms |
| `updatedAt` | `INTEGER` | `NOT NULL` | UTC ms |

---

### 3.7. Таблица `coach_cache` (кэш ответов ИИ-тренера и шаблонов)

| Колонка | SQLite тип | Constraints | Описание |
|---|---|---|---|
| `cacheKey` | `TEXT` | `PK` | SHA-256 от `"$positionHash|$moveUci|$classification|$coachProfileId|$promptVersion|$promptRevision|$locale|$groundingDigest"` |
| `positionHash` | `INTEGER` | `NOT NULL` | 64-битный Zobrist-хэш позиции перед ходом (или после — строго фиксируется Агентом 8, рекомендуемый контракт: `zobristBefore`) |
| `moveUci` | `TEXT` | `NOT NULL` | Сделанный ход |
| `classification` | `TEXT` | `NOT NULL` | Категория хода (10 значений) |
| `coachProfileId` | `TEXT` | `NOT NULL FK -> coach_profiles(id) ON DELETE CASCADE` | Профиль тренера |
| `promptVersion` | `INTEGER` | `NOT NULL` | Глобальная версия шаблона промпта Агента 8 |
| `locale` | `TEXT` | `NOT NULL` | BCP-47 локаль (`"ru"`, `"en"`) |
| `headline` | `TEXT` | `NOT NULL` | Короткий заголовок без эмодзи (до 60 символов) |
| `explanation` | `TEXT` | `NOT NULL` | Основное объяснение в рамках `maxChars` |
| `keyTakeaway` | `TEXT` | `NOT NULL` | Краткий вывод / совет |
| `toneMood` | `TEXT` | `NOT NULL` | Состояние маскота (например, `PRAISE`, `NEUTRAL`, `THINKING`, `ALERT`, `CELEBRATE`) |
| `source` | `TEXT` | `NOT NULL` | `LLM \| OFFLINE_TEMPLATE` |
| `modelId` | `TEXT` | `NULL` | Идентификатор модели (`"gemini-2.5-flash"` и т. д.; `NULL` для оффлайн-шаблонов) |
| `createdAt` | `INTEGER` | `NOT NULL` | UTC ms |
| `lastAccessedAt` | `INTEGER` | `NOT NULL` | UTC ms (для LRU и TTL) |

**Политика кэширования и вытеснения:**
- Если запись `OFFLINE_TEMPLATE` уже в кэше, а позже появился успешный ответ `LLM` для того же ключа, `LLM` имеет приоритет и перезаписывает запись (обратное — запрещено).
- Лимит кэша по умолчанию: `MAX_COACH_CACHE_ROWS = 20_000`.
- TTL для `LLM` ответов: 90 дней без обращения (при отсутствии сети просроченная запись всё равно может отдаваться как fallback до появления сети).
- При редактировании пользовательского `coach_profile` увеличивается `promptRevision`, что делает старые ответы автоматически неактуальными (фоновая чистка по `profileId` + `lastAccessedAt`).

---

### 3.8. Таблица `skins` (реестр встроенных и импортированных скинов)

| Колонка | SQLite тип | Constraints | Описание |
|---|---|---|---|
| `id` | `TEXT` | `PK` | Стабильный ID (`"builtin_dark_classic"` или slug/UUID импортированного скина) |
| `name` | `TEXT` | `NOT NULL` | Название скина |
| `author` | `TEXT` | `NOT NULL` | Автор / источник |
| `source` | `TEXT` | `NOT NULL` | `BUILTIN \| USER_IMPORT` |
| `installPath` | `TEXT` | `NOT NULL` | Относительный путь внутри `filesDir/skins/` или `"asset://skins/..."` |
| `hasPieces` | `INTEGER` | `NOT NULL` | Содержит ли скин набор фигур |
| `hasBoard` | `INTEGER` | `NOT NULL` | Содержит ли скин текстуру/палитру доски |
| `hasSounds` | `INTEGER` | `NOT NULL` | Содержит ли скин звуковой пакет |
| `schemaVersion` | `INTEGER` | `NOT NULL` | Версия манифеста скина (контракт Агента 7) |
| `isActive` | `INTEGER` | `NOT NULL DEFAULT 0` | Признак активного скина (не более одного активного скина!) |
| `installedAt` | `INTEGER` | `NOT NULL` | UTC ms |

**Гарантия ровно одного активного скина:**
- Частичный уникальный индекс `CREATE UNIQUE INDEX idx_skins_single_active ON skins(isActive) WHERE isActive = 1`.
- Переключение выполняется внутри `database.withTransaction`: сначала `UPDATE skins SET isActive = 0 WHERE isActive = 1`, затем `UPDATE skins SET isActive = 1 WHERE id = :skinId`.
- Встроенный скин по умолчанию не может быть удалён (при удалении активного `USER_IMPORT` скина в той же транзакции активируется fallback-скин `"builtin_dark_classic"`).

---

### 3.9. Таблица `user_stats_daily` (дневные агрегаты прогресса)

Предрассчитанная витрина для мгновенных графиков прогресса по неделям/месяцам без полного сканирования `games` и `move_analyses`.

**Составной PK:** `(statDate, source, playerColor)` — максимум `3 источника * 2 цвета = 6 строк` на один календарный день (~2 190 строк за год).

| Колонка | SQLite тип | Constraints | Описание |
|---|---|---|---|
| `statDate` | `TEXT` | `PK` | Дата в формате ISO-8601 `"YYYY-MM-DD"` (в локальной таймзоне пользователя на момент старта партии) |
| `source` | `TEXT` | `PK` | `PLAYED \| IMPORTED \| PUZZLE` |
| `playerColor` | `TEXT` | `PK` | `WHITE \| BLACK` (сторонние `BOTH` не смешиваются со статистикой игрока!) |
| `gamesPlayed` | `INTEGER` | `NOT NULL DEFAULT 0` | Завершённых партий (`result != '*'`) |
| `gamesReviewed` | `INTEGER` | `NOT NULL DEFAULT 0` | Партий с завершённым Game Review |
| `wins` | `INTEGER` | `NOT NULL DEFAULT 0` | Побед игрока |
| `draws` | `INTEGER` | `NOT NULL DEFAULT 0` | Ничьих |
| `losses` | `INTEGER` | `NOT NULL DEFAULT 0` | Поражений игрока |
| `accuracySum` | `REAL` | `NOT NULL DEFAULT 0.0` | Сумма точности по разобранным партиям (для корректного взвешенного среднего!) |
| `accuracyCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Число партий в `accuracySum` |
| `openingAccSum` | `REAL` | `NOT NULL DEFAULT 0.0` | Сумма точности в дебюте |
| `openingAccCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Число записей |
| `middlegameAccSum` | `REAL` | `NOT NULL DEFAULT 0.0` | Сумма точности в миттельшпиле |
| `middlegameAccCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Число записей |
| `endgameAccSum` | `REAL` | `NOT NULL DEFAULT 0.0` | Сумма точности в эндшпиле |
| `endgameAccCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Число записей |
| `estEloSum` | `INTEGER` | `NOT NULL DEFAULT 0` | Сумма `Est. Elo` |
| `estEloCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Число записей |
| `totalMoves` | `INTEGER` | `NOT NULL DEFAULT 0` | Всего проанализированных ходов игрока |
| `brilliantCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `BRILLIANT` |
| `greatCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `GREAT` |
| `bestCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `BEST` |
| `excellentCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `EXCELLENT` |
| `goodCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `GOOD` |
| `bookCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `BOOK` |
| `inaccuracyCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `INACCURACY` |
| `mistakeCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `MISTAKE` |
| `missCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `MISS` |
| `blunderCount` | `INTEGER` | `NOT NULL DEFAULT 0` | Счётчик `BLUNDER` |
| `motifCountsJson` | `TEXT` | `NOT NULL DEFAULT '{}'` | JSON-словарь частот ошибок по тактическим мотивам, например `{"fork":4,"hanging_piece":7}` |
| `updatedAt` | `INTEGER` | `NOT NULL` | UTC ms последнего пересчёта дня |

**Стратегия консистентности `user_stats_daily`:**
- Вместо хрупких инкрементальных `+1/-1` операций (которые расходятся при повторном разборе партии, изменении `playerColor` или удалении), пересчёт затронутого бакета `(statDate, source, playerColor)` выполняется **полностью детерминированно** внутри той же `withTransaction`, где сохраняется завершённая партия, результат Game Review или происходит удаление партии.
- Поскольку в одном дне у пользователя обычно от 1 до 50 партий, пересчёт бакета занимает **< 2 мс**.
- Дополнительно предоставляется метод `recomputeAllDailyStats()` (используется при миграциях или в меню «Обслуживание БД»).

---

### 3.10. Внешние ключи и политика удаления

| Таблица | Колонка | Цель | `onDelete` | Обоснование |
|---|---|---|---|---|
| `game_moves` | `gameId` | `games.id` | `CASCADE` | Удаление партии обязано удалить все её ходы |
| `game_moves` | `parentMoveId` | `game_moves.id` | `CASCADE` | Удаление хода/ветки удаляет всю дочернюю подветку |
| `move_analyses` | `moveId` | `game_moves.id` | `CASCADE` | Удаление хода удаляет его привязанный анализ |
| `coach_cache` | `coachProfileId` | `coach_profiles.id` | `CASCADE` | Удаление пользовательского профиля чистит его кэш ответов |
| `move_analyses` | `positionCacheKey` | (логич. ссылка) | без FK | LRU-чистка `position_eval_cache` не должна каскадно затирать готовые разборы |

> **Критично для SQLite:** при каждом открытии соединения обязательно выполнять `PRAGMA foreign_keys = ON`. Room делает это автоматически при наличии `@ForeignKey`, а в `onOpen` callback дополнительно фиксируется весь набор PRAGMA.

---

### 3.11. Сводная карта индексов (`CREATE INDEX`)

Каждый индекс привязан к конкретному запросу; избыточные индексы исключены, чтобы не замедлять вставку при массовом PGN-импорте.

| Таблица | Имя индекса | Колонки / условие | Тип | Обслуживаемый запрос |
|---|---|---|---|---|
| `games` | `idx_games_uuid` | `(gameUuid)` | `UNIQUE` | Поиск по UUID (навигация, диплинки, экспорт) |
| `games` | `idx_games_dedup_hash` | `(dedupHash)` | `UNIQUE` | Мгновенная дедупликация при импорте PGN |
| `games` | `idx_games_started_id` | `(startedAt DESC, id DESC)` | `INDEX` | Основная keyset-пагинация журнала без сортировки и `OFFSET` |
| `games` | `idx_games_source_started_id` | `(source, startedAt DESC, id DESC)` | `INDEX` | Фильтр «Мои партии / Импорт / Задачи» с пагинацией |
| `games` | `idx_games_reviewed_started_id` | `(isReviewed, startedAt DESC, id DESC)` | `INDEX` | Фильтр «С разбором / Без разбора» |
| `games` | `idx_games_favorite_started_id` | `(isFavorite, startedAt DESC, id DESC)` | `INDEX` | Вкладка «Избранное» |
| `games` | `idx_games_eco_started` | `(ecoCode, startedAt DESC)` | `INDEX` | Фильтр по дебюту и группировка Top-5 дебютов |
| `games` | `idx_games_color_result` | `(playerColor, result, startedAt DESC)` | `INDEX` | Фильтры побед/поражений/ничьих и цвета |
| `games` | `idx_games_interrupted` | `(isInterrupted, updatedAt DESC)` | `INDEX` (Room) / partial `WHERE isInterrupted = 1` | Поиск прерванной партии для восстановления при старте |
| `game_moves` | `idx_game_moves_game_mainline_ply` | `(gameId, isMainLine, ply)` | `INDEX` | Загрузка главной линии партии и Eval Graph |
| `game_moves` | `idx_game_moves_mainline_unique` | `(gameId, ply) WHERE isMainLine = 1` | `PARTIAL UNIQUE` (raw SQL в `onCreate`) | Инвариант: ровно 1 главный ход на полуход |
| `game_moves` | `idx_game_moves_parent_order` | `(parentMoveId, branchOrder)` | `INDEX` | Обход и раскрытие дочерних вариантов в дереве |
| `game_moves` | `idx_game_moves_zobrist` | `(zobristHash)` | `INDEX` | Поиск партий по позиции (транспозиции в журнале) |
| `move_analyses` | `idx_move_analyses_move_id` | `(moveId)` | `UNIQUE` | Join 1:0..1 с `game_moves` |
| `move_analyses` | `idx_move_analyses_classification` | `(classification)` | `INDEX` | Быстрые выборки критических ошибок / блестящих ходов |
| `position_eval_cache` | `idx_pos_cache_zobrist_engine` | `(zobristHash, engineVersion, depth DESC)` | `INDEX` | Диагностика и fallback-lookup по позиции |
| `position_eval_cache` | `idx_pos_cache_lru` | `(lastAccessedAt ASC)` | `INDEX` | Быстрое LRU-вытеснение старых оценок |
| `coach_cache` | `idx_coach_cache_lookup` | `(positionHash, moveUci, coachProfileId, locale)` | `INDEX` | Быстрая инспекция и инвалидация по позиции/профилю |
| `coach_cache` | `idx_coach_cache_profile` | `(coachProfileId)` | `INDEX` | Каскадное удаление и сброс кэша профиля |
| `coach_cache` | `idx_coach_cache_lru` | `(lastAccessedAt ASC)` | `INDEX` | Периодическая LRU/TTL-очистка |
| `skins` | `idx_skins_single_active` | `(isActive) WHERE isActive = 1` | `PARTIAL UNIQUE` (raw SQL в `onCreate`) | Инвариант: не более одного активного скина |
| `user_stats_daily` | `idx_stats_date` | `(statDate DESC)` | `INDEX` | Выборка окна прогресса за 7/30/90/365 дней |

> **Примечание по Room и partial unique indexes:** в Room 2.6+ аннотация `@Index` не поддерживает выражение `WHERE ...`. Поэтому `idx_game_moves_mainline_unique` и `idx_skins_single_active` создаются через `RoomDatabase.Callback.onCreate()` (а для будущих версий — в соответствующем `Migration`), и дублируются проверкой в автотесте миграций.

---

### 3.12. Настройка SQLite PRAGMA, WAL и транзакции

В `RoomDatabase.Builder` задаётся `JournalMode.WRITE_AHEAD_LOGGING`. В `onConfigure` / `onOpen`:

```sql
PRAGMA foreign_keys = ON;
PRAGMA synchronous = NORMAL;       -- безопасно в режиме WAL (не теряет транзакции при краше процесса)
PRAGMA busy_timeout = 5000;        -- до 5 с ожидания при параллельном доступе Review + Journal
PRAGMA cache_size = -16384;        -- 16 МБ страничного кэша SQLite
PRAGMA temp_store = MEMORY;        -- временные таблицы сортировки/GROUP BY в RAM
PRAGMA mmap_size = 67108864;       -- 64 МБ memory-mapped I/O для быстрого чтения индексов
PRAGMA auto_vacuum = INCREMENTAL;  -- только на onCreate: предотвращает вечное раздувание файла
```

**Правила транзакций:**
1. Любая составная запись (сохранение партии + ходов + обновление `user_stats_daily`; сохранение Game Review + сводных полей `games` + кэш оценок + пересчёт `user_stats_daily`; переключение активного скина) оборачивается в `database.withTransaction { ... }`.
2. **Батчинг:** при импорте multi-game PGN транзакция коммитится каждые **25–50 партий** (а не одна мега-транзакция на 5 000 игр и не отдельная транзакция на каждую игру). Это даёт максимальную скорость записи без удержания write-lock и разрастания WAL-журнала.
3. **Запрет долгих CPU/IO операций внутри транзакции:** вызов Stockfish, LLM, чтение файлов SAF и генерация SHA-256 выполняются **строго вне** `withTransaction`.
4. **Изоляция `@Transaction` для чтения:** при чтении дерева ходов вместе с анализами используется `@Transaction` в DAO, чтобы гарантировать консистентный снимок данных.
5. **WAL checkpointing:** после массового импорта или крупной LRU-очистки запускается `PRAGMA wal_checkpoint(TRUNCATE)` и при необходимости `PRAGMA incremental_vacuum(256)` в фоновой корутине.

---

### 3.13. Стратегия миграций Room и обслуживание БД

1. **`exportSchema = true`:** в Gradle модуля `:core:data` настраивается аргумент KSP:
   ```kotlin
   ksp {
       arg("room.schemaLocation", "$projectDir/schemas")
       arg("room.incremental", "true")
       arg("room.generateKotlin", "true")
   }
   ```
   JSON-файлы схем (`1.json`, `2.json`, ...) коммитятся в `git` и являются контрактом истории БД.
2. **Запрет деструктивных миграций в release:**
   - В `release`-сборках вызов `fallbackToDestructiveMigration()` и `fallbackToDestructiveMigrationOnDowngrade()` **категорически запрещён**.
   - В DI-провайдере `CatChessDatabase` запрет проверяется unit-тестом архитектуры (static check / build variant separation).
3. **Правила эволюции схемы:**
   - Аддитивные изменения (новая nullable-колонка или колонка с `DEFAULT`, новая таблица, новый индекс) оформляются через `AutoMigration` или явный `Migration(n, n+1)` с проверенным `ALTER TABLE`.
   - Изменение типа колонки, удаление или переименование колонки с данными выполняется только явной `Migration(n, n+1)` по классическому паттерну SQLite: создание `_new` таблицы -> `INSERT INTO _new SELECT ...` -> `DROP TABLE` -> `ALTER TABLE _new RENAME TO ...` -> пересоздание индексов и триггеров `games_fts` + вызов `INSERT INTO games_fts(games_fts) VALUES('rebuild')`.
   - При изменении логики расчёта агрегатов `user_stats_daily` миграция (или однократный `WorkManager` job по версии флага) инициирует `recomputeAllDailyStats()`.
4. **Автоматическое тестирование миграций:** каждый `Migration` покрывается `MigrationTestHelper` в CI с проверкой сохранения всех строк `games`, `game_moves`, `move_analyses`, частичных уникальных индексов и FTS-поиска.
5. **Обслуживание БД (в Settings -> Хранилище):**
   - Отображение статистики размера: основной файл БД + WAL, `games` count, `position_eval_cache` count, `coach_cache` count.
   - Кнопки: «Очистить кэш оценок» (не затрагивает сохранённые разборы партий!), «Очистить кэш ИИ-тренера», «Пересчитать статистику журнала», «Сжать базу данных» (`VACUUM`).

---

## 4. Журнал партий (`GameJournalRepository`)

### 4.1. Автосохранение завершённых и восстановление прерванных партий

- **Завершённые партии (`PLAYED`):**
  - В момент наступления терминального состояния (мат, пат, сдача, флаг, троекратное повторение, правило 50 ходов, недостаточно материала, ничья по согласию) игровой слой вызывает `GameJournalRepository.saveCompletedGame(draft)`.
  - В одной транзакции сохраняются строка в `games` (`isInterrupted = 0`, `endedAt = now`, канонический `pgnFull`, вычисленный `dedupHash`), все узлы `game_moves` главной линии и обновляется бакет `user_stats_daily`.
  - Сохранение идемпотентно по `gameUuid`: повторный вызов при пересоздании Activity не создаёт дубликат.
- **Прерванные / незавершённые партии (опционально, включено по умолчанию в настройках):**
  - После каждого хода (debounce 500 мс) или при переходе приложения в фон (`onStop`) сохраняется/обновляется черновик с `result = '*'`, `termination = "INTERRUPTED"`, `isInterrupted = 1`, `dedupHash = NULL`.
  - При следующем запуске UI проверяет `observeInterruptedGame()`: если найдена партия, пользователю предлагается «Продолжить» или «Сохранить в журнал / Удалить».
  - Когда черновик доигрывается до конца, та же строка переводится в `isInterrupted = 0`, получает финальный `result`, `endedAt`, `dedupHash` и попадает в `user_stats_daily`.
  - Настройка пользователя `autoSaveUnfinishedGames: Boolean` контролирует, сохранять ли брошенные партии при нажатии «Новая партия» или удалять черновик.

### 4.2. Постраничная загрузка: Keyset Pagination и Paging 3

Обычный `LIMIT 30 OFFSET 3000` вынуждает SQLite просканировать и отбросить 3 000 строк (`O(N)`). В CatChessCoach основным механизмом выбрана **keyset pagination** по детерминированной паре `(startedAt DESC, id DESC)`.

**SQL-шаблон keyset pagination:**

```sql
-- Первая страница (cursor == null):
SELECT id, gameUuid, source, whiteName, blackName, whiteElo, blackElo,
       playerColor, result, timeControl, ecoCode, openingName,
       startedAt, plyCount, isReviewed, isInterrupted,
       whiteAccuracy, blackAccuracy, isFavorite, tagsJson
FROM games
WHERE /* динамические фильтры */
ORDER BY startedAt DESC, id DESC
LIMIT :pageSize;

-- Следующая страница (cursor = {startedAt, id} последнего элемента предыдущей страницы):
SELECT /* те же узкие колонки, без pgnFull и notes! */
FROM games
WHERE /* динамические фильтры */
  AND (
    startedAt < :cursorStartedAt
    OR (startedAt = :cursorStartedAt AND id < :cursorId)
  )
ORDER BY startedAt DESC, id DESC
LIMIT :pageSize;
```

**Интеграция с Paging 3:**
- Предоставляются оба API:
  1. `getGamesKeyset(filter, cursor, limit): KeysetPage<GameListItem>` — для кастомных экранов, экспорта выборки и детерминированного предзапроса.
  2. `observeGamesPaged(filter): Flow<PagingData<GameListItem>>` — поверх кастомного `KeysetGamesPagingSource` (с `LoadParams.Key = GamePageCursor(startedAt, id)`), автоматически инвалидируемого при изменении таблицы `games` через `InvalidationTracker` Room!
- **Инвариант:** курсор `(startedAt, id)` уникален даже если две партии стартовали в одну и ту же миллисекунду (массовый PGN-импорт), поэтому дубликаты и пропуски строк при прокрутке исключены.

### 4.3. Фильтрация, сортировка и полнотекстовый поиск

Объект `GameJournalFilter` поддерживает произвольную комбинацию параметров (связаны логическим `AND`):

| Параметр | Поведение SQL |
|---|---|
| `sources: Set<GameSource>` | `source IN (?, ...)` |
| `playerColors: Set<PlayerColor>` | `playerColor IN (?, ...)` |
| `results: Set<GameResult>` | Точное совпадение `result IN (...)` |
| `outcomes: Set<PlayerOutcome>` | Относительно `playerColor`: `WIN` -> `(playerColor='WHITE' AND result='1-0') OR (playerColor='BLACK' AND result='0-1')`; аналогично `LOSS` и `DRAW` |
| `ecoPrefix: String?` | `ecoCode LIKE :prefix || '%'` (например, `"B"` — сицилианская группа, `"B90"` — Найдорф) |
| `openingQuery: String?` | Подстрока `openingName LIKE '%' || :q || '%'` (или через FTS) |
| `dateFromMs: Long?`, `dateToMs: Long?` | `startedAt >= :from AND startedAt <= :to` |
| `opponentEloMin: Int?`, `opponentEloMax: Int?` | Вычисляется по `CASE WHEN playerColor='WHITE' THEN blackElo WHEN playerColor='BLACK' THEN whiteElo ELSE NULL END BETWEEN :min AND :max` |
| `reviewState: ReviewFilter` | `ALL \| REVIEWED \| UNREVIEWED` (`isReviewed = 1/0`) |
| `favoritesOnly: Boolean` | `isFavorite = 1` |
| `includeInterrupted: Boolean` | По умолчанию `false` (скрывать временные черновики из основного списка, если пользователь явно не выбрал) |
| `requiredTags: Set<String>` | Каждый тег проверяется безопасно. См. примечание ниже. |
| `searchQuery: String?` | Полнотекстовый поиск по `games_fts` (`whiteName`, `blackName`, `ecoCode`, `openingName`, `notes`, `tagsJson`) |
| `sortOrder: GameSortOrder` | `DATE_DESC` (по умолчанию), `DATE_ASC`, `ACCURACY_DESC`, `ACCURACY_ASC`, `OPPONENT_ELO_DESC` |

**Безопасность FTS-запроса (`FtsQuerySanitizer`):**
Пользовательский ввод никогда не передаётся напрямую в `MATCH`. Строка разбивается по пробелам, из каждого токена удаляются спецсимволы FTS4 (`"`, `*`, `^`, `(`, `)`, `:`, `-`, `+`), пустые токены отбрасываются, каждый оставшийся оборачивается в `"${token}*"` и соединяется пробелом (неявный `AND` в FTS4). Например, ввод `Carlsen найдорф!` превращается в `"Carlsen"* "найдорф"*`. Это гарантирует отсутствие `SQLiteException: fts4: syntax error` и работает как префиксный поиск.

**Фильтрация по тегам (`tagsJson`):**
Чтобы гарантировать совместимость на всех Android API 24+ (где функция `json_each()` доступна не на всех OEM-сборках SQLite < 3.38), хранение тегов нормализуется в нижний регистр без кавычек/слешей (`^[a-zа-я0-9_-]{1,32}$`), а фильтр строит точный параметризованный шаблон `tagsJson LIKE '%"' || ? || '"%'` (защита от частичных совпадений вроде `tag` внутри `tag_2` обеспечивается обрамляющими двойными кавычками `"` в JSON-массиве).

**Защита от SQL-инъекций:**
Динамический запрос строится через `SimpleSQLiteQuery(sql, args.toTypedArray())`: все значения передаются строго как позиционные bind-аргументы `?`, никогда не конкатенируются в текст SQL. Метод DAO помечается `@RawQuery(observedEntities = [GameEntity::class])`.

### 4.4. Управление жизненным циклом, тегами и массовыми операциями

- Переключение «Избранное» (`setFavorite(gameId, isFavorite)`): одиночный точечный `UPDATE`, не требует пересчёта `user_stats_daily`.
- Редактирование заметок (`updateNotes`) и тегов (`updateTags`): обновляет поля, `updatedAt` и автоматически синхронизирует `games_fts` через Room triggers.
- Удаление одной партии или выборки ID: внутри `withTransaction` читаются `(statDate, source, playerColor)` удаляемых партий, выполняется `DELETE FROM games WHERE id IN (...)` (каскад чистит `game_moves` и `move_analyses`), затем пересчитываются затронутые бакеты `user_stats_daily`.
- `max` размер `IN (...)`: батчи по 500 ID (лимит `SQLITE_MAX_VARIABLE_NUMBER` на Android API 24-29 равен 999).

---

## 5. PGN / FEN I/O (`:core:data`)

### 5.1. Потоковый импорт PGN (буфер обмена, SAF, multi-game)

Источники импорта:
1. **Буфер обмена** (`String` -> `ByteArrayInputStream` UTF-8).
2. **Файл через Android SAF** (`Intent.ACTION_OPEN_DOCUMENT`, `type = "*/*"` с фильтром `.pgn` / `application/x-chess-pgn` / `text/plain` -> `ContentResolver.openInputStream(uri)`).
3. **Multi-game архивы** (от десятков до тысяч партий, 5–100 МБ).

**Архитектура потокового парсера (`StreamingPgnReader`):**
- Читает входной поток построчно через `BufferedReader` с буфером `64 КБ` (память — O(1) относительно размера файла).
- Автоматически снимает UTF-8 BOM (`\uFEFF`) и определяет кодировку при невалидных байтах UTF-8 (fallback: `windows-1251` / `ISO-8859-1` по эвристике).
- Конечный автомат состояний строки:
  - `SEEK_HEADERS` -> обнаружение `[Tag "Value"]`
  - `IN_HEADERS` -> накопление тегов (поддержка экранирования `\"` и `\\`)
  - `IN_MOVETEXT` -> потоковая токенизация текста ходов, обработка `{...}` (включая многострочные комментарии), `;` (строчные комментарии до EOL), `(...)` (стек вложенных RAV-вариантов), `$N` (NAG), номеров ходов `1.`, `1...`, финального токена `1-0 | 0-1 | 1/2-1/2 | *`.
  - Пустая строка + новый `[Tag ...]` после movetext (или EOF) завершает текущую партию и немедленно отдаёт `ParsedPgnGame` в конвейер валидации и записи.
- **Прогресс и отмена:** возвращает `Flow<PgnImportProgress>` (`bytesRead`, `totalBytes`, `gamesParsed`, `gamesImported`, `gamesSkippedDuplicate`, `gamesFailed`, `currentTitle`, `isFinished`). На каждой партии вызывается `currentCoroutineContext().ensureActive()` для мгновенной отмены пользователем.
- **Извлекаемые inline-теги внутри `{...}`:**
  - `[%eval 0.45]` / `[%eval #-3]` -> предзаполнение базовой оценки (опционально с пометкой `engineVersion = "pgn_imported"`, чтобы отличать от локального Stockfish).
  - `[%clk 0:09:42.5]` -> `clockRemainingMs`.
  - `[%emt 0:00:05.2]` -> `thinkTimeMs`.
  - `[%cal ...]` / `[%csl ...]` -> корректно пропускаются и не попадают как мусор в `userComment`.
- **Батчевая запись в Room:** партии собираются в буфер по `25` штук, после чего записываются одной `withTransaction` (включая `game_moves` и последующий пересчёт уникальных затронутых бакетов `user_stats_daily`).

### 5.2. Дедупликация и обработка ошибок грязных PGN

**Формула канонического `dedupHash`:**
`SHA-256` (UTF-8, lower-case hex, 64 символа) от строки, разделённой `\u001F`:

```text
normalized(White) | normalized(Black) | normalized(Date) |
normalized(Round) | normalized(Result) | normalized(initialFen) |
mainlineMovesUci.joinToString(" ")
```

Правила нормализации:
- `trim()`, сжатие повторных пробелов, `lowercase(Locale.ROOT)`.
- Неизвестные заголовки (`"?"`, `""`, `"-"`) приводятся к `""`.
- Пробелы, комментарии, NAGs, часы и побочные варианты **не входят** в хэш — поэтому один и тот же матч с Lichess и Chess.com (или с добавленными комментариями) гарантированно распознаётся как дубликат.
- `mainlineMovesUci` строится через валидацию легальности ходов модулем `:core:chess` — это также нормализует альтернативные SAN-записи (`0-0` vs `O-O`, лишние `+`/`#`, избыточные дизамбигуации).

**Режимы поведения при конфликте `dedupHash` (`DuplicatePolicy`):**
- `SKIP` (по умолчанию): партия пропускается, инкрементируется `gamesSkippedDuplicate`.
- `REPLACE_METADATA`: обновляются отсутствующие `elo`/`ecoCode`/`openingName`/`notes` и объединяются `tagsJson`, существующий разбор Stockfish не затирается.
- `IMPORT_AS_COPY`: `dedupHash` записывается как `NULL` (позволяет явно сохранить копию вручную).

**Обработка некорректных/редких PGN:**
- Нелегальный ход в партии: партия не ломает импорт остальных 999 партий; фиксируется в `errors: List<PgnImportError>` (индекс партии, номер строки файла, краткая причина, превью `White vs Black`).
- `Variant "Chess960"` / `"Crazyhouse"` / `"Three-check"` и т. д.: в v1 пропускается с кодом ошибки `UNSUPPORTED_VARIANT`.
- Нестандартный `FEN` при `SetUp "1"`: поддерживается полностью, валидируется через `:core:chess`.
- Оборванный файл без финального маркера результата: если есть валидные ходы, сохраняется с `result = "*"` и предупреждением `MISSING_RESULT_MARKER`.
- Защита от zip-bomb / аномальных файлов: лимит глубины вложенности RAV = `16`, лимит длины комментария на один ход = `16 КБ`, лимит ходов в одной партии = `1 500` полуходов.

### 5.3. Экспорт PGN и настраиваемые опции вывода

Экспорт поддерживает:
- одну партию (`exportGameToPgn(gameId, options)`);
- произвольную выборку ID или результат `GameJournalFilter` (потоковая запись в `OutputStream` через SAF `ACTION_CREATE_DOCUMENT` — память O(1)).

**Обязательный порядок Seven Tag Roster (стандарт PGN):**
`Event`, `Site`, `Date`, `Round`, `White`, `Black`, `Result`. Далее опциональные теги: `WhiteElo`, `BlackElo`, `TimeControl`, `ECO`, `Opening`, `Termination`, `SetUp` + `FEN` (если позиция не стартовая), и (если `includePrivateMetadata = true`) `CatChessAccuracyWhite`, `CatChessAccuracyBlack`, `CatChessEstEloWhite`, `CatChessEstEloBlack`, `CatChessEngine`.

**Опции `PgnExportOptions`:**

| Поле | Default | Описание |
|---|---|---|
| `includeAnalysisComments` | `true` | Вставлять текстовый комментарий/заголовок из `coach_cache` (или пользовательский `userComment`) |
| `includeEvalTags` | `true` | Добавлять `{[%eval 0.42]}` / `{[%eval #-3]}` в конце комментария хода |
| `includeClockTags` | `true` | Добавлять `{[%clk 0:04:15.3]}` (и `[%emt ...]`, если включено `includeEmtTags`) |
| `includeEmtTags` | `false` | Добавлять время на обдумывание `[%emt ...]` |
| `includeNags` | `true` | Добавлять стандартные NAG (`$3` = `!!`, `$1` = `!`, `$6` = `?!`, `$2` = `?`, `$4` = `??`) |
| `includeVariations` | `true` | Экспортировать сохранённые ветки пользователя из `game_moves` как вложенные RAV `(...)` |
| `includeBestLinePv` | `false` | Добавлять лучшую альтернативу PV1 как комментарий-вариант после ошибок (`?!`, `?`, `??`, `Miss`) |
| `includeUserNotes` | `true` | Добавлять заметки партии в заголовок или перед первым ходом `{...}` |
| `includePrivateMetadata` | `false` | Добавлять кастомные теги `CatChess*` |
| `lineWrapColumn` | `80` | Перенос строк movetext по границе токенов (не разрывая `{...}` на некорректном месте) |

### 5.4. Импорт/экспорт FEN и Android Share (`ACTION_SEND`)

- **FEN импорт:**
  - Чтение строки из буфера обмена / текстового поля.
  - Полная нормализация и проверка легальности (ровно по одному королю, отсутствие пешек на 1/8 горизонталях, отсутствие невозможного шаха неходившей стороне) делегируются `:core:chess`.
  - Валидная позиция открывается на доске анализа или сохраняется как новая партия/эндшпиль с `initialFen = normalizedFen` и `source = IMPORTED`.
- **FEN экспорт:**
  - Копирование в `ClipboardManager` (метка `"CatChessCoach FEN"`).
  - Мгновенный шаринг `Intent.ACTION_SEND` с `type = "text/plain"`.
- **PGN шаринг (`Intent.ACTION_SEND`):**
  - Если объём PGN **<= 100 КБ** (одиночная партия): `Intent.ACTION_SEND`, `type = "text/plain"`, `EXTRA_TEXT` (гарантированно ниже лимита Binder ~1 МБ).
  - Если объём **> 100 КБ** или экспорт выборки из нескольких партий: запись во временный файл `cacheDir/exports/catchess_export_<ts>.pgn`, получение `content://` URI через `FileProvider`, `Intent.ACTION_SEND` с `type = "application/x-chess-pgn"`, `EXTRA_STREAM = uri`, `FLAG_GRANT_READ_URI_PERMISSION`. Временные файлы старше 24 часов чистятся при старте приложения.

---

## 6. Спецификация аналитики партии и прогресса игрока

### 6.1. Интерактивный векторный Eval Graph

Компонент отрисовывается полностью векторно на Jetpack Compose `Canvas` с нулевой нагрузкой на БД во время взаимодействия.

#### Нормализация оси Y (`-1.0 .. +1.0`, с точки зрения белых)

1. **Приоритетный режим (есть WDL):**
   ```kotlin
   val whiteWinPct = (wdlWin + wdlDraw * 0.5) / 10.0  // 0.0 .. 100.0
   val y = ((whiteWinPct - 50.0) / 50.0).coerceIn(-1.0, 1.0)
   ```
   Обеспечивает 100% математическое соответствие Win% и точности Агента 4.
2. **Fallback-режим (только centipawns, без WDL):**
   Используется гладкая логистическая кривая (идентичная по форме Lichess Win%):
   ```kotlin
   val y = 2.0 / (1.0 + kotlin.math.exp(-0.00368208 * cp.toDouble())) - 1.0
   ```
   Ориентиры: `0 cp -> 0.00`, `+100 cp -> +0.18`, `+300 cp -> +0.50`, `+600 cp -> +0.80`, `+1000 cp -> +0.95`.
3. **Матовые оценки (`MATE`):**
   ```kotlin
   // m > 0: мат белых в m ходов; m < 0: мат чёрных в |m| ходов
   val sign = if (m > 0) 1.0 else -1.0
   val magnitude = (1.0 - (kotlin.math.abs(m) - 1).coerceAtMost(20) * 0.002).coerceIn(0.96, 1.0)
   val y = sign * magnitude
   ```
   Таким образом, `M1` упирается в `±1.00`, `M10` лежит на `±0.982`, сохраняя визуальную различимость форсированных матов.
4. **Табличные оценки (`TB`):**
   Выигрыш `±0.96`, ничья `0.0`.

#### Ось X, заливки и визуальные слои (Strict Dark UI)

- **Ось X:** индекс полухода главной линии `0 .. plyCount` (индекс `0` — стартовая позиция с дефолтной оценкой или первой оценкой до хода 1).
- **Фоновые зоны фаз (едва заметная прозрачность):** тонкие вертикальные разделители начала `Middlegame` и `Endgame`.
- **Центральная нулевая линия (`y = 0.0`):** тонкая пунктирная линия `#52525B` (`1.dp`).
- **Область преимущества белых (`y > 0`):** заливка светлой нейтральной областью `#F4F4F5` (alpha `0.88` на тёмном фоне графика) с тонкой верхней кромкой `#FFFFFF`.
- **Область преимущества чёрных (`y < 0`):** заливка глубоким сланцево-угольным цветом `#27272A` внутри тёмного контейнера графика `#141416`, линия `#71717A`.
- **Фон карточки графика:** `#141416` (контрастная подложка тёмной темы), скругление задаётся UI-архитектурой Агента 6.
- **Активный курсор текущего полухода:** вертикальная линия `1.5.dp` `#E4E4E7` + точка с обводкой на кривой, синхронизированная с позицией на доске.
- **Оптимизация рендера:** кривая строится через кэшируемый `remember(points, size)` объект `Path` (ломаная или монотонная кубическая сплайн-кривая Эрмита, без overshoot за `[-1, +1]`). При партии > 400 полуходов допускается объединение соседних некритических точек (критические ходы `!!`, `!`, `?`, `??`, `Miss` никогда не отбрасываются).

#### Маркеры критических моментов на графике

Отображаются **только** для ходов `BRILLIANT`, `GREAT`, `INACCURACY` (опционально при зуме / переключении), `MISTAKE`, `MISS`, `BLUNDER` (чтобы не перегружать линию десятками точек). Все маркеры — строго векторные круги/геометрические значки без эмодзи.

#### Интерактивность и синхронизация с доской

- **Tap:** по координате `x` вычисляется `ply = ((x / width) * plyCount).roundToInt().coerceIn(0, plyCount)` -> вызывается `onSelectPly(ply)`.
- **Horizontal Drag / Scrubbing:** непрерывное обновление `onSelectPly(ply)` во время жеста с фильтрацией дубликатов (эмитить только при смене `ply`).
- **Тактильный отклик (опционально):** `HapticFeedbackType.TextHandleMove` только при переходе курсора через точку критического момента (`!!`, `??`, `Miss`).
- **Floating Tooltip (Zero-Jump):** фиксированный зарезервированный слот над графиком (или overlay поверх графика, не сдвигающий доску!) показывает `ход (14... Nxf2!)`, оценку (`-2.4` / `M4`), `deltaWinPct` и метку классификации.
- **Accessibility:** `Modifier.semantics` с описанием числа ходов, максимального перевеса и текущего выбранного полухода + поддержка accessibility scroll actions (`+/- 1` ход).

---

### 6.2. Единая таблица классификации ходов (10 категорий)

Единая цветовая палитра (Single Source of Truth для `:core:analytics`, `:core:data` и `:feature:review`, подлежит финальной сверке с Агентами 4 и 6 на Quality Gate 1). **Абсолютно без эмодзи.**

| Enum (`MoveClassification`) | Глиф | PGN NAG | Цвет (Hex) | Отображение на Eval Graph | Роль в серии лучших ходов |
|---|---|---|---|---|---|
| `BRILLIANT` | `!!` | `$3` | `#1BADA6` | Крупный маркер (всегда) | Да |
| `GREAT` | `!` | `$1` | `#5C8BB0` | Средний маркер (всегда) | Да |
| `BEST` | `Best` | — | `#81B64C` | Без маркера (только в списке/таблице) | Да |
| `EXCELLENT` | `Exc` | — | `#96BC4B` | Без маркера | Нет |
| `GOOD` | `Good` | — | `#95A584` | Без маркера | Нет |
| `BOOK` | `Book` | — | `#A88865` | Без маркера | Нейтрально (не прерывает и не увеличивает серию) |
| `INACCURACY` | `?!` | `$6` | `#F7C631` | Малый маркер (опционально/при акценте) | Нет (прерывает) |
| `MISTAKE` | `?` | `$2` | `#E58F2A` | Средний маркер (всегда) | Нет (прерывает) |
| `MISS` | `Miss` | — | `#D96B43` | Средний маркер (всегда) | Нет (прерывает) |
| `BLUNDER` | `??` | `$4` | `#CA3431` | Крупный маркер (всегда) | Нет (прерывает) |

> **Примечание по `BOOK`:** теоретический ход из книги не штрафует и не прерывает счётчик серии лучших ходов, но и не добавляет в него `+1`.

---

### 6.3. Сводный отчёт партии (`GameSummaryReport`)

Отображает сравнительную таблицу «Белые vs Чёрные» на экране Game Review.

| Метрика | Формула / источник | Примечания |
|---|---|---|
| Общая точность (`%`) | Среднее арифметическое `moveAccuracy` по всем не-`BOOK` ходам стороны (либо все ходы по формуле Агента 4) | 1 знак после запятой; совпадает с `games.whiteAccuracy` / `blackAccuracy` |
| Точность в дебюте (`OPENING`) | Среднее `moveAccuracy` по ходам стороны с `phase = OPENING` | `null`, если ходов в фазе нет (в UI рисуется `—`) |
| Точность в миттельшпиле (`MIDDLEGAME`) | Среднее `moveAccuracy` по ходам с `phase = MIDDLEGAME` | `null`, если фаза не достигнута |
| Точность в эндшпиле (`ENDGAME`) | Среднее `moveAccuracy` по ходам с `phase = ENDGAME` | `null`, если партия завершилась раньше |
| Ориентировочный рейтинг (`Est. Elo`) | Рассчитывается Агентом 4 из точности, сложности и рейтингов партии | Целое число, хранится в `games.whiteEstElo` / `blackEstElo` |
| Счётчик 10 категорий ходов | `GROUP BY side, classification` по `game_moves JOIN move_analyses` | Возвращаются все 10 ключей с `0`, если категория отсутствует |
| Средний `deltaWinPct` | `AVG(deltaWinPct)` по ходам стороны (кроме `BOOK`) | Отображается как `Avg Win% Loss` (например, `2.8%`) |
| Средняя потеря сентипешек (`ACPL`) | Опционально: `AVG(clamp(cpLoss, 0, 1000))` (только для не-матовых/нормализованных позиций) | Вторичный диагностический показатель для режима Stockfish Pro |
| Макс. серия лучших ходов | Макс. длина подряд идущих ходов стороны из `{BRILLIANT, GREAT, BEST}` (ходов `BOOK` пропускаются без сброса) | `Int` |
| Критические переломы (`turningPoints`) | Топ-N полуходов с максимальным `deltaWinPct` (по умолчанию `>= 10.0%`) | Кнопки быстрого перехода на графике |
| Крупнейшая ошибка (`biggestBlunderPly`) | `ply` хода стороны с максимальным `deltaWinPct` (при пороге `>= 10.0%`) | `Int?` |

---

### 6.4. Аналитика прогресса по журналу (`JournalProgressStats`)

Все графики строятся из `user_stats_daily` — время ответа **< 5 мс** независимо от числа партий.

#### 1. Динамика средней точности по неделям / месяцам

- Группировка `statDate` через SQLite `strftime`:
  - по неделям: `strftime('%Y-W%W', statDate)` (либо ISO-неделя в Kotlin из `LocalDate`, что точнее на границе года — рекомендуется группировать в Kotlin по ~365 возвращённым дневным строкам!).
  - по месяцам: `substr(statDate, 1, 7)` (`"YYYY-MM"`).
- **Критическая формула (взвешенное среднее):**
  ```kotlin
  // НЕЛЬЗЯ брать среднее от средних по дням!
  val avgAccuracy = if (sumAccCount > 0) sumAccSum / sumAccCount else null
  val avgOpeningAcc = if (sumOpenCount > 0) sumOpenSum / sumOpenCount else null
  val avgMiddlegameAcc = if (sumMidCount > 0) sumMidSum / sumMidCount else null
  val avgEndgameAcc = if (sumEndCount > 0) sumEndSum / sumEndCount else null
  ```
- Также возвращается число партий (`gamesPlayed`, `gamesReviewed`) и средний `Est. Elo` (`estEloSum / estEloCount`) за каждую точку периода.

#### 2. Соотношение Win / Draw / Loss

- Из `user_stats_daily` за выбранный период и фильтры `source` / `playerColor`:
  - `winRate = wins.toDouble() / total`
  - `drawRate = draws.toDouble() / total`
  - `lossRate = losses.toDouble() / total`
  - Отдельные срезы по цвету (`WHITE` vs `BLACK`) для выявления асимметрии.

#### 3. Топ-5 лучших и худших дебютов

Единственный запрос, обращающийся напрямую к `games` (обслуживается индексом `idx_games_eco_started`, по нескольким тысячам строк выполняется за **~3–8 мс**):

```sql
SELECT
    ecoCode,
    openingName,
    COUNT(*) AS gamesCount,
    SUM(CASE WHEN (playerColor = 'WHITE' AND result = '1-0')
               OR (playerColor = 'BLACK' AND result = '0-1') THEN 1 ELSE 0 END) AS wins,
    SUM(CASE WHEN result = '1/2-1/2' THEN 1 ELSE 0 END) AS draws,
    SUM(CASE WHEN (playerColor = 'WHITE' AND result = '0-1')
               OR (playerColor = 'BLACK' AND result = '1-0') THEN 1 ELSE 0 END) AS losses,
    AVG(CASE WHEN isReviewed = 1 THEN
        CASE WHEN playerColor = 'WHITE' THEN whiteAccuracy ELSE blackAccuracy END
    END) AS avgAccuracy,
    COUNT(CASE WHEN isReviewed = 1 THEN 1 END) AS reviewedCount
FROM games
WHERE isInterrupted = 0
  AND playerColor IN ('WHITE', 'BLACK')
  AND result != '*'
  AND ecoCode IS NOT NULL
  AND ecoCode != ''
  AND startedAt BETWEEN :fromMs AND :toMs
  AND (:source IS NULL OR source = :source)
GROUP BY ecoCode
HAVING COUNT(*) >= :minGames          -- по умолчанию minGames = 3 (настраиваемо: 3 / 5 / 10)
ORDER BY avgAccuracy DESC, (CAST(wins AS REAL) / COUNT(*)) DESC, COUNT(*) DESC
LIMIT 5;
```

- Для **худших 5 дебютов** используется обратный порядок: `avgAccuracy ASC` (при наличии `reviewedCount > 0`), затем `winRate ASC`, `gamesCount DESC`.
- Дебюты без `ecoCode` не загрязняют топ и считаются отдельно как `unknownOpeningGamesCount`.
- При недостаточном количестве дебютов с `avgAccuracy != NULL` (например, пользователь ещё мало пользовался Game Review) UI явно показывает пометку «Ранжировано по проценту побед» с fallback-сортировкой по `(wins + 0.5 * draws) / gamesCount`.

#### 4. Самые частые тактические ошибки (из `motifsJson`)

- **Быстрый путь (по умолчанию):** суммирование словарей `motifCountsJson` из строк `user_stats_daily` за выбранный период (в Kotlin, O(количество дней) < 1 мс).
- **Точный срез по конкретной категории/дебюту/периоду:** прямой запрос по `move_analyses.motifsJson` для ходов игрока с `classification IN ('INACCURACY', 'MISTAKE', 'MISS', 'BLUNDER')` с ограничением окна дат.
- Возвращается `List<MotifStat>` (отсортированный по убыванию частоты): `motifCode`, `count`, `shareOfErrors`, `avgDeltaWinPct`, `sampleGameId` и `samplePly` (для кнопки «Перейти к примеру»).

---

## 7. Kotlin-контракты модуля `:core:data`

Все типы располагаются в пакете `ru.chezok.catchess.core.data`. Зависимости остаются чистыми от UI и Android-виджетов, чтобы DAO/Repository легко тестировались и переиспользовались с Hilt или Koin.

### 7.1. Перечисления и общие DTO

```kotlin
package ru.chezok.catchess.core.data.model

enum class GameSource { PLAYED, IMPORTED, PUZZLE }

enum class PlayerColor { WHITE, BLACK, BOTH }

enum class GameResult(val pgnToken: String) {
    WHITE_WIN("1-0"),
    BLACK_WIN("0-1"),
    DRAW("1/2-1/2"),
    ONGOING("*");

    companion object {
        fun fromPgn(token: String): GameResult =
            entries.firstOrNull { it.pgnToken == token } ?: ONGOING
    }
}

enum class PlayerOutcome { WIN, DRAW, LOSS, ONGOING }

enum class GamePhase { OPENING, MIDDLEGAME, ENDGAME }

enum class ScoreType { CP, MATE, TB }

enum class MoveClassification(
    val glyph: String,
    val nag: Int?,
    val colorHex: Long,
    val showOnGraphByDefault: Boolean,
    val countsTowardBestStreak: Boolean,
    val breaksBestStreak: Boolean
) {
    BRILLIANT("!!", 3, 0xFF1BADA6L, showOnGraphByDefault = true, countsTowardBestStreak = true, breaksBestStreak = false),
    GREAT("!", 1, 0xFF5C8BB0L, showOnGraphByDefault = true, countsTowardBestStreak = true, breaksBestStreak = false),
    BEST("Best", null, 0xFF81B64CL, showOnGraphByDefault = false, countsTowardBestStreak = true, breaksBestStreak = false),
    EXCELLENT("Exc", null, 0xFF96BC4BL, showOnGraphByDefault = false, countsTowardBestStreak = false, breaksBestStreak = true),
    GOOD("Good", null, 0xFF95A584L, showOnGraphByDefault = false, countsTowardBestStreak = false, breaksBestStreak = true),
    BOOK("Book", null, 0xFFA88865L, showOnGraphByDefault = false, countsTowardBestStreak = false, breaksBestStreak = false),
    INACCURACY("?!", 6, 0xFFF7C631L, showOnGraphByDefault = false, countsTowardBestStreak = false, breaksBestStreak = true),
    MISTAKE("?", 2, 0xFFE58F2AL, showOnGraphByDefault = true, countsTowardBestStreak = false, breaksBestStreak = true),
    MISS("Miss", null, 0xFFD96B43L, showOnGraphByDefault = true, countsTowardBestStreak = false, breaksBestStreak = true),
    BLUNDER("??", 4, 0xFFCA3431L, showOnGraphByDefault = true, countsTowardBestStreak = false, breaksBestStreak = true)
}

enum class CoachTone { SUPPORTIVE, ANALYTICAL, STRICT, CONCISE, STORYTELLER }
enum class CoachVerbosity { SHORT, MEDIUM, DETAILED }
enum class CoachCacheSource { LLM, OFFLINE_TEMPLATE }
enum class SkinSource { BUILTIN, USER_IMPORT }
enum class ReviewFilter { ALL, REVIEWED, UNREVIEWED }
enum class GameSortOrder { DATE_DESC, DATE_ASC, ACCURACY_DESC, ACCURACY_ASC, OPPONENT_ELO_DESC }
enum class StatsBucketPeriod { WEEK, MONTH }
enum class DuplicatePolicy { SKIP, REPLACE_METADATA, IMPORT_AS_COPY }
```

### 7.2. Room Entities и FTS

```kotlin
package ru.chezok.catchess.core.data.db.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import ru.chezok.catchess.core.data.model.*

@Entity(
    tableName = "games",
    indices = [
        Index(value = ["gameUuid"], unique = true, name = "idx_games_uuid"),
        Index(value = ["dedupHash"], unique = true, name = "idx_games_dedup_hash"),
        Index(value = ["startedAt", "id"], name = "idx_games_started_id"),
        Index(value = ["source", "startedAt", "id"], name = "idx_games_source_started_id"),
        Index(value = ["isReviewed", "startedAt", "id"], name = "idx_games_reviewed_started_id"),
        Index(value = ["isFavorite", "startedAt", "id"], name = "idx_games_favorite_started_id"),
        Index(value = ["ecoCode", "startedAt"], name = "idx_games_eco_started"),
        Index(value = ["playerColor", "result", "startedAt"], name = "idx_games_color_result"),
        Index(value = ["isInterrupted", "updatedAt"], name = "idx_games_interrupted")
    ]
)
data class GameEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val gameUuid: String,
    val dedupHash: String?,
    val source: GameSource,
    val whiteName: String,
    val blackName: String,
    val whiteElo: Int?,
    val blackElo: Int?,
    val playerColor: PlayerColor,
    val result: GameResult,
    val termination: String?,
    val timeControl: String?,
    val ecoCode: String?,
    val openingName: String?,
    val startedAt: Long,
    val endedAt: Long?,
    val plyCount: Int,
    val isInterrupted: Boolean = false,
    val isReviewed: Boolean = false,
    val reviewEngineVersion: String? = null,
    val reviewDepth: Int? = null,
    val whiteAccuracy: Double? = null,
    val blackAccuracy: Double? = null,
    val whiteOpeningAcc: Double? = null,
    val whiteMiddlegameAcc: Double? = null,
    val whiteEndgameAcc: Double? = null,
    val blackOpeningAcc: Double? = null,
    val blackMiddlegameAcc: Double? = null,
    val blackEndgameAcc: Double? = null,
    val whiteEstElo: Int? = null,
    val blackEstElo: Int? = null,
    val isFavorite: Boolean = false,
    val tagsJson: String = "[]",
    val pgnFull: String = "",
    val initialFen: String,
    val notes: String = "",
    val updatedAt: Long
)

@Fts4(
    contentEntity = GameEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61
)
@Entity(tableName = "games_fts")
data class GameFtsEntity(
    val whiteName: String,
    val blackName: String,
    val ecoCode: String?,
    val openingName: String?,
    val notes: String,
    val tagsJson: String
)

@Entity(
    tableName = "game_moves",
    foreignKeys = [
        ForeignKey(
            entity = GameEntity::class,
            parentColumns = ["id"],
            childColumns = ["gameId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GameMoveEntity::class,
            parentColumns = ["id"],
            childColumns = ["parentMoveId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["gameId", "isMainLine", "ply"], name = "idx_game_moves_game_mainline_ply"),
        Index(value = ["parentMoveId", "branchOrder"], name = "idx_game_moves_parent_order"),
        Index(value = ["zobristHash"], name = "idx_game_moves_zobrist")
    ]
)
data class GameMoveEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val gameId: Long,
    val parentMoveId: Long?,
    val ply: Int,
    val isMainLine: Boolean,
    val branchOrder: Int = 0,
    val uci: String,
    val san: String,
    val fenAfter: String,
    val zobristHash: Long,
    val clockRemainingMs: Long?,
    val thinkTimeMs: Long?,
    val ecoCode: String?,
    val phase: GamePhase,
    val userComment: String? = null
)

@Entity(
    tableName = "move_analyses",
    foreignKeys = [
        ForeignKey(
            entity = GameMoveEntity::class,
            parentColumns = ["id"],
            childColumns = ["moveId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["moveId"], unique = true, name = "idx_move_analyses_move_id"),
        Index(value = ["classification"], name = "idx_move_analyses_classification")
    ]
)
data class MoveAnalysisEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val moveId: Long,
    val positionCacheKey: String?,
    val engineVersion: String,
    val scoreType: ScoreType,
    val scoreValue: Int,
    val wdlWin: Int?,
    val wdlDraw: Int?,
    val wdlLoss: Int?,
    val winPctBefore: Double,
    val winPctAfter: Double,
    val deltaWinPct: Double,
    val moveAccuracy: Double,
    val classification: MoveClassification,
    val bestMoveUci: String?,
    val bestMoveSan: String?,
    val pv1Json: String?,
    val pv2Json: String?,
    val pv3Json: String?,
    val threatUci: String?,
    val threatSan: String?,
    val seeValue: Int?,
    val isSacrifice: Boolean,
    val motifsJson: String = "[]",
    val depth: Int,
    val multiPv: Int,
    val nodes: Long,
    val analyzedAt: Long
)

@Entity(
    tableName = "position_eval_cache",
    indices = [
        Index(value = ["zobristHash", "engineVersion", "depth"], name = "idx_pos_cache_zobrist_engine"),
        Index(value = ["lastAccessedAt"], name = "idx_pos_cache_lru")
    ]
)
data class PositionEvalCacheEntity(
    @PrimaryKey val cacheKey: String,
    val zobristHash: Long,
    val normalizedFen: String,
    val engineVersion: String,
    val depth: Int,
    val multiPv: Int,
    val scoreType: ScoreType,
    val scoreValue: Int,
    val wdlW: Int?,
    val wdlD: Int?,
    val wdlL: Int?,
    val bestMoveUci: String?,
    val pvsJson: String,
    val tbHits: Long,
    val nodes: Long,
    val createdAt: Long,
    val lastAccessedAt: Long
)

@Entity(tableName = "coach_profiles")
data class CoachProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val isBuiltIn: Boolean,
    val avatarKey: String?,
    val avatarUri: String?,
    val systemPrompt: String,
    val tone: CoachTone,
    val verbosity: CoachVerbosity,
    val maxChars: Int,
    val promptRevision: Int = 1,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "coach_cache",
    foreignKeys = [
        ForeignKey(
            entity = CoachProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["coachProfileId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["positionHash", "moveUci", "coachProfileId", "locale"], name = "idx_coach_cache_lookup"),
        Index(value = ["coachProfileId"], name = "idx_coach_cache_profile"),
        Index(value = ["lastAccessedAt"], name = "idx_coach_cache_lru")
    ]
)
data class CoachCacheEntity(
    @PrimaryKey val cacheKey: String,
    val positionHash: Long,
    val moveUci: String,
    val classification: MoveClassification,
    val coachProfileId: String,
    val promptVersion: Int,
    val locale: String,
    val headline: String,
    val explanation: String,
    val keyTakeaway: String,
    val toneMood: String,
    val source: CoachCacheSource,
    val modelId: String?,
    val createdAt: Long,
    val lastAccessedAt: Long
)

@Entity(tableName = "skins")
data class SkinEntity(
    @PrimaryKey val id: String,
    val name: String,
    val author: String,
    val source: SkinSource,
    val installPath: String,
    val hasPieces: Boolean,
    val hasBoard: Boolean,
    val hasSounds: Boolean,
    val schemaVersion: Int,
    val isActive: Boolean,
    val installedAt: Long
)

@Entity(
    tableName = "user_stats_daily",
    primaryKeys = ["statDate", "source", "playerColor"],
    indices = [
        Index(value = ["statDate"], name = "idx_stats_date")
    ]
)
data class UserStatsDailyEntity(
    val statDate: String,
    val source: GameSource,
    val playerColor: PlayerColor,
    val gamesPlayed: Int,
    val gamesReviewed: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int,
    val accuracySum: Double,
    val accuracyCount: Int,
    val openingAccSum: Double,
    val openingAccCount: Int,
    val middlegameAccSum: Double,
    val middlegameAccCount: Int,
    val endgameAccSum: Double,
    val endgameAccCount: Int,
    val estEloSum: Long,
    val estEloCount: Int,
    val totalMoves: Int,
    val brilliantCount: Int,
    val greatCount: Int,
    val bestCount: Int,
    val excellentCount: Int,
    val goodCount: Int,
    val bookCount: Int,
    val inaccuracyCount: Int,
    val mistakeCount: Int,
    val missCount: Int,
    val blunderCount: Int,
    val motifCountsJson: String,
    val updatedAt: Long
)
```

### 7.3. TypeConverters

```kotlin
package ru.chezok.catchess.core.data.db

import androidx.room.TypeConverter
import ru.chezok.catchess.core.data.model.*

class CatChessTypeConverters {
    @TypeConverter fun fromGameSource(v: GameSource): String = v.name
    @TypeConverter fun toGameSource(v: String): GameSource = GameSource.valueOf(v)

    @TypeConverter fun fromPlayerColor(v: PlayerColor): String = v.name
    @TypeConverter fun toPlayerColor(v: String): PlayerColor = PlayerColor.valueOf(v)

    @TypeConverter fun fromGameResult(v: GameResult): String = v.pgnToken
    @TypeConverter fun toGameResult(v: String): GameResult = GameResult.fromPgn(v)

    @TypeConverter fun fromGamePhase(v: GamePhase): String = v.name
    @TypeConverter fun toGamePhase(v: String): GamePhase = GamePhase.valueOf(v)

    @TypeConverter fun fromScoreType(v: ScoreType): String = v.name
    @TypeConverter fun toScoreType(v: String): ScoreType = ScoreType.valueOf(v)

    @TypeConverter fun fromClassification(v: MoveClassification): String = v.name
    @TypeConverter fun toClassification(v: String): MoveClassification = MoveClassification.valueOf(v)

    @TypeConverter fun fromCoachTone(v: CoachTone): String = v.name
    @TypeConverter fun toCoachTone(v: String): CoachTone = CoachTone.valueOf(v)

    @TypeConverter fun fromCoachVerbosity(v: CoachVerbosity): String = v.name
    @TypeConverter fun toCoachVerbosity(v: String): CoachVerbosity = CoachVerbosity.valueOf(v)

    @TypeConverter fun fromCoachCacheSource(v: CoachCacheSource): String = v.name
    @TypeConverter fun toCoachCacheSource(v: String): CoachCacheSource = CoachCacheSource.valueOf(v)

    @TypeConverter fun fromSkinSource(v: SkinSource): String = v.name
    @TypeConverter fun toSkinSource(v: String): SkinSource = SkinSource.valueOf(v)
}
```

### 7.4. Проекции (Tuples) и аналитические DTO

```kotlin
package ru.chezok.catchess.core.data.model

import androidx.room.Embedded
import androidx.room.Relation
import ru.chezok.catchess.core.data.db.entity.GameMoveEntity
import ru.chezok.catchess.core.data.db.entity.MoveAnalysisEntity

/** Узкая проекция для списков журнала (без pgnFull и notes). */
data class GameListItemTuple(
    val id: Long,
    val gameUuid: String,
    val source: GameSource,
    val whiteName: String,
    val blackName: String,
    val whiteElo: Int?,
    val blackElo: Int?,
    val playerColor: PlayerColor,
    val result: GameResult,
    val timeControl: String?,
    val ecoCode: String?,
    val openingName: String?,
    val startedAt: Long,
    val plyCount: Int,
    val isReviewed: Boolean,
    val isInterrupted: Boolean,
    val whiteAccuracy: Double?,
    val blackAccuracy: Double?,
    val isFavorite: Boolean,
    val tagsJson: String
)

data class GameMoveWithAnalysis(
    @Embedded val move: GameMoveEntity,
    @Relation(parentColumn = "id", entityColumn = "moveId")
    val analysis: MoveAnalysisEntity?
)

/** Узкая проекция для мгновенного построения Eval Graph без PV JSON. */
data class EvalPointTuple(
    val moveId: Long,
    val ply: Int,
    val san: String,
    val phase: GamePhase,
    val scoreType: ScoreType?,
    val scoreValue: Int?,
    val wdlWin: Int?,
    val wdlDraw: Int?,
    val wdlLoss: Int?,
    val deltaWinPct: Double?,
    val classification: MoveClassification?
)

data class EvalGraphPoint(
    val ply: Int,
    val moveId: Long?,
    val san: String?,
    val phase: GamePhase,
    val normalizedY: Float, // -1.0f .. +1.0f (White perspective)
    val label: String,      // "+1.4", "-0.3", "M3", "TB+"
    val classification: MoveClassification?,
    val deltaWinPct: Double?,
    val showMarker: Boolean
)

data class GamePageCursor(
    val startedAt: Long,
    val id: Long
)

data class KeysetPage<T>(
    val items: List<T>,
    val nextCursor: GamePageCursor?,
    val hasMore: Boolean
)

data class GameJournalFilter(
    val sources: Set<GameSource> = emptySet(),
    val playerColors: Set<PlayerColor> = emptySet(),
    val results: Set<GameResult> = emptySet(),
    val outcomes: Set<PlayerOutcome> = emptySet(),
    val ecoPrefix: String? = null,
    val dateFromMs: Long? = null,
    val dateToMs: Long? = null,
    val opponentEloMin: Int? = null,
    val opponentEloMax: Int? = null,
    val reviewFilter: ReviewFilter = ReviewFilter.ALL,
    val favoritesOnly: Boolean = false,
    val includeInterrupted: Boolean = false,
    val requiredTags: Set<String> = emptySet(),
    val searchQuery: String? = null,
    val sortOrder: GameSortOrder = GameSortOrder.DATE_DESC
)

data class SideReviewStats(
    val accuracy: Double?,
    val openingAccuracy: Double?,
    val middlegameAccuracy: Double?,
    val endgameAccuracy: Double?,
    val estElo: Int?,
    val avgDeltaWinPct: Double?,
    val maxBestStreak: Int,
    val countsByClassification: Map<MoveClassification, Int>,
    val biggestBlunderPly: Int?
)

data class GameSummaryReport(
    val gameId: Long,
    val white: SideReviewStats,
    val black: SideReviewStats,
    val turningPointPlies: List<Int>,
    val evalGraph: List<EvalGraphPoint>
)

data class OpeningStatTuple(
    val ecoCode: String,
    val openingName: String?,
    val gamesCount: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int,
    val avgAccuracy: Double?,
    val reviewedCount: Int
)

data class AccuracyTrendPoint(
    val periodKey: String,   // "2026-W12" или "2026-03"
    val gamesPlayed: Int,
    val gamesReviewed: Int,
    val avgAccuracy: Double?,
    val avgOpeningAcc: Double?,
    val avgMiddlegameAcc: Double?,
    val avgEndgameAcc: Double?,
    val avgEstElo: Int?
)

data class WinDrawLossSummary(
    val total: Int,
    val wins: Int,
    val draws: Int,
    val losses: Int
)

data class MotifStat(
    val motifCode: String,
    val count: Int,
    val shareOfErrors: Double,
    val sampleGameId: Long? = null,
    val samplePly: Int? = null
)

data class JournalProgressStats(
    val accuracyTrend: List<AccuracyTrendPoint>,
    val wdlOverall: WinDrawLossSummary,
    val wdlAsWhite: WinDrawLossSummary,
    val wdlAsBlack: WinDrawLossSummary,
    val topBestOpenings: List<OpeningStatTuple>,
    val topWorstOpenings: List<OpeningStatTuple>,
    val rankedByWinRateFallback: Boolean,
    val frequentMotifs: List<MotifStat>,
    val unknownOpeningGamesCount: Int
)

data class BucketKey(
    val statDate: String,
    val source: GameSource,
    val playerColor: PlayerColor
)

data class StorageDiagnostics(
    val dbSizeBytes: Long,
    val walSizeBytes: Long,
    val gamesCount: Int,
    val movesCount: Int,
    val moveAnalysesCount: Int,
    val evalCacheCount: Int,
    val coachCacheCount: Int
)
```

### 7.5. DAO-интерфейсы

```kotlin
package ru.chezok.catchess.core.data.db.dao

import androidx.room.*
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import ru.chezok.catchess.core.data.db.entity.*
import ru.chezok.catchess.core.data.model.*

@Dao
interface GameDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(game: GameEntity): Long

    @Update
    suspend fun update(game: GameEntity)

    @Query("SELECT * FROM games WHERE id = :gameId")
    suspend fun getById(gameId: Long): GameEntity?

    @Query("SELECT * FROM games WHERE id = :gameId")
    fun observeById(gameId: Long): Flow<GameEntity?>

    @Query("SELECT * FROM games WHERE gameUuid = :uuid LIMIT 1")
    suspend fun getByUuid(uuid: String): GameEntity?

    @Query("SELECT * FROM games WHERE dedupHash = :hash LIMIT 1")
    suspend fun getByDedupHash(hash: String): GameEntity?

    @Query("SELECT * FROM games WHERE isInterrupted = 1 ORDER BY updatedAt DESC LIMIT 1")
    fun observeLatestInterrupted(): Flow<GameEntity?>

    @RawQuery(observedEntities = [GameEntity::class])
    suspend fun queryListItems(query: SupportSQLiteQuery): List<GameListItemTuple>

    @RawQuery(observedEntities = [GameEntity::class])
    fun observeGameIds(query: SupportSQLiteQuery): Flow<List<Long>>

    @Query("UPDATE games SET isFavorite = :favorite, updatedAt = :updatedAt WHERE id = :gameId")
    suspend fun setFavorite(gameId: Long, favorite: Boolean, updatedAt: Long)

    @Query("UPDATE games SET notes = :notes, updatedAt = :updatedAt WHERE id = :gameId")
    suspend fun updateNotes(gameId: Long, notes: String, updatedAt: Long)

    @Query("UPDATE games SET tagsJson = :tagsJson, updatedAt = :updatedAt WHERE id = :gameId")
    suspend fun updateTags(gameId: Long, tagsJson: String, updatedAt: Long)

    @Query("DELETE FROM games WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT id, startedAt, source, playerColor FROM games WHERE id IN (:ids)")
    suspend fun getBucketSourcesByIds(ids: List<Long>): List<GameBucketRefTuple>

    @Query("SELECT COUNT(*) FROM games")
    suspend fun countAll(): Int

    @Query("""
        SELECT * FROM games
        WHERE isInterrupted = 0
          AND source = :source
          AND playerColor = :playerColor
          AND startedAt BETWEEN :dayStartMs AND :dayEndMs
    """)
    suspend fun getGamesForDayBucket(
        source: GameSource,
        playerColor: PlayerColor,
        dayStartMs: Long,
        dayEndMs: Long
    ): List<GameEntity>

    @Query("""
        SELECT ecoCode, openingName,
               COUNT(*) AS gamesCount,
               SUM(CASE WHEN (playerColor = 'WHITE' AND result = '1-0')
                          OR (playerColor = 'BLACK' AND result = '0-1') THEN 1 ELSE 0 END) AS wins,
               SUM(CASE WHEN result = '1/2-1/2' THEN 1 ELSE 0 END) AS draws,
               SUM(CASE WHEN (playerColor = 'WHITE' AND result = '0-1')
                          OR (playerColor = 'BLACK' AND result = '1-0') THEN 1 ELSE 0 END) AS losses,
               AVG(CASE WHEN isReviewed = 1 THEN
                   CASE WHEN playerColor = 'WHITE' THEN whiteAccuracy ELSE blackAccuracy END
               END) AS avgAccuracy,
               COUNT(CASE WHEN isReviewed = 1 THEN 1 END) AS reviewedCount
        FROM games
        WHERE isInterrupted = 0
          AND playerColor IN ('WHITE', 'BLACK')
          AND result != '*'
          AND ecoCode IS NOT NULL AND ecoCode != ''
          AND startedAt BETWEEN :fromMs AND :toMs
          AND (:source IS NULL OR source = :source)
        GROUP BY ecoCode
        HAVING COUNT(*) >= :minGames
    """)
    suspend fun getOpeningStats(
        fromMs: Long,
        toMs: Long,
        source: GameSource?,
        minGames: Int
    ): List<OpeningStatTuple>

    @Query("""
        SELECT COUNT(*) FROM games
        WHERE isInterrupted = 0
          AND playerColor IN ('WHITE', 'BLACK')
          AND startedAt BETWEEN :fromMs AND :toMs
          AND (:source IS NULL OR source = :source)
          AND (ecoCode IS NULL OR ecoCode = '')
    """)
    suspend fun countUnknownOpeningGames(fromMs: Long, toMs: Long, source: GameSource?): Int
}

data class GameBucketRefTuple(
    val id: Long,
    val startedAt: Long,
    val source: GameSource,
    val playerColor: PlayerColor
)

@Dao
interface GameMoveDao {
    @Insert
    suspend fun insert(move: GameMoveEntity): Long

    @Insert
    suspend fun insertAll(moves: List<GameMoveEntity>): List<Long>

    @Query("SELECT * FROM game_moves WHERE gameId = :gameId AND isMainLine = 1 ORDER BY ply ASC")
    suspend fun getMainLine(gameId: Long): List<GameMoveEntity>

    @Transaction
    @Query("SELECT * FROM game_moves WHERE gameId = :gameId ORDER BY ply ASC, isMainLine DESC, branchOrder ASC")
    fun observeAllWithAnalyses(gameId: Long): Flow<List<GameMoveWithAnalysis>>

    @Transaction
    @Query("SELECT * FROM game_moves WHERE gameId = :gameId AND isMainLine = 1 ORDER BY ply ASC")
    suspend fun getMainLineWithAnalyses(gameId: Long): List<GameMoveWithAnalysis>

    @Query("""
        SELECT m.id AS moveId, m.ply, m.san, m.phase,
               a.scoreType, a.scoreValue, a.wdlWin, a.wdlDraw, a.wdlLoss,
               a.deltaWinPct, a.classification
        FROM game_moves m
        LEFT JOIN move_analyses a ON a.moveId = m.id
        WHERE m.gameId = :gameId AND m.isMainLine = 1
        ORDER BY m.ply ASC
    """)
    suspend fun getEvalPoints(gameId: Long): List<EvalPointTuple>

    @Query("UPDATE game_moves SET userComment = :comment WHERE id = :moveId")
    suspend fun updateUserComment(moveId: Long, comment: String?)

    @Query("DELETE FROM game_moves WHERE id = :branchRootMoveId AND isMainLine = 0")
    suspend fun deleteVariationBranch(branchRootMoveId: Long)

    @Query("DELETE FROM game_moves WHERE gameId = :gameId")
    suspend fun deleteAllForGame(gameId: Long)

    @Query("SELECT COUNT(*) FROM game_moves")
    suspend fun countAll(): Int
}

@Dao
interface MoveAnalysisDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<MoveAnalysisEntity>)

    @Query("SELECT * FROM move_analyses WHERE moveId = :moveId LIMIT 1")
    suspend fun getByMoveId(moveId: Long): MoveAnalysisEntity?

    @Query("""
        SELECT a.classification, a.motifsJson
        FROM move_analyses a
        INNER JOIN game_moves m ON m.id = a.moveId
        INNER JOIN games g ON g.id = m.gameId
        WHERE g.id IN (:gameIds)
          AND m.isMainLine = 1
          AND (
            (g.playerColor = 'WHITE' AND (m.ply % 2 = 1))
            OR (g.playerColor = 'BLACK' AND (m.ply % 2 = 0))
          )
    """)
    suspend fun getPlayerMoveDiagnosticsForGames(gameIds: List<Long>): List<MoveDiagnosticTuple>

    @Query("DELETE FROM move_analyses WHERE moveId IN (SELECT id FROM game_moves WHERE gameId = :gameId)")
    suspend fun deleteForGame(gameId: Long)

    @Query("SELECT COUNT(*) FROM move_analyses")
    suspend fun countAll(): Int
}

data class MoveDiagnosticTuple(
    val classification: MoveClassification,
    val motifsJson: String
)

@Dao
interface PositionEvalCacheDao {
    @Query("SELECT * FROM position_eval_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun get(cacheKey: String): PositionEvalCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putForce(entity: PositionEvalCacheEntity)

    @Query("""
        UPDATE position_eval_cache
        SET lastAccessedAt = :nowMs
        WHERE cacheKey = :cacheKey AND lastAccessedAt < :staleBeforeMs
    """)
    suspend fun touchIfStale(cacheKey: String, nowMs: Long, staleBeforeMs: Long)

    @Query("SELECT COUNT(*) FROM position_eval_cache")
    suspend fun countAll(): Int

    @Query("""
        DELETE FROM position_eval_cache
        WHERE cacheKey IN (
            SELECT cacheKey FROM position_eval_cache
            ORDER BY lastAccessedAt ASC
            LIMIT :limit
        )
    """)
    suspend fun evictOldest(limit: Int): Int

    @Query("DELETE FROM position_eval_cache")
    suspend fun clearAll()
}

@Dao
interface CoachProfileDao {
    @Query("SELECT * FROM coach_profiles ORDER BY isBuiltIn DESC, createdAt ASC")
    fun observeAll(): Flow<List<CoachProfileEntity>>

    @Query("SELECT * FROM coach_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CoachProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: CoachProfileEntity)

    @Query("DELETE FROM coach_profiles WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustom(id: String): Int
}

@Dao
interface CoachCacheDao {
    @Query("SELECT * FROM coach_cache WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun get(cacheKey: String): CoachCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: CoachCacheEntity)

    @Query("""
        UPDATE coach_cache
        SET lastAccessedAt = :nowMs
        WHERE cacheKey = :cacheKey AND lastAccessedAt < :staleBeforeMs
    """)
    suspend fun touchIfStale(cacheKey: String, nowMs: Long, staleBeforeMs: Long)

    @Query("DELETE FROM coach_cache WHERE coachProfileId = :profileId")
    suspend fun clearForProfile(profileId: String)

    @Query("DELETE FROM coach_cache WHERE source = 'LLM' AND lastAccessedAt < :expiresBeforeMs")
    suspend fun deleteExpiredLlm(expiresBeforeMs: Long): Int

    @Query("""
        DELETE FROM coach_cache
        WHERE cacheKey IN (
            SELECT cacheKey FROM coach_cache
            ORDER BY lastAccessedAt ASC
            LIMIT :limit
        )
    """)
    suspend fun evictOldest(limit: Int): Int

    @Query("SELECT COUNT(*) FROM coach_cache")
    suspend fun countAll(): Int

    @Query("DELETE FROM coach_cache")
    suspend fun clearAll()
}

@Dao
interface SkinDao {
    @Query("SELECT * FROM skins ORDER BY isActive DESC, source ASC, installedAt DESC")
    fun observeAll(): Flow<List<SkinEntity>>

    @Query("SELECT * FROM skins WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<SkinEntity?>

    @Query("SELECT * FROM skins WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SkinEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(skin: SkinEntity)

    @Query("UPDATE skins SET isActive = 0 WHERE isActive = 1")
    suspend fun deactivateAll()

    @Query("UPDATE skins SET isActive = 1 WHERE id = :skinId")
    suspend fun markActive(skinId: String)

    @Query("DELETE FROM skins WHERE id = :skinId AND source = 'USER_IMPORT'")
    suspend fun deleteUserSkin(skinId: String): Int
}

@Dao
interface UserStatsDailyDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserStatsDailyEntity)

    @Query("""
        DELETE FROM user_stats_daily
        WHERE statDate = :statDate AND source = :source AND playerColor = :playerColor
    """)
    suspend fun deleteBucket(statDate: String, source: GameSource, playerColor: PlayerColor)

    @Query("""
        SELECT * FROM user_stats_daily
        WHERE statDate BETWEEN :fromDate AND :toDate
          AND (:source IS NULL OR source = :source)
          AND (:playerColor IS NULL OR playerColor = :playerColor)
        ORDER BY statDate ASC
    """)
    fun observeRange(
        fromDate: String,
        toDate: String,
        source: GameSource?,
        playerColor: PlayerColor?
    ): Flow<List<UserStatsDailyEntity>>

    @Query("DELETE FROM user_stats_daily")
    suspend fun clearAll()
}
```

> **Примечание про `playerSide` при нечётном/чётном `ply`:** при нестандартном `initialFen` (где первый ход делают чёрные) проверка `m.ply % 2 == 1` в `getPlayerMoveDiagnosticsForGames` должна учитывать цвет первого хода в партии. В реализации `:core:data` рекомендуется определять сторону хода по `initialFen` (вспомогательная функция в Kotlin после чтения `(ply, classification, motifsJson)`) либо хранить `colorMoved` (один байт) при добавлении миграции.

### 7.6. Database класс и конфигурация фабрики

```kotlin
package ru.chezok.catchess.core.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import ru.chezok.catchess.core.data.db.dao.*
import ru.chezok.catchess.core.data.db.entity.*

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
    abstract fun userStatsDailyDao(): UserStatsDailyDao

    companion object {
        const val DB_NAME = "catchess_coach.db"

        fun create(context: Context): CatChessDatabase =
            Room.databaseBuilder(context.applicationContext, CatChessDatabase::class.java, DB_NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                // ЗАПРЕЩЕНО добавлять fallbackToDestructiveMigration() в release!
                .addCallback(object : Callback() {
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
                        db.execSQL("PRAGMA foreign_keys = ON")
                        db.execSQL("PRAGMA synchronous = NORMAL")
                        db.execSQL("PRAGMA busy_timeout = 5000")
                        db.execSQL("PRAGMA cache_size = -16384")
                        db.execSQL("PRAGMA temp_store = MEMORY")
                        db.execSQL("PRAGMA mmap_size = 67108864")
                    }
                })
                .build()
    }
}
```

### 7.7. Repository-интерфейсы и контракты PGN I/O

```kotlin
package ru.chezok.catchess.core.data.repository

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import ru.chezok.catchess.core.data.db.entity.*
import ru.chezok.catchess.core.data.model.*
import java.io.InputStream
import java.io.OutputStream

interface GameJournalRepository {
    suspend fun saveCompletedGame(game: GameEntity, mainLineMoves: List<GameMoveEntity>): Long
    suspend fun saveOrUpdateInterruptedGame(game: GameEntity, mainLineMoves: List<GameMoveEntity>): Long
    fun observeLatestInterruptedGame(): Flow<GameEntity?>
    suspend fun discardInterruptedGame(gameId: Long)

    suspend fun getGamesKeyset(
        filter: GameJournalFilter,
        cursor: GamePageCursor?,
        pageSize: Int = 30
    ): KeysetPage<GameListItemTuple>

    fun observeGamesPaged(filter: GameJournalFilter, pageSize: Int = 30): Flow<PagingData<GameListItemTuple>>

    fun observeGame(gameId: Long): Flow<GameEntity?>
    fun observeGameTree(gameId: Long): Flow<List<GameMoveWithAnalysis>>

    suspend fun saveGameReview(
        gameId: Long,
        engineVersion: String,
        depth: Int,
        analyses: List<MoveAnalysisEntity>,
        summaryFields: ReviewSummaryFields
    )

    suspend fun addVariationMoves(parentMoveId: Long, moves: List<GameMoveEntity>): List<Long>
    suspend fun deleteVariationBranch(branchRootMoveId: Long)
    suspend fun updateMoveComment(moveId: Long, comment: String?)

    suspend fun setFavorite(gameId: Long, isFavorite: Boolean)
    suspend fun updateNotes(gameId: Long, notes: String)
    suspend fun updateTags(gameId: Long, tags: Set<String>)
    suspend fun deleteGames(gameIds: Set<Long>)
}

data class ReviewSummaryFields(
    val whiteAccuracy: Double?,
    val blackAccuracy: Double?,
    val whiteOpeningAcc: Double?,
    val whiteMiddlegameAcc: Double?,
    val whiteEndgameAcc: Double?,
    val blackOpeningAcc: Double?,
    val blackMiddlegameAcc: Double?,
    val blackEndgameAcc: Double?,
    val whiteEstElo: Int?,
    val blackEstElo: Int?
)

interface AnalysisCacheRepository {
    suspend fun getPositionEval(
        zobristHash: Long,
        normalizedFen: String,
        engineVersion: String,
        halfmoveClock: Int
    ): PositionEvalCacheEntity?

    suspend fun putPositionEvalIfBetter(entity: PositionEvalCacheEntity)
    suspend fun pruneEvalCache(maxRows: Int = 100_000): Int
    suspend fun clearEvalCache()

    suspend fun getCoachExplanation(cacheKey: String): CoachCacheEntity?
    suspend fun putCoachExplanation(entry: CoachCacheEntity)
    suspend fun pruneCoachCache(maxRows: Int = 20_000, llmTtlDays: Int = 90): Int
    suspend fun clearCoachCache(profileId: String? = null)
}

interface CoachProfileRepository {
    fun observeProfiles(): Flow<List<CoachProfileEntity>>
    suspend fun getProfile(id: String): CoachProfileEntity?
    suspend fun saveProfile(profile: CoachProfileEntity) // инкрементирует promptRevision при изменении промпта
    suspend fun deleteCustomProfile(id: String): Boolean
}

interface SkinStorageRepository {
    fun observeSkins(): Flow<List<SkinEntity>>
    fun observeActiveSkin(): Flow<SkinEntity?>
    suspend fun upsertSkin(skin: SkinEntity)
    suspend fun setActiveSkin(skinId: String) // атомарная транзакция
    suspend fun deleteUserSkin(skinId: String): Boolean // с откатом на builtin_dark_classic при удалении активного
}

interface JournalStatsRepository {
    suspend fun getGameSummaryReport(gameId: Long): GameSummaryReport?
    suspend fun getEvalGraphPoints(gameId: Long): List<EvalGraphPoint>

    fun observeProgressStats(
        fromDate: String,
        toDate: String,
        period: StatsBucketPeriod,
        source: GameSource? = null,
        playerColor: PlayerColor? = null,
        minOpeningGames: Int = 3
    ): Flow<JournalProgressStats>

    suspend fun recomputeDailyBucket(key: BucketKey)
    suspend fun recomputeAllDailyStats()
    suspend fun getStorageDiagnostics(): StorageDiagnostics
    suspend fun compactDatabase()
}

data class PgnExportOptions(
    val includeAnalysisComments: Boolean = true,
    val includeEvalTags: Boolean = true,
    val includeClockTags: Boolean = true,
    val includeEmtTags: Boolean = false,
    val includeNags: Boolean = true,
    val includeVariations: Boolean = true,
    val includeBestLinePv: Boolean = false,
    val includeUserNotes: Boolean = true,
    val includePrivateMetadata: Boolean = false,
    val lineWrapColumn: Int = 80
)

data class PgnImportError(
    val gameIndex: Int,
    val lineNumber: Int,
    val reasonCode: String,
    val message: String,
    val titlePreview: String
)

data class PgnImportProgress(
    val bytesRead: Long,
    val totalBytes: Long?,
    val gamesParsed: Int,
    val gamesImported: Int,
    val gamesSkippedDuplicate: Int,
    val gamesFailed: Int,
    val currentTitle: String?,
    val isFinished: Boolean,
    val errors: List<PgnImportError> = emptyList()
)

sealed interface FenImportResult {
    data class Valid(val normalizedFen: String, val sideToMove: PlayerColor) : FenImportResult
    data class Invalid(val reason: String) : FenImportResult
}

interface PgnIoRepository {
    fun importPgnStream(
        inputStream: InputStream,
        totalBytes: Long? = null,
        duplicatePolicy: DuplicatePolicy = DuplicatePolicy.SKIP,
        defaultPlayerColor: PlayerColor = PlayerColor.BOTH,
        batchSize: Int = 25
    ): Flow<PgnImportProgress>

    fun importPgnText(
        pgnText: String,
        duplicatePolicy: DuplicatePolicy = DuplicatePolicy.SKIP,
        defaultPlayerColor: PlayerColor = PlayerColor.BOTH
    ): Flow<PgnImportProgress>

    suspend fun exportGameToPgn(gameId: Long, options: PgnExportOptions = PgnExportOptions()): String
    suspend fun exportGamesToStream(
        gameIds: List<Long>,
        outputStream: OutputStream,
        options: PgnExportOptions = PgnExportOptions()
    ): Int

    fun validateAndNormalizeFen(rawFen: String): FenImportResult
}
```

---

## 8. Матрица интеграции с соседними агентами

| Агент / модуль | Точка стыковки с `:core:data` | Требуемое согласование (Quality Gate 1) |
|---|---|---|
| Агент 4 (`:core:analytics`) | `MoveClassification`, формула Win%, WDL, `seeValue`, `isSacrifice`, `motifsJson`, `Est. Elo`, точность по фазам | Сверить hex-коды 10 категорий, список кодов `motifsJson`, политику `BOOK` в `moveAccuracy` |
| Агент 5 (`:core:chess`, `:core:analysis`) | Валидация ходов/FEN, расчёт `zobristHash`, чтение/запись `position_eval_cache`, сохранение `GameReview` | Сверить формат `normalizedFen` (4 поля vs 6 полей) и порог пропуска кэша по `halfmoveClock >= 80` |
| Агент 6 (`:feature:review`, `:feature:journal`) | `EvalGraphPoint`, палитра маркеров, `GameListItemTuple`, `PagingData` | Сверить Zero-Jump поведение tooltip на Eval Graph и цветовую тему заливок |
| Агент 7 (`:core:skins`) | `SkinEntity`, `SkinStorageRepository`, атомарное переключение `isActive` | Сверить поля манифеста `schemaVersion` и ID встроенного fallback-скина (`builtin_dark_classic`) |
| Агент 8 (`:core:ai`) | `CoachProfileEntity`, `CoachCacheEntity`, `promptRevision`, `cacheKey` | Сверить состав `groundingDigest`, `promptVersion` и значения `toneMood` |
| Агент 10 (`:app`, CI/CD) | KSP `room.schemaLocation`, запрет деструктивной миграции, `FileProvider` XML | Добавить `core/data/schemas/**` в git и шаг миграционных тестов в `.github/workflows/build-apk.yml` |

---

## 9. План верификации и тестирования

1. **Тесты схемы и миграций (JVM/Robolectric/AndroidX `MigrationTestHelper`):**
   - Валидация создания `CatChessDatabase` v1 и совпадения с экспортированным `1.json`.
   - Проверка частичных уникальных индексов: попытка вставить второй ход `isMainLine = 1` на тот же `(gameId, ply)` или второй скин с `isActive = 1` должна выбрасывать `SQLiteConstraintException`.
   - Проверка каскадного удаления `games -> game_moves -> move_analyses` и ветки `parentMoveId -> childMoves`.
   - Проверка отсутствия `fallbackToDestructiveMigration` в release DI-конфигурации.
2. **Тесты пагинации, фильтров и FTS4:**
   - Детерминированность keyset pagination при 200 партиях с одинаковым `startedAt`.
   - Комбинация фильтров (`outcomes + opponentEloRange + ecoPrefix + tags + isReviewed + searchQuery`).
   - Проверка `FtsQuerySanitizer` на спецсимволах (`"`, `*`, `-`, `:`, пустые строки) и кириллице (`"Сицилианская защита"`).
3. **Тесты PGN / FEN I/O:**
   - Потоковый импорт архива из 500 партий с контролем пикового потребления памяти и отмены посреди потока.
   - Повторный импорт того же архива с разными комментариями/пробелами: 100% дедупликация по `dedupHash`.
   - Round-trip тест (импорт -> экспорт со всеми опциями -> повторный импорт): идентичность главной линии, вариантов RAV, часов, оценок и пользовательских заметок.
   - Грязные PGN (обрыв EOF, нелегальный ход, `Chess960`, UTF-8 BOM, Windows-1251).
4. **Тесты аналитики и агрегатов:**
   - Проверка взвешенного среднего точности в `user_stats_daily` (несовпадение с простым средним при днях с 1 и 20 партиями).
   - Точность расчёта `maxBestStreak` (с `BOOK` посередине серии), `deltaWinPct` и Top-5 дебютов с `minGames = 3`.
   - Нормализация Eval Graph: WDL, cp-fallback, `M1`..`M20`, `TB`, монотонность и границы `[-1f, +1f]`.
5. **Стресс-бенчмарк масштабирования:**
   - Генерация синтетической БД (5 000 партий, 400 000 полуходов, 100 000 записей кэша) и замер фактических латентностей запросов против целевого бюджета раздела 1.
