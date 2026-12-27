# Спецификация загрузчика скинов, тем и аудиодвижка (`:core:skins`)

**Проект:** CatChessCoach (`ru.chezok.catchess`)
**Модуль:** `:core:skins`
**Ответственный:** Агент 7 — Skin Loader & Asset Engine
**Статус:** Фаза 1 — Архитектурная спецификация и контракты (Quality Gate 1)
**Зависимости:** `:core:chess` (опциональный маппинг фигур и типов ходов на уровне `:app`/`:feature:play`), Jetpack Compose Graphics (`ImageBitmap`), `AndroidSVG`, `kotlinx.serialization`, `kotlinx.coroutines`, Android `SoundPool`, Storage Access Framework (SAF).

---

## 0. Цели, инварианты и границы ответственности

Модуль `:core:skins` отвечает за полный жизненный цикл визуальных и звуковых ресурсов шахматной доски:

1. **Встроенный эталонный пакет (`CatChess Dark Default`)** — 100% векторные фигуры, набор тёмных и классических тем досок, короткие CC0/синтезированные звуки. Работает полностью офлайн, без сетевых запросов.
2. **Безопасный импорт сторонних скинов (`SkinLoader`)** — загрузка `.zip`-архивов и директорий через Android Storage Access Framework (SAF), поддержка манифеста `catchess-skin.json` и эвристического автоопределения структур Chess.com / Lichess / custom.
3. **Жёсткая изоляция и валидация** — защита от Zip Slip, Zip Bomb, XXE/SSRF/SVG-инъекций, поддельных расширений и чрезмерного расхода памяти при декодировании растров. Атомарная установка в приватное хранилище приложения.
4. **Плавная отрисовка 60–120 FPS (`PieceRendererCache`)** — двухуровневое LRU-кэширование GPU-готовых `ImageBitmap` с квантованием размера клетки (`pixelSizeBucket`) и фоновым предрендером. Никакого парсинга SVG в `Canvas.onDraw`.
5. **Низколатентный звук (`ChessAudioEngine`)** — `SoundPool` с `USAGE_GAME`, предзагрузкой, защитой от вызова неготовых `soundId`, арбитражем приоритета событий на одном ходе, тактильным откликом и уважением системного режима Silent/Vibrate.
6. **Zero-Jump и Hot-Swap** — переключение скинов на лету через `StateFlow<ActiveSkin>` без перезапуска партии, мерцания пустой доски или смещения геометрии на 1 px.

**Юридическая граница:** приложение CatChessCoach не включает проприетарные графические или звуковые ассеты Chess.com / Lichess в состав APK. Поддержка форматов предназначена исключительно для локального импорта пользовательских пакетов, которыми пользователь вправе распоряжаться.

### Сводка ключевых архитектурных решений (ADR)

| ID | Решение | Причина |
|----|---------|---------|
| ADR-S01 | Отказ от парсинга SVG в `onDraw`; предрендер 12 фигур в `ImageBitmap` | Удержание бюджета кадра ≤ 8.33 мс (120 FPS) и устранение GC-пауз |
| ADR-S02 | Основной SVG-движок — `AndroidSVG` (не `Coil-SVG` для доски) | Детерминированный синхронный рендер на `Dispatchers.Default`, минимальный оверхед APK |
| ADR-S03 | `staging`-директория внутри `filesDir/skins/.staging/` | Гарантирует тот же filesystem mount для атомарного `renameTo` без `EXDEV` |
| ADR-S04 | Нормализация имён файлов в canonical lowercase при установке | Устраняет case-sensitivity коллизии Linux/Android и упрощает runtime-доступ |
| ADR-S05 | `SoundPool` вместо `MediaPlayer`/`ExoPlayer` | Минимальная задержка (обычно 10–30 мс против 100+ мс), полифония до 6 потоков |
| ADR-S06 | Независимая композиция слотов (`pieceSet`, `boardTheme`, `soundPack`) | Позволяет пользователю сочетать фигуры одного пака с доской и звуками другого |

---

## 1. Стандарты именования и форматы ассетов (Chess.com / Lichess / Custom)

### 1.1. Наборы фигур (`PieceSet`)

Стандартный полный набор содержит ровно **12 фигур** (6 белых и 6 чёрных).

#### Каноническая схема именования (внутри `:core:skins` и стиль Chess.com)

| Код (`PieceCode`) | Цвет | Фигура | Каноническое имя (Chess.com) | Имя Lichess |
|-------------------|------|--------|------------------------------|-------------|
| `WP` | White | Pawn | `wp` | `wP` |
| `WN` | White | Knight | `wn` | `wN` |
| `WB` | White | Bishop | `wb` | `wB` |
| `WR` | White | Rook | `wr` | `wR` |
| `WQ` | White | Queen | `wq` | `wQ` |
| `WK` | White | King | `wk` | `wK` |
| `BP` | Black | Pawn | `bp` | `bP` |
| `BN` | Black | Knight | `bn` | `bN` |
| `BB` | Black | Bishop | `bb` | `bB` |
| `BR` | Black | Rook | `br` | `bR` |
| `BQ` | Black | Queen | `bq` | `bQ` |
| `BK` | Black | King | `bk` | `bK` |

#### Поддерживаемые форматы файлов

Приоритет при автоопределении (если в одной папке присутствуют несколько форматов для одной фигуры):

1. **`.svg`** — приоритет 1 (масштабируемый вектор без потерь на любом DPI).
2. **`.webp`** — приоритет 2 (лучшее сжатие при сохранении альфа-канала).
3. **`.png`** — приоритет 3 (универсальная совместимость с паками Chess.com).

Допускается смешанный набор только при явном указании в манифесте; при эвристическом импорте предпочтение отдаётся однородной группе из 12 файлов одного расширения. Если одно расширение даёт неполный набор, но объединённый набор по приоритету покрывает все 12 фигур, формируется предупреждение `MIXED_PIECE_FORMATS`.

#### Опасность Case-Sensitivity в ZIP на Linux/Android

Внутри ZIP-формата (и на файловой системе ext4/f2fs Android) имена файлов **регистрозависимы**. Файлы `wp.svg` и `wP.svg` могут лежать одновременно в одном архиве (например, из-за ошибки упаковки на macOS/Windows с case-insensitive FS или намеренной атаки).

**Правила безопасного маппинга:**

1. При сканировании сравнивать только `baseName` (имя без расширения и пути).
2. Строить две раздельные таблицы соответствий:
   - точное совпадение Chess.com (`wp`, `wn`, ..., `bk`);
   - точное совпадение Lichess (`wP`, `wN`, ..., `bK`);
   - регистронезависимый fallback (`lowercase`), только если точных совпадений нет.
3. **Детекция коллизий:** если после нормализации два разных файла архива отображаются на один и тот же `(PieceCode, extension)`:
   - пометить в отчёте предупреждение или ошибку `CASE_COLLISION`;
   - при наличии манифеста приоритет имеет файл, явно указанный в `pieceSet.files`;
   - без манифеста при одинаковом расширении отклонять неоднозначный архив с `SkinImportError.CaseCollision` (детерминированное поведение, исключение подмены фигуры в зависимости от порядка записей в ZIP).
4. **При установке в `filesDir/skins/{skinId}/pieces/`** все 12 файлов переименовываются в строгий канонический вид: `wp.<ext>` ... `bk.<ext>`. Runtime-загрузчик никогда не гадает регистр имён.
5. **Ограничение альтернативных схем:** помимо Chess.com (`wp..bk`) и Lichess (`wP..bK`), манифест позволяет задать произвольные относительные пути в `pieceSet.files` (например, `"WP": "img/white_pawn.svg"`). Эвристический сканер дополнительно распознаёт популярный формат с подчёркиванием/дефисом (`w_p`, `b_k`, `white_pawn`, `black_king`) с более низким рангом, чем Chess.com/Lichess.

---

### 1.2. Темы досок (`BoardTheme`)

Тема доски состоит из **обязательного набора цветовых пар** и **опциональных растровых текстур**. Цвета хранятся в формате HEX `#RRGGBB` или `#AARRGGBB` (uppercase) и парсятся в 32-битный ARGB `Int`/`Long`.

#### Обязательные поля цветовой схемы

| Ключ в manifest | Назначение | Рекомендации по альфе / контрасту |
|-----------------|------------|-----------------------------------|
| `lightSquare` | Базовый цвет светлой клетки | Непрозрачный (`FF`) |
| `darkSquare` | Базовый цвет тёмной клетки | Непрозрачный (`FF`) |
| `highlightLastMove` | Подсветка клеток последнего хода (from/to) | Полупрозрачный слой (`55`–`88`), либо переопределён парой `highlightLastMoveLight`/`Dark` |
| `highlightSelected` | Подсветка выбранной пользователем фигуры | Полупрозрачный слой (`66`–`99`), визуально отличимый от `lastMove` |
| `highlightCheck` | Подсветка клетки короля под шахом | Радиальный градиент к прозрачному; высокий контраст на тёмной и светлой клетке |
| `highlightPremove` | Подсветка предварительно заданного хода (premove) | Холодный/красно-розовый/янтарный оттенок, не конфликтует с `highlightCheck` |
| `coordinateLight` | Цвет букв/цифр координат **на светлой клетке** | Контраст WCAG ≥ 3.0:1 относительно `lightSquare` (обычно близко к `darkSquare`) |
| `coordinateDark` | Цвет букв/цифр координат **на тёмной клетке** | Контраст WCAG ≥ 3.0:1 относительно `darkSquare` (обычно близко к `lightSquare`) |

#### Опциональные дополнительные цвета (с безопасными дефолтами темы)

| Ключ в manifest | Назначение | Поведение по умолчанию |
|-----------------|------------|------------------------|
| `highlightLastMoveLight` | Точный цвет last-move на светлой клетке | Fallback на композицию `highlightLastMove` поверх `lightSquare` |
| `highlightLastMoveDark` | Точный цвет last-move на тёмной клетке | Fallback на композицию `highlightLastMove` поверх `darkSquare` |
| `moveDot` | Точка легального хода на пустой клетке | `#3D000000` (или `#4DFFFFFF` для ультра-тёмных тем) |
| `captureRing` | Кольцо легального взятия на занятой клетке | То же, что `moveDot`, толщина 8–10% стороны клетки |
| `arrowBest` | Стрелка лучшего хода / движка | `#CC4CAF50` |
| `arrowThreat` | Стрелка угрозы противника | `#CCE53935` |
| `arrowUser` | Пользовательская аннотационная стрелка | `#CCFFB300` |
| `boardBorder` | Тонкая рамка доски (0–2 dp) | Затемнённая версия `darkSquare` |

#### Опциональные растровые текстуры

| Режим (`BoardTextureMode`) | Файлы | Применение |
|----------------------------|-------|------------|
| `NONE` | Отсутствуют | Процедурная отрисовка 64 прямоугольников `lightSquare`/`darkSquare` |
| `FULL_BOARD` | `board.webp` или `board.png` | Одна квадратная текстура `8×8`, масштабируется ровно в `boardBounds` (`FilterQuality.High`). Координаты рисуются поверх векторно |
| `TILE_PAIR` | `light.webp`/`light.png` **и** `dark.webp`/`dark.png` | Две текстуры отдельных клеток, чередуются по `(file + rank) % 2`. При отсутствии одной из пары — откат к `NONE` с предупреждением `INCOMPLETE_BOARD_TEXTURE` |

**Правило fallback:** даже при наличии `FULL_BOARD` или `TILE_PAIR` цветовые поля `lightSquare`, `darkSquare`, `coordinateLight`, `coordinateDark` и подсветки остаются обязательными (либо вычисляются/подставляются из базовой темы при автоопределении). Если растровый файл не прошёл валидацию или не загрузился при OOM, движок мгновенно падает на `NONE` без сбоя отрисовки доски.

---

### 1.3. Звуковые пакеты (`SoundPack`)

#### Полный список событий (`SoundEvent`)

| Канонический ключ (`fileKey`) | Назначение | Приоритет арбитража (выше = важнее) | Целевая длительность |
|-------------------------------|------------|--------------------------------------|----------------------|
| `game-end` | Завершение партии (мат, пат, ничья, сдача, флаг) | 100 | 300–800 мс |
| `game-start` | Старт новой партии | 95 | 250–650 мс |
| `illegal` | Попытка недопустимого хода | 90 | 60–150 мс |
| `move-check` | Ход с объявлением шаха | 80 | 80–220 мс |
| `promote` | Превращение пешки (без шаха) | 70 | 100–250 мс |
| `castle` | Рокировка (без шаха) | 60 | 120–280 мс |
| `capture` | Взятие фигуры (без шаха и превращения) | 50 | 60–180 мс |
| `move-opponent` | Обычный ход соперника / бота | 40 | 45–150 мс |
| `move-self` | Обычный ход игрока | 40 | 45–150 мс |
| `premove` | Постановка хода в очередь premove | 30 | 35–100 мс |
| `tenseconds` | Предупреждение о малом времени (≤ 10 с) | 20 | 80–220 мс |

#### Поддерживаемые аудиоформаты и приоритет

1. **`.ogg` (Ogg Vorbis / Opus in Ogg)** — приоритет 1. Оптимальный баланс размера и скорости декодирования Android `SoundPool`. Предпочтительно Vorbis 44.1/48 kHz mono для максимальной совместимости со старыми HAL.
2. **`.wav` (uncompressed PCM 16-bit)** — приоритет 2. Минимальная задержка декодирования (прямой буфер в память), но крупнее на диске.
3. **`.webm` (Opus/Vorbis)** — приоритет 3. Поддерживается на современных версиях Android; проверяется пробным декодированием.
4. **`.mp3` (MPEG-1 Layer III)** — приоритет 4. Имеет encoder padding (до 20–50 мс тишины в начале файла), поэтому не рекомендуется для перкуссионных ходов, но поддерживается для совместимости со сторонними паками.

#### Альтернативные имена (эвристический маппинг Chess.com / Lichess / Custom)

Сравнение выполняется после приведения `baseName` к lowercase и удаления разделителей `_`/`-`/пробелов (приоритет всегда у точного канонического ключа):

| Событие | Алиасы при эвристическом сканировании |
|---------|---------------------------------------|
| `move-self` | `move`, `moveself`, `piece_move`, `normal`, `step` |
| `move-opponent` | `moveopponent`, `opponentmove`, `opp_move`, `move_black` |
| `capture` | `take`, `takes`, `captures`, `eat`, `captured` |
| `castle` | `castling`, `castles`, `o-o`, `oo` |
| `move-check` | `check`, `movecheck`, `incheck` |
| `promote` | `promotion`, `promotes`, `queuedpromote` |
| `game-start` | `gamestart`, `start`, `newgame`, `genericnotify` (только если нет других) |
| `game-end` | `gameend`, `gameover`, `end`, `checkmate`, `victory`, `draw`, `defeat` |
| `illegal` | `error`, `invalid`, `wrong`, `buzzer`, `fail` |
| `tenseconds` | `lowtime`, `timewarn`, `tensec`, `countdown`, `clockwarn`, `10s` |
| `premove` | `pre`, `queue`, `click` |

#### Fallback-цепочки при отсутствии отдельных звуков

Если пользовательский пакет не содержит часть из 11 файлов, при сборке `SoundPack` выполняется детерминированное разрешение (с фиксацией в `fallbackMap` для дедупликации `soundId` в `SoundPool`):

```text
move-opponent  -> move-self -> (silence)
castle         -> move-self -> (silence)
promote        -> capture   -> move-self -> (silence)
move-check     -> capture   -> move-self -> (silence)
capture        -> move-self -> (silence)
premove        -> move-self -> (silence)
move-self      -> move-opponent -> (silence)
illegal        -> (silence + haptic warning)
tenseconds     -> (silence)
game-start     -> (silence)
game-end       -> (silence)
```

Примечание: для `promote` и `move-check` при явном отсутствии собственного файла используется `capture` (если оно есть в паке) либо `move-self`; если в паке есть только `move-self`, то все ходовые события используют один и тот же предзагруженный `soundId`, не расходуя лишнюю память `SoundPool`.

---

## 2. Встроенный эталонный пакет («CatChess Dark Default»)

### 2.1. Структура встроенных ресурсов в модуле `:core:skins`

```text
core/skins/src/main/
├── assets/
│   └── skins/
│       └── default/
│           ├── catchess-skin.json
│           ├── pieces/
│           │   ├── wp.svg
│           │   ├── wn.svg
│           │   ├── wb.svg
│           │   ├── wr.svg
│           │   ├── wq.svg
│           │   ├── wk.svg
│           │   ├── bp.svg
│           │   ├── bn.svg
│           │   ├── bb.svg
│           │   ├── br.svg
│           │   ├── bq.svg
│           │   └── bk.svg
│           ├── themes/
│           │   ├── walnut_dark.json
│           │   ├── chess_slate.json
│           │   ├── forest_classic.json
│           │   ├── midnight_steel.json
│           │   └── obsidian_graphite.json
│           └── sounds/
│               ├── move-self.ogg
│               ├── move-opponent.ogg
│               ├── capture.ogg
│               ├── castle.ogg
│               ├── move-check.ogg
│               ├── promote.ogg
│               ├── game-start.ogg
│               ├── game-end.ogg
│               ├── illegal.ogg
│               ├── tenseconds.ogg
│               └── premove.ogg
└── res/
    └── values/
        └── strings.xml
```

Хранение в `assets/skins/default/` позволяет единообразно открывать файлы через `AssetManager.open()` для `AndroidSVG` и `AssetManager.openFd()` для `SoundPool.load(afd, priority)` (для несжатых `.ogg`/`.wav` обязательно отключить сжатие в `build.gradle.kts` через `androidResources { noCompress += listOf("ogg", "wav", "webm") }`, иначе `openFd()` выбросит `FileNotFoundException`).

### 2.2. Встроенные векторные фигуры (Clean Staunton / Neo)

Требования к 12 эталонным SVG-файлам:

- **Холст:** единый `viewBox="0 0 150 150"` без фиксированных `width`/`height` в пикселях (только `viewBox` и опционально `width="100%" height="100%"`).
- **Safe margin:** 7% со всех сторон (фигура занимает внутреннюю область `10.5..139.5`), чтобы фигуры не касались границ клетки и не обрезались при повороте доски или антиалиасинге.
- **Визуальная масса:** единая толщина базовой линии и скруглённые концы (`stroke-linecap="round"`, `stroke-linejoin="round"`). Внешняя обводка белых фигур (`#1F242B`, 3.5–4.5 ед.) гарантирует читаемость на светлых клетках; внутренний акцент/блик чёрных фигур (`#C8CFD8` / `#9EA8B4`, тонкие линии 2–3 ед.) гарантирует читаемость на тёмных клетках (`Walnut Dark`, `Midnight Steel`, `Obsidian Graphite`).
- **Оптимизация SVG:**
  - только примитивы `<path>`, `<circle>`, `<ellipse>`, `<rect>`, `<g>`;
  - запрет `<filter>`, `<feGaussianBlur>`, сложных `<mask>`, `<pattern>`, `<text>`, встроенных растров и внешних ссылок;
  - макс. размер одного встроенного SVG ≤ 8 KB, число path-команд подобрано для мгновенного парсинга за < 1 мс на среднем ARM64-ядре.
- **Лицензия:** оригинальная геометрия CatChessCoach (либо проверенный CC0/MIT-совместимый набор с фиксацией в `licenseNote` и `THIRD_PARTY_NOTICES.md`).

### 2.3. Встроенные темы досок (5 эталонных палитр)

Каждая тема откалибрована под строгий тёмный интерфейс CatChessCoach: спокойная насыщенность без кислотных градиентов и читаемые координаты.

| ID | Название | `lightSquare` | `darkSquare` | `highlightLastMove` | `highlightSelected` | `highlightCheck` | `highlightPremove` | `coordinateLight` | `coordinateDark` | `boardBorder` |
|----|----------|---------------|--------------|---------------------|---------------------|------------------|--------------------|-------------------|------------------|---------------|
| `walnut-dark` | Walnut Dark (по умолчанию) | `#C8B39A` | `#6E5442` | `#7A9E7D38` | `#80D9A441` | `#CCE04B4B` | `#804B83C3` | `#6E5442` | `#C8B39A` | `#3A2C22` |
| `chess-slate` | Chess Slate | `#B8C0CC` | `#4E5A6B` | `#7A7DA6C8` | `#804E9A8E` | `#CCE25050` | `#80A66CC9` | `#4E5A6B` | `#B8C0CC` | `#262D38` |
| `forest-classic` | Forest Classic | `#D8D6C3` | `#5F7A52` | `#80C7B94B` | `#80E0A838` | `#CCE04B4B` | `#804E7CC4` | `#5F7A52` | `#D8D6C3` | `#2D3A27` |
| `midnight-steel` | Midnight Steel | `#8F9BAB` | `#313A47` | `#805482B3` | `#80C89B3C` | `#CCE54D4D` | `#809E62BA` | `#313A47` | `#8F9BAB` | `#171C24` |
| `obsidian-graphite` | Obsidian Graphite | `#7D828A` | `#2E3238` | `#805A8A78` | `#80B58E44` | `#CCD94A4A` | `#805E78B8` | `#2E3238` | `#7D828A` | `#141619` |

Примечание к `highlightCheck`: на экране доски рисуется радиальным градиентом от `highlightCheck` в центре клетки (`0.0..0.35`) к `0x00` на углах (`0.85..1.0`).

Базовые дополнительные цвета для всех 5 тёмных тем:
- `arrowBest`: `#CC6FA85B`
- `arrowThreat`: `#CCD9534F`
- `arrowUser`: `#CCE0A83B`
- `moveDot` / `captureRing`: `#4D111418` на светлых клетках и `#4DF0F4F8` на тёмных (либо единый полупрозрачный `#4D0E1115`).

### 2.4. Встроенный звуковой пакет (`CatChess Wood Minimal`)

Принципы дизайна и мастеринга:

- **Стиль:** сдержанный акустический звук деревянных фигур / короткий клик, без резких высоких частот (low-pass выше 7–9 kHz для ходов), не утомляет при сессиях на 30+ минут.
- **Происхождение:** процедурный синтез (короткий фильтрованный импульс + резонанс корпуса дерева 180–520 Hz + лёгкий шум трения) либо верифицированные CC0-семплы без атрибуционных ограничений.
- **Технические параметры файлов:**
  - формат: **Ogg Vorbis**, quality `q=4` (~96–112 kbps), mono;
  - частота дискретизации: `44100 Hz` (или `48000 Hz` — единообразно для всех 11 файлов, чтобы избежать лишнего ресемплинга в аудиомикшере Android);
  - нормализация: Peak `-3.0 dBFS` для `capture`/`move-check`/`game-end`, `-5.0 dBFS` для `move-self`/`move-opponent`, `-6.0 dBFS` для `premove`;
  - огибающая: обязательный fade-in `1–2 мс`, fade-out `5–15 мс`, удаление DC offset, обрезка ведущей тишины до `< 2 мс` (чтобы удар совпадал с визуальным приземлением фигуры);
  - общий бюджет размера встроенного аудиопака: ≤ 180 KB.

---

## 3. Спецификация `SkinLoader` (импорт из `.zip` или папки через Android SAF)

### 3.1. Структура хранилища приложения

```text
filesDir/
└── skins/
    ├── .staging/                  # Временная директория для атомарной распаковки (тот же mount!)
    │   └── <uuid>/
    ├── .trash/                    # Временный бэкап при замене/удалении с rollback
    │   └── <uuid>/
    ├── active_skin.json           # Выбранные слоты (pieceSetId, boardThemeId, soundPackId)
    └── <skinId>/                  # Установленный пользовательский скин
        ├── catchess-skin.json     # Исходный манифест (если был в паке)
        ├── manifest.resolved.json # Нормализованный паспорт скина, сгенерированный SkinLoader
        ├── pieces/                # Канонические wp..bk.<ext>
        ├── board/                 # Опциональные board.<ext> или light.<ext> + dark.<ext>
        └── sounds/                # Канонические move-self.<ext> ... premove.<ext>

cacheDir/
└── piece_raster_cache/            # Опциональный L3-кэш (только если включён в будущем)
```

Ограничение на `skinId`: строгий шаблон `^[a-z0-9][a-z0-9_-]{1,62}[a-z0-9]$`. Значение `default` и префиксы `builtin-` зарезервированы и не могут быть перезаписаны пользовательским импортом.

### 3.2. JSON-схема манифеста `catchess-skin.json` (JSON Schema Draft 2020-12)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "$id": "https://catchess.chezok.ru/schemas/catchess-skin.v1.json",
  "title": "CatChessCoach Skin Manifest",
  "type": "object",
  "required": ["schemaVersion", "id", "name", "author", "licenseNote"],
  "additionalProperties": false,
  "properties": {
    "schemaVersion": {
      "type": "integer",
      "const": 1
    },
    "id": {
      "type": "string",
      "pattern": "^[a-z0-9][a-z0-9_-]{1,62}[a-z0-9]$",
      "not": {
        "anyOf": [
          { "const": "default" },
          { "pattern": "^builtin-" }
        ]
      }
    },
    "name": {
      "type": "string",
      "minLength": 1,
      "maxLength": 64
    },
    "author": {
      "type": "string",
      "minLength": 1,
      "maxLength": 64
    },
    "description": {
      "type": "string",
      "maxLength": 240
    },
    "version": {
      "type": "string",
      "pattern": "^[0-9]+\\.[0-9]+\\.[0-9]+$",
      "default": "1.0.0"
    },
    "licenseNote": {
      "type": "string",
      "minLength": 1,
      "maxLength": 300
    },
    "pieceSet": {
      "type": "object",
      "additionalProperties": false,
      "required": ["format"],
      "properties": {
        "format": {
          "type": "string",
          "enum": ["svg", "png", "webp", "mixed"]
        },
        "naming": {
          "type": "string",
          "enum": ["chesscom", "lichess", "custom"],
          "default": "chesscom"
        },
        "directory": {
          "type": "string",
          "minLength": 1,
          "maxLength": 128,
          "default": "pieces"
        },
        "safeMarginRatio": {
          "type": "number",
          "minimum": 0.0,
          "maximum": 0.2,
          "default": 0.0
        },
        "files": {
          "type": "object",
          "additionalProperties": false,
          "required": ["wp", "wn", "wb", "wr", "wq", "wk", "bp", "bn", "bb", "br", "bq", "bk"],
          "properties": {
            "wp": { "type": "string", "minLength": 1 },
            "wn": { "type": "string", "minLength": 1 },
            "wb": { "type": "string", "minLength": 1 },
            "wr": { "type": "string", "minLength": 1 },
            "wq": { "type": "string", "minLength": 1 },
            "wk": { "type": "string", "minLength": 1 },
            "bp": { "type": "string", "minLength": 1 },
            "bn": { "type": "string", "minLength": 1 },
            "bb": { "type": "string", "minLength": 1 },
            "br": { "type": "string", "minLength": 1 },
            "bq": { "type": "string", "minLength": 1 },
            "bk": { "type": "string", "minLength": 1 }
          }
        }
      }
    },
    "boardTheme": {
      "type": "object",
      "additionalProperties": false,
      "required": [
        "lightSquare",
        "darkSquare",
        "highlightLastMove",
        "highlightSelected",
        "highlightCheck",
        "highlightPremove",
        "coordinateLight",
        "coordinateDark"
      ],
      "properties": {
        "name": { "type": "string", "maxLength": 48 },
        "lightSquare": { "$ref": "#/$defs/hexColor" },
        "darkSquare": { "$ref": "#/$defs/hexColor" },
        "highlightLastMove": { "$ref": "#/$defs/hexColor" },
        "highlightLastMoveLight": { "$ref": "#/$defs/hexColor" },
        "highlightLastMoveDark": { "$ref": "#/$defs/hexColor" },
        "highlightSelected": { "$ref": "#/$defs/hexColor" },
        "highlightCheck": { "$ref": "#/$defs/hexColor" },
        "highlightPremove": { "$ref": "#/$defs/hexColor" },
        "coordinateLight": { "$ref": "#/$defs/hexColor" },
        "coordinateDark": { "$ref": "#/$defs/hexColor" },
        "moveDot": { "$ref": "#/$defs/hexColor" },
        "captureRing": { "$ref": "#/$defs/hexColor" },
        "arrowBest": { "$ref": "#/$defs/hexColor" },
        "arrowThreat": { "$ref": "#/$defs/hexColor" },
        "arrowUser": { "$ref": "#/$defs/hexColor" },
        "boardBorder": { "$ref": "#/$defs/hexColor" },
        "textures": {
          "type": "object",
          "additionalProperties": false,
          "properties": {
            "mode": {
              "type": "string",
              "enum": ["none", "full_board", "tile_pair"],
              "default": "none"
            },
            "board": { "type": "string", "minLength": 1 },
            "light": { "type": "string", "minLength": 1 },
            "dark": { "type": "string", "minLength": 1 }
          }
        }
      }
    },
    "soundPack": {
      "type": "object",
      "additionalProperties": false,
      "properties": {
        "directory": {
          "type": "string",
          "minLength": 1,
          "maxLength": 128,
          "default": "sounds"
        },
        "volumeGain": {
          "type": "number",
          "minimum": 0.25,
          "maximum": 2.0,
          "default": 1.0
        },
        "files": {
          "type": "object",
          "additionalProperties": false,
          "properties": {
            "move-self": { "type": "string", "minLength": 1 },
            "move-opponent": { "type": "string", "minLength": 1 },
            "capture": { "type": "string", "minLength": 1 },
            "castle": { "type": "string", "minLength": 1 },
            "move-check": { "type": "string", "minLength": 1 },
            "promote": { "type": "string", "minLength": 1 },
            "game-start": { "type": "string", "minLength": 1 },
            "game-end": { "type": "string", "minLength": 1 },
            "illegal": { "type": "string", "minLength": 1 },
            "tenseconds": { "type": "string", "minLength": 1 },
            "premove": { "type": "string", "minLength": 1 }
          }
        }
      }
    }
  },
  "$defs": {
    "hexColor": {
      "type": "string",
      "pattern": "^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$"
    }
  }
}
```

Правило полноты: в манифесте должен присутствовать **хотя бы один** из блоков `pieceSet`, `boardTheme`, `soundPack` (поддержка частичных паков). Все относительные пути в манифесте проходят ту же нормализацию и anti-traversal проверку, что и пути ZIP.

#### Пример `catchess-skin.json`

```json
{
  "schemaVersion": 1,
  "id": "custom-walnut-neo",
  "name": "Walnut Neo Personal",
  "author": "Local User",
  "version": "1.0.0",
  "licenseNote": "Личный локальный набор. Используется на ответственность пользователя.",
  "pieceSet": {
    "format": "svg",
    "naming": "chesscom",
    "directory": "pieces",
    "safeMarginRatio": 0.04
  },
  "boardTheme": {
    "name": "Walnut Dark",
    "lightSquare": "#C8B39A",
    "darkSquare": "#6E5442",
    "highlightLastMove": "#7A9E7D38",
    "highlightSelected": "#80D9A441",
    "highlightCheck": "#CCE04B4B",
    "highlightPremove": "#804B83C3",
    "coordinateLight": "#6E5442",
    "coordinateDark": "#C8B39A",
    "textures": {
      "mode": "tile_pair",
      "light": "board/light.webp",
      "dark": "board/dark.webp"
    }
  },
  "soundPack": {
    "directory": "sounds",
    "volumeGain": 1.0,
    "files": {
      "move-self": "move-self.ogg",
      "capture": "capture.ogg",
      "move-check": "move-check.ogg",
      "castle": "castle.ogg",
      "promote": "promote.ogg",
      "game-start": "game-start.ogg",
      "game-end": "game-end.ogg"
    }
  }
}
```

### 3.3. Алгоритм автоопределения структуры без манифеста (Heuristic Scanner)

Используется, когда в распакованном `staging`-каталоге отсутствует `catchess-skin.json`:

1. **Очистка системного мусора:** игнорируются записи `__MACOSX/**`, `.DS_Store`, `Thumbs.db`, `desktop.ini`, скрытые служебные директории Git (`.git/**`) и файлы нулевого размера.
2. **Разворачивание одиночной корневой обёртки (root stripping):**
   Если на верхнем уровне остаётся ровно одна директория и ни одного значимого файла (типичный экспорт с GitHub или macOS `Archive.app`), она считается виртуальным корнем `root`. Процедура повторяется не более 3 раз (защита от бессмысленной глубокой вложенности).
3. **Поиск набора фигур (`scanPieceSet`):**
   - Проход по всем директориям (включая `root`), глубина ≤ 6.
   - Для каждой директории файлы с расширениями `.svg`, `.webp`, `.png` сопоставляются с `PieceCode` (Chess.com -> Lichess -> extended aliases).
   - Вычисляется score кандидата:
     - `+100`, если покрыты все 12 `PieceCode`;
     - `+30` для `.svg`, `+20` для `.webp`, `+10` для `.png`;
     - `+25` за однородность расширения;
     - `+15` за точное имя папки `pieces`, `piece`, `set`, `neo`, `cburnett`, `merida`, `alpha`, `staunton`;
     - `-2 * depth` (предпочтение более мелкой вложенности);
     - `+20` за точное совпадение регистра Chess.com или Lichess (без fallback lowercase).
   - При наличии двух файлов в одной директории, претендующих на один `(PieceCode, extension)` -> фиксируется `CASE_COLLISION`.
   - Выбирается кандидат с максимальным score, покрывающий ровно 12 фигур. (Неполный набор `< 12` отклоняется для слота `pieceSet` с предупреждением `INCOMPLETE_PIECE_SET`, но не блокирует импорт доски/звуков, если они есть.)
4. **Поиск текстур доски (`scanBoardTextures`):**
   - Поиск в `root`, `board/`, `boards/`, `theme/`, `textures/` (глубина ≤ 3).
   - Приоритет 1: `board.webp` или `board.png` (`FULL_BOARD`).
   - Приоритет 2: пара `light.webp`/`light.png` + `dark.webp`/`dark.png` (`TILE_PAIR`).
   - Дополнительно, если найдены текстуры, но нет `boardTheme` цветов: опционально вычисляются средние цвета светлого/тёмного угла (для `TILE_PAIR` — средний цвет каждой текстуры; для `FULL_BOARD` — средние цвета ячеек `(0,7)` и `(0,0)`), а цвета координат выбираются с гарантированным контрастом.
5. **Поиск звукового пакета (`scanSoundPack`):**
   - Приоритет поиска: директории `sounds/`, `sound/`, `sfx/`, `audio/`, `standard/`, далее `root` и остальные папки (глубина ≤ 4).
   - Сопоставление файлов `.ogg`, `.wav`, `.webm`, `.mp3` с 11 `SoundEvent` по таблице из раздела 1.3.
   - При совпадении нескольких форматов для одного события выбирается лучший по приоритету `.ogg` -> `.wav` -> `.webm` -> `.mp3`.
   - Вычисляется fallback-карта для отсутствующих событий.
6. **Проверка результата:**
   - Если не найден ни полный `pieceSet` (12 фигур), ни валидная текстура доски, ни хотя бы один звуковой файл — возвращается `SkinImportError.IncompleteAssetSet`.
   - Иначе формируется `skinId` из нормализованного имени архива/папки (или короткого UUID-суффикса при коллизии), выставляется `origin = SkinOrigin.IMPORTED_HEURISTIC`, `licenseNote = "Источник не указан. Импортировано локально пользователем."` и собирается список предупреждений `SkinValidationWarning`.

### 3.4. Интеграция с Android SAF (ZIP и директория)

- **Импорт `.zip`:** `ActivityResultContracts.OpenDocument()` с MIME-типами `arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")` (многие файловые менеджеры Android отдают ZIP как `octet-stream`, поэтому дополнительно проверяются magic bytes `PK\x03\x04` или `PK\x05\x06`).
- **Импорт папки:** `ActivityResultContracts.OpenDocumentTree()`. Обход выполняется через `ContentResolver.query` с `DocumentsContract.buildChildDocumentsUriUsingTree(...)` и проекцией `(COLUMN_DOCUMENT_ID, COLUMN_DISPLAY_NAME, COLUMN_MIME_TYPE, COLUMN_SIZE)` — это в 5–10 раз быстрее, чем `DocumentFile.listFiles()`, которое создаёт отдельный IPC-запрос на каждый атрибут файла.
- **Копирование и отказ от persistent URI:** все валидные файлы копируются в приватное хранилище `filesDir/skins/{skinId}/`; приложение **не запрашивает** `takePersistableUriPermission`, поэтому скин продолжит работать даже после удаления исходного архива пользователем.

### 3.5. Жёсткая безопасность и валидация

#### Лимиты ресурсов (Anti-Zip-Bomb & DoS)

| Параметр | Значение лимита | Примечание |
|----------|-----------------|------------|
| Макс. размер входного `.zip` (SAF) | `30 MB` (`31_457_280` байт) | Проверяется до распаковки по `OpenableColumns.SIZE` и дополнительно по счётчику чтения |
| Макс. число записей в архиве / папке | `256` | Включая каталоги и игнорируемые файлы (защита от миллиона пустых записей) |
| Макс. глубина вложенности путей | `6` | Относительно корня архива/папки |
| Макс. распакованный размер всего скина | `50 MB` (`52_428_800` байт) | Суммируется по **фактически прочитанным байтам**, а не `entry.size` |
| Макс. размер одного файла (общий) | `10 MB` (`10_485_760` байт) | Для текстур `board.*` |
| Макс. размер одного `.svg` | `2 MB` (`2_097_152` байт) | Обычный вектор фигуры: 2–40 KB |
| Макс. размер одного аудиофайла | `2 MB` (`2_097_152` байт) | Суммарно на аудиопак: `10 MB` |
| Макс. степень сжатия (Zip Bomb ratio) | `100 : 1` | Проверяется для файлов с распакованным размером `> 256 KB` и для всего архива при `totalUncompressed > 1 MB` |
| Макс. длительность импорта | `30 s` | `withTimeout(30_000)` + проверка `currentCoroutineContext().ensureActive()` в цикле копирования |

#### Защита от Zip Slip и symlink-атак

Последовательность проверок для каждой записи `rawName` из `ZipInputStream`:

1. Проверка на `null`-байты (`'\u0000' in rawName`) и управляющие символы (`code < 0x20`).
2. Замена `\` на `/`, запрет ведущих `/`, префиксов дисков Windows (`^[A-Za-z]:`).
3. Разбиение по `/` и проверка, что ни один сегмент не равен `..` и глубина `<= 6`.
4. Построение целевого файла `val dest = File(stagingDir, normalizedRelativePath)`.
5. **Обязательная каноническая проверка:**
   ```kotlin
   val canonicalStaging = stagingDir.canonicalPath.let {
       if (it.endsWith(File.separator)) it else it + File.separator
   }
   val canonicalDest = dest.canonicalPath
   if (!canonicalDest.startsWith(canonicalStaging)) {
       throw SecurityValidationException(SkinImportError.ZipSlipDetected(rawName))
   }
   ```
6. Проверка, что путь не содержит символических ссылок (`Files.isSymbolicLink(dest.toPath())` для всех созданных промежуточных узлов на API 26+). При использовании `ZipFile` (из временного файла) дополнительно отбрасываются записи с POSIX-флагом symlink (`(externalAttr ushr 16) and 0xF000 == 0xA000`).
7. При чтении `ZipInputStream` используется строго ограниченный обёрнутый счётчик `readBytesWithQuota`, который немедленно прерывает чтение при превышении лимита файла, общего лимита `50 MB` или коэффициента сжатия `100:1` — **не доверяя** полям `ZipEntry.size` и `ZipEntry.compressedSize`.

```text
Запись ZIP
  -> валидация имени (нет \0, \, .., abs path, depth <= 6)
  -> проверка canonicalPath.startsWith(stagingCanonical + "/")
  -> потоковая запись через QuotaOutputStream (file<=10MB, total<=50MB, ratio<=100:1)
  -> проверка отсутствия symlink
  -> пометка к дальнейшей проверке по типу (JSON / SVG / Raster / Audio)
```

#### Валидация SVG (защита от XXE, SSRF, XSS и Billion Laughs)

Любой `.svg` файл до попадания в `filesDir/skins/{skinId}/pieces/` проходит строгий проход потоковым парсером (`SAXParserFactory` или `XmlPullParser`):

1. **Запрет XXE и DTD (приоритетно на уровне парсера):**
   - `http://apache.org/xml/features/disallow-doctype-decl = true`
   - `http://xml.org/sax/features/external-general-entities = false`
   - `http://xml.org/sax/features/external-parameter-entities = false`
   - `http://apache.org/xml/features/nonvalidating/load-external-dtd = false`
   - `XMLConstants.FEATURE_SECURE_PROCESSING = true`
   - Для `XmlPullParser` дополнительно проверять отсутствие `<!DOCTYPE` / `<!ENTITY` до парсинга (в том числе в UTF-16/UTF-8 BOM), либо использовать SAX-реализацию со строгим `ErrorHandler`.
2. **Ограничение сложности XML:**
   - макс. глубина вложенности тегов: `32`;
   - макс. число XML-элементов: `5000`;
   - макс. число атрибутов на одном элементе: `64`;
   - макс. длина значения одного атрибута (напр. `d` в `<path>`): `128 KB`;
   - обязательный корневой элемент `<svg>` (с пространством имён SVG или без него).
3. **Запрещённые элементы (deny-list, регистронезависимо, без учёта XML-префикса):**
   - `script`, `foreignobject`, `iframe`, `object`, `embed`, `applet`, `image`, `feimage`, `audio`, `video`, `canvas`, `handler`, `animate`, `animatetransform`, `animatemotion`, `set`.
4. **Запрещённые атрибуты и URI (защита от SSRF и инъекций):**
   - Любые атрибуты, начинающиеся на `on` (`onclick`, `onload`, `onerror`, `onmouseover`, ...).
   - Для `href`, `xlink:href`, `src`, `action`, `formaction`: разрешены **только** локальные фрагменты вида `#valid_id` (regex `^#[A-Za-z_][A-Za-z0-9_.:-]*$`). Все `http://`, `https://`, `ftp://`, `file://`, `content://`, `android.resource://`, `javascript:`, `data:` и протокол-относительные `//` **отклоняются** с `SkinImportError.UnsafeSvg`.
   - Для всех значений `style` и содержимого `<style>`:
     - запрет `@import`, `expression(`, `javascript:`, `data:`;
     - любое вхождение `url(...)` обязано иметь локальную ссылку `url(#...)`.
5. **Очистка / контрольный рендер:**
   - После прохождения XML-валидатора выполняется пробный разбор через `SVG.getFromInputStream(...)` (`AndroidSVG`) и проверка наличия ненулевого `viewBox` либо `documentWidth`/`documentHeight`.
   - Отрисовка тестовой иконки `64×64` на временном `Canvas` ловит скрытые сбои парсера до активации скина.

#### Валидация растровых изображений (`.png`, `.webp`)

1. **Проверка сигнатуры файла (magic bytes):**
   - PNG: первые 8 байт == `89 50 4E 47 0D 0A 1A 0A`.
   - WebP: байты `0..3` == `RIFF` и байты `8..11` == `WEBP`.
   - Расхождение magic bytes с расширением -> `SkinImportError.InvalidImage`.
2. **Проверка размеров без выделения памяти пикселей:**
   ```kotlin
   val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
   BitmapFactory.decodeFile(file.absolutePath, bounds)
   ```
3. **Жёсткие ограничения геометрии:**
   - для **фигур**: `16 <= width <= 2048` и `16 <= height <= 2048`, соотношение сторон `max(w/h, h/w) <= 2.5`;
   - для **`board.*` (`FULL_BOARD`)**: `128 <= width <= 4096` и `128 <= height <= 4096`, соотношение сторон `<= 1.2`;
   - для **`light.*` / `dark.*` (`TILE_PAIR`)**: `16 <= width <= 1024` и `16 <= height <= 1024`, соотношение сторон `<= 1.5`;
   - проверка `bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outMimeType in setOf("image/png", "image/webp")`.
4. **Проверка целостности декодирования:** контрольный вызов декодирования с вычисленным `inSampleSize` (макс. сторона ≤ 256 px) для выявления усечённых или битых потоков.

#### Валидация аудиофайлов (`.ogg`, `.wav`, `.mp3`, `.webm`)

1. **Проверка magic bytes:**
   - Ogg: `OggS` (`4F 67 67 53`).
   - WAV: `RIFF` + `WAVE` на смещении `8..11`.
   - WebM: EBML header `1A 45 DF A3`.
   - MP3: `ID3` (`49 44 33`) либо MPEG Audio frame sync `(b0 == 0xFF) && ((b1 & 0xE0) == 0xE0)`.
2. **Проверка метаданных через `MediaMetadataRetriever`:**
   - наличие аудиодорожки (`METADATA_KEY_HAS_AUDIO == "yes"`);
   - длительность: `15 мс <= duration <= 5000 мс` для игровых событий и `<= 10000 мс` для `game-start`/`game-end`;
   - обязательный `retriever.release()` в блоке `finally`.
3. **Ограничение PCM-буфера `SoundPool`:** внутренний лимит декодированного буфера Android `SoundPool` составляет порядка `1 MB` на один сэмпл (~5.8 с для 44.1 kHz 16-bit mono). Если оценка `duration * sampleRate * channels * 2` превышает `950 KB`, скин получает предупреждение `AUDIO_MAY_TRUNCATE` (или ошибку для файлов > 10 с).

### 3.6. Атомарная установка и защита от частичных сбоев

Все мутирующие операции (`importZip`, `importDirectory`, `deleteSkin`) сериализуются через `Mutex` на `Dispatchers.IO`:

1. Создать уникальный каталог `staging = filesDir/skins/.staging/<uuid>`.
2. Распаковать/скопировать файлы из SAF в `staging/raw/` со всеми квотами и anti-Zip-Slip проверками.
3. Распарсить `catchess-skin.json` или запустить Heuristic Scanner.
4. Проверить каждый файл (SVG/PNG/WebP/Audio) и сформировать чистую, нормализованную структуру в `staging/prepared/` (`pieces/wp..bk.<ext>`, `board/...`, `sounds/...`, `manifest.resolved.json`, копия `catchess-skin.json` при наличии).
5. Проверить повторно наличие всех задекларированных файлов в `staging/prepared/` и неотрицательный размер.
6. Атомарный коммит в `filesDir/skins/<skinId>`:
   - если целевая папка `<skinId>` уже существует, переименовать её в `.trash/<uuid>` (`oldDir.renameTo(backupDir)`);
   - переименовать `staging/prepared` в `filesDir/skins/<skinId>` (`prepared.renameTo(targetDir)`);
   - если `renameTo` вернул `false` -> выполнить rollback (`backupDir.renameTo(targetDir)`) и вернуть `SkinImportError.IoFailure`;
   - если успешно -> рекурсивно удалить `backupDir`.
7. В блоке `finally` всегда удалять `staging`.
8. **Самовосстановление при старте:** при инициализации `SkinLoader` в фоне удаляются любые осиротевшие каталоги в `.staging/` и `.trash/` (оставшиеся после краша или принудительного закрытия процесса).

### 3.7. UX-предупреждение об авторских правах

Перед импортом любого стороннего пакета (ZIP или папка) интерфейс `:feature:settings` отображает строгий модальный диалог **без эмодзи**:

- **Заголовок:** `Подтверждение прав на материалы`
- **Основной текст:** `Вы импортируете пользовательский пакет скина на своё устройство. Убедитесь, что у вас есть право на личное использование входящих в него изображений и звуков. CatChessCoach не распространяет и не проверяет лицензии сторонних наборов.`
- **Если в пакете найден `licenseNote`:** дополнительный блок `Указано автором пака: "<sanitizedLicenseNote>"` (длина обрезана до 300 символов, без HTML/управляющих символов).
- **Если манифест отсутствует:** дополнительная строка `Пакет не содержит файла catchess-skin.json. Будет выполнено автоопределение структуры.`
- **Действия:** `[Отмена]` / `[Подтверждаю и импортировать]`.
- В `SkinImportResult` заложено отдельное состояние или флаг подтверждения `consentConfirmed: Boolean`, чтобы подтверждение не обходилось программно. Импортированные пакеты помечаются в `SkinManager` бейджем `Локальный импорт`.

---

## 4. Высокопроизводительный `PieceRendererCache` (60–120 FPS)

### 4.1. Почему нельзя парсить и рендерить SVG в `Canvas.onDraw`

На дисплеях 120 Hz бюджет одного кадра составляет **8.33 мс** (на 60 Hz — 16.67 мс) на **всю** работу Compose: recomposition, layout, измерение текста ИИ-тренера, отрисовку 64 клеток, стрелок, анимаций и фигур.

Прямой парсинг/рендер SVG во время `onDraw` / Compose `DrawScope` приводит к критическим проблемам:

1. **CPU-парсинг XML и path-токенизация:** даже компактный SVG даёт 0.5–3 мс на одну фигуру; 32 фигуры на доске = 16–96 мс на кадр (пропуск 2–12 кадров подряд).
2. **Аллокации и GC-паузы:** парсинг создаёт тысячи временных объектов `String`, `FloatArray`, `Path`, `Matrix`, `Paint`, вызывая микрофризы при перетаскивании фигуры пальцем.
3. **Нет повторного использования GPU-текстуры:** программные `Path` перерастеризуются заново при каждом смещении перетаскиваемой фигуры.
4. **Непредсказуемость сторонних скинов:** пользовательский SVG может содержать 3000+ команд в `path` — это полностью парализует UI-поток.

**Правило:** на UI-потоке во время отрисовки доски разрешено только чтение готового `ImageBitmap` из `L1`-кэша (`O(1)` lookup) и `drawImage(...)` на аппаратном `Canvas`.

### 4.2. Двухуровневая архитектура кэширования

```text
Compose DrawScope (UI Thread, 60-120 FPS)
    │
    │ 1. O(1) sync lookup (PieceCacheKey)
    ▼
┌────────────────────────────────────────────────────────┐
│ L1: In-Memory LruCache<PieceCacheKey, ImageBitmap>     │
│ (byte-budgeted: 16..48 MB depending on device RAM)     │
└──────────────┬─────────────────────────────────────────┘
               │ miss (не должен случаться в штатной игре)
               ▼
┌────────────────────────────────────────────────────────┐
│ L2: In-Flight Coalescing & Background Pre-Renderer     │
│ ConcurrentHashMap<PieceCacheKey, Deferred<ImageBitmap>>│
│ Dispatcher: Dispatchers.Default.limitedParallelism(2)  │
│  -> AndroidSVG render / PNG-WebP downsampled decode    │
│  -> Bitmap.prepareToDraw()                             │
└──────────────┬─────────────────────────────────────────┘
               │ (опционально для будущей оптимизации)
               ▼
┌────────────────────────────────────────────────────────┐
│ L3 (опционально): Disk Raster Cache                    │
│ cacheDir/piece_raster_cache/<skinRev>/<size>/<pc>.webp │
└────────────────────────────────────────────────────────┘
```

#### Ключ кэша (`PieceCacheKey`)

```kotlin
@Immutable
data class PieceCacheKey(
    val skinId: String,
    val skinRevision: Long,
    val pieceCode: PieceCode,
    val pixelSizeBucket: Int,
    val densityDpi: Int
)
```

- `skinRevision` — монотонный timestamp/хэш установки скина, предотвращает чтение устаревшего кэша после повторного импорта скина с тем же `skinId`.
- **Квантование размера (`pixelSizeBucket`):**
  Чтобы микроизменения окна (split-screen, жест навигации, поворот) не вызывали непрерывный перерендер, размер клетки в физических пикселях округляется вверх к дискретной ступени:

  ```kotlin
  private val SIZE_BUCKETS = intArrayOf(64, 96, 128, 160, 192, 224, 256, 320, 384, 512)

  fun toPixelSizeBucket(rawSquarePx: Int): Int {
      val clamped = rawSquarePx.coerceIn(32, 512)
      return SIZE_BUCKETS.firstOrNull { it >= clamped } ?: 512
  }
  ```

  Рендер в ближайший **больший** bucket (`>= rawSquarePx`) гарантирует лёгкий даунскейл при отрисовке с `FilterQuality.High` (суперсэмплинг: идеальная чёткость краёв без мыла от апскейла). Для миниатюр в `SkinManager` и списке взятых фигур (16–48 px) используется отдельный лёгкий bucket `64`.

#### Расчёт бюджета L1 `LruCache`

Оценка памяти одной фигуры `ARGB_8888` (4 байта/пиксель):

| `pixelSizeBucket` | 1 фигура | Полный набор (12 фигур) |
|-------------------|----------|-------------------------|
| `64` | 16 KB | 192 KB |
| `128` | 64 KB | 768 KB |
| `192` | 144 KB | 1.73 MB |
| `256` | 256 KB | 3.07 MB |
| `384` | 576 KB | 6.91 MB |
| `512` | 1.00 MB | 12.00 MB |

Бюджет L1 задаётся в **байтах** (`sizeOf = { _, value -> value.width * value.height * 4 }`):
- для устройств с `memoryClass <= 128 MB`: `12 MB`;
- для устройств с `129..256 MB`: `24 MB`;
- для устройств с `> 256 MB`: `36 MB` (покрывает ~3 активных/недавних скина на `512 px` или >10 скинов на `256 px`).

### 4.3. Выбор библиотеки рендера: `AndroidSVG` vs `Coil-SVG`

| Критерий | `AndroidSVG` (`com.caverock:androidsvg-aar`) | `Coil-SVG` (`io.coil-kt.coil3:coil-svg`) |
|----------|----------------------------------------------|------------------------------------------|
| Контроль над `Canvas` и `Bitmap` | Полный, синхронный рендер в целевой `ARGB_8888` | Косвенный через `ImageRequest` и `Drawable` |
| Предсказуемость для 120 FPS доски | Высокая: прямая связка с нашим `PieceRendererCache` | Требует обёрток для Zero-Jump и sync lookup |
| Оверхед зависимостей | Минимальный (1 лёгкий AAR) | Зависит от всего стека Coil3 + декодеров |
| Работа с пользовательским локальным кэшем | Прямой `SVG.getFromInputStream` | Работает хорошо, но свой disk/memory cache дублирует L1 |

**Архитектурное решение:** для рендера шахматных фигур на игровой доске, в Review и в превью `SkinManager` использовать **единый** `AndroidSVG` внутри `PieceRendererCache` (без дублирования библиотек). Для растровых фигур (`.png`/`.webp`) используется нативный `BitmapFactory` с `inPreferredConfig = Bitmap.Config.ARGB_8888` и расчётом `inSampleSize` + `Bitmap.createScaledBitmap(..., filter = true)` до `pixelSizeBucket`.

#### Правила работы с `Bitmap` и GPU-загрузкой

1. После рендера на `Dispatchers.Default` вызывается `bitmap.prepareToDraw()` (прогрев GPU-загрузки перед передачей на UI-поток).
2. `bitmap.asImageBitmap()` оборачивает `Bitmap` без копирования.
3. **Запрещено вручную вызывать `bitmap.recycle()`** при `evict` из `LruCache`: Compose DisplayList текущего или следующего кадра всё ещё может удерживать ссылку на `ImageBitmap`, что приведёт к фатальному `Canvas: trying to use a recycled bitmap`. Освобождение пикселей доверяется сборщику мусора Android (начиная с API 26 пиксели `Bitmap` живут в native memory с `NativeAllocationRegistry`).
4. Отрисовка выполняется с `FilterQuality.High` при `drawSize != bitmap.width`, а при совпадении размера — `FilterQuality.Low`/`Medium`.

### 4.4. Предрендер и дедупликация задач (In-Flight Coalescing)

При выборе нового скина или изменении `pixelSizeBucket`:

1. Вычисляется набор 12 ключей `PieceCacheKey` для всех `PieceCode.entries`.
2. Если все 12 уже в L1 — переключение мгновенное (0 мс).
3. Если есть пропуски — запускается `preloadSkin(...)` на `Dispatchers.Default.limitedParallelism(2)`.
4. Повторный запрос того же `PieceCacheKey` присоединяется к существующему `Deferred<ImageBitmap>` в `inFlight: ConcurrentHashMap` — одна и та же фигура никогда не рендерится дважды параллельно.
5. Предыдущий `preloadJob` для устаревшего `pixelSizeBucket` отменяется, чтобы не тратить CPU при быстром изменении размера окна.

**Гарантия Zero-Jump при горячем переключении скина:**
`SkinManager` обновляет `ActiveSkin` (новый `pieceSet`, `boardTheme`, `soundPack`) через `StateFlow<ActiveSkin>`. На уровне Compose для фигур хранится пара `(renderedSkin, pendingSkin)`: **старый набор фигур остаётся на экране**, пока все 12 фигур нового набора не попадут в L1-кэш; затем выполняется атомарный swap (опциональный мягкий crossfade ≤ 100 мс только по `alpha` внутри фиксированной геометрии доски). Доска никогда не мигает пустыми клетками и не смещается ни на 1 px.

### 4.5. Политика освобождения памяти (`onTrimMemory`)

С учётом изменений Android API 34+ (устаревание части старых уровней для background-приложений):

| Уровень `ComponentCallbacks2` | Действие `PieceRendererCache` |
|-------------------------------|-------------------------------|
| `TRIM_MEMORY_UI_HIDDEN` | Удалить из L1 все записи, не относящиеся к текущему `activeSkinId` и активному `pixelSizeBucket` |
| `TRIM_MEMORY_RUNNING_MODERATE` | Урезать L1 до 75% бюджета (вытесняются неактивные скины/старые bucket) |
| `TRIM_MEMORY_RUNNING_LOW` | Урезать L1 до 40% бюджета, сохранить 12 фигур активного скина |
| `TRIM_MEMORY_RUNNING_CRITICAL` | Вытеснить всё, кроме 12 фигур активного скина на минимальном нужном bucket |
| `TRIM_MEMORY_BACKGROUND` / `COMPLETE` (API < 34) | Полный `evictAll()` (пересоздание 12 фигур при возврате на экран занимает ~15–40 мс на фоне) |

При этом сам `ActiveSkin` не сбрасывается — пользователь при возвращении видит тот же выбранный скин.

---

## 5. Низколатентный `ChessAudioEngine` (`SoundPool`)

### 5.1. Выбор `SoundPool` и конфигурация

Для шахматных SFX (`45–250 мс`) `SoundPool` превосходит `MediaPlayer` и `ExoPlayer`:
- аудиоданные предварительно декодируются в PCM в системном процессе;
- задержка вызова `play()` составляет единицы–десятки миллисекунд;
- нулевой оверхед на пересоздание декодеров при серии быстрых ходов или блица 1+0.

```kotlin
val audioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_GAME)
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    .build()

val soundPool = SoundPool.Builder()
    .setMaxStreams(6)
    .setAudioAttributes(audioAttributes)
    .build()
```

Обоснование `maxStreams = 6`: типично звучит 1 поток, в пике блица могут кратко наложиться `move-self` + `tenseconds` + `move-opponent` + `game-end` + остаточный хвост предыдущего `capture`. 6 потоков исключают внезапное обрезание хвоста звука и не перегружают аудиомикшер.

### 5.2. Предзагрузка, `OnLoadCompleteListener` и дедупликация

**Критическая проблема `SoundPool`:** вызов `soundPool.load(...)` асинхронный; возвращённый `soundId > 0` **не означает**, что звук готов к воспроизведению. Вызов `play()` до срабатывания `onLoadComplete(sampleId, status = 0)` приводит к тишине или ошибкам в логах.

**Алгоритм безопасной предзагрузки (`preload(soundPack)`):**

1. Инкрементировать `generationId: AtomicLong`.
2. Собрать уникальные физические файлы (`assetPath` / `filePath`) после применения fallback-правил, чтобы например `move-opponent`, `castle` и `move-self` (если ссылаются на один и тот же файл) загружались **один раз**.
3. Для каждого уникального файла создать запись в `loadStates: ConcurrentHashMap<Int, LoadState>` (`LOADING`, `READY`, `FAILED`).
4. Вызвать `soundPool.load(...)`:
   - для встроенного скина — `AssetManager.openFd(assetPath)` (закрывать `afd` в `finally` после возврата `load()`);
   - для пользовательского скина — `soundPool.load(absolutePath, 1)`.
5. В `setOnLoadCompleteListener { pool, sampleId, status -> ... }`:
   - обновить `loadStates[sampleId] = if (status == 0) READY else FAILED`;
   - если `sampleId` относится к текущему поколению — завершить соответствующий `CompletableDeferred`;
   - если `sampleId` принадлежит устаревшему поколению (гонка при быстром переключении скина) — немедленно вызвать `pool.unload(sampleId)`.
6. **Swap-on-ready:** карта `activeSoundMap: AtomicReference<Map<SoundEvent, Int>>` заменяется целиком на новую **только после** загрузки всех звуков нового пака (либо по таймауту 2000 мс с частичной картой готовых `soundId`). Старые `soundId` выгружаются через `unload()` с короткой отсрочкой 600 мс, чтобы не обрывать доигрывающийся звук переключения.
7. В момент `playEvent(event)`: если `soundId == null` или `loadStates[soundId] != READY` -> безопасно пропустить воспроизведение (с сохранением тактильного отклика, если он включён), не блокируя UI-поток ожиданием загрузки.

### 5.3. Приоритет звуков на одном ходе (Single-Move Sound Arbitration)

Один шахматный ход часто удовлетворяет нескольким признакам одновременно (например, **взятие пешкой с превращением в ферзя и объявлением шаха**). Без арбитража возникает неприятный двойной/тройной шум.

Функция `resolveMoveSoundEvent(flags: MoveSoundFlags): SoundEvent`:

1. Если `flags.isGameEnd` -> `GAME_END` (приоритет 100).
2. Если `flags.isIllegal` -> `ILLEGAL` (приоритет 90).
3. Если `flags.isCheck` -> `MOVE_CHECK` (приоритет 80) — *взятие с шахом, рокировка с шахом и превращение с шахом звучат как `move-check`*.
4. Если `flags.isPromotion` -> `PROMOTE` (приоритет 70) — *превращение со взятием звучит как `promote`*.
5. Если `flags.isCastle` -> `CASTLE` (приоритет 60).
6. Если `flags.isCapture` -> `CAPTURE` (приоритет 50).
7. Если `flags.isOpponentMove` -> `MOVE_OPPONENT` (приоритет 40), иначе `MOVE_SELF` (приоритет 40).

Поддержка двух политик микширования (`AudioMixPolicy`):
- `SINGLE_HIGHEST` (**по умолчанию**) — на один ход проигрывается ровно 1 самый приоритетный звук (как в Chess.com/Lichess).
- `LAYERED_CHECK` (опциональная настройка) — если одновременно `isCapture && isCheck`, сначала играется `CAPTURE` (громкость `0.7f`), затем через 45 мс на корутине — `MOVE_CHECK` (`1.0f`).

#### Защита от звукового спама (Cooldown / Throttling)

| Событие / контекст | Мин. интервал |
|--------------------|---------------|
| `TENSECONDS` | `900 мс` |
| `ILLEGAL` | `120 мс` |
| `PREMOVE` | `60 мс` |
| Быстрая перемотка ходов в Game Review | `55 мс` (промежуточные события отбрасываются, звучит последнее) |

### 5.4. Громкость, Mute, тактильный отклик и системные режимы

- **Громкость:** пользовательский слайдер `volume` (`0f..1f`), умноженный на `soundPack.volumeGain` и `event.defaultVolumeScale`, с перцептивным преобразованием (опционально `v * v` для плавного контроля на малых уровнях) и жёстким clamp к `0f..1f`.
- **Mute toggle:** при `isMuted == true` вызовы `SoundPool.play()` полностью пропускаются (а тактильный отклик работает независимо, если включён `hapticEnabled`).
- **Уважение системного режима Silent/Vibrate:**
  - При `respectSilentMode == true` (по умолчанию `true`): перед воспроизведением проверяется `audioManager.ringerMode`.
    - `RINGER_MODE_NORMAL`: разрешены звук и haptic.
    - `RINGER_MODE_VIBRATE`: звук заглушен, haptic разрешён.
    - `RINGER_MODE_SILENT`: и звук, и haptic заглушены.
  - Проверка выполняется через кэшированное состояние, обновляемое `BroadcastReceiver(AudioManager.RINGER_MODE_CHANGED_ACTION)` (или прямым вызовом `audioManager.ringerMode` без блокировки — это быстрый IPC-запрос, но кэш с receiver ещё чище).
- **AudioFocus:** для коротких `USAGE_GAME` + `CONTENT_TYPE_SONIFICATION` звуков **не запрашивать** `AUDIOFOCUS_GAIN` / `AUDIOFOCUS_GAIN_TRANSIENT`, чтобы не ставить на паузу фоновую музыку или подкаст пользователя.
- **Тактильный отклик (`HapticController`):**
  - привязана к `View.performHapticFeedback(...)` / `Vibrator` (`VibrationEffect.createPredefined` на API 29+, `createOneShot` с fallback на API 26–28):
    - `MOVE_SELF` / `PREMOVE`: лёгкий `EFFECT_TICK` (очень мягкий клик);
    - `CAPTURE` / `CASTLE` / `PROMOTE`: средний `EFFECT_CLICK`;
    - `MOVE_CHECK` / `GAME_END`: усиленный `EFFECT_HEAVY_CLICK` или двойной короткий импульс;
    - `ILLEGAL`: короткий двойной паттерн предупреждения.

### 5.5. Жизненный цикл и `release()`

- Экземпляр `ChessAudioEngine` создаётся как `@Singleton` (привязан к `ApplicationScope`, не к конкретной `Activity` или Composable, чтобы не пересоздавать `SoundPool` при повороте экрана или навигации `Play` -> `Review` -> `Settings`).
- Метод `release()` отменяет внутренний `CoroutineScope`, снимает `RINGER_MODE_CHANGED_ACTION` receiver, очищает `loadStates` и вызывает `soundPool.release()` под защитой `lock`/`AtomicBoolean`. Повторный вызов `play()` после `release()` безопасен (no-op).
- При переходе приложения в фон на длительный период (`onTrimMemory(TRIM_MEMORY_BACKGROUND)`) ресурсы `SoundPool` можно сохранять (встроенный пак ≤ 2 MB в PCM), а при критическом давлении памяти — выгружать неиспользуемые сэмплы с повторным `preload` при возврате в foreground.

---

## 6. Kotlin-контракты модуля `:core:skins`

Целевой пакет: `ru.chezok.catchess.core.skins`.
Классы моделей маркируются `@Immutable` (для Compose skippability) и, где нужно для персистентности, `@Serializable`.

### 6.1. Базовые enum-типы и константы

```kotlin
package ru.chezok.catchess.core.skins.model

import androidx.compose.runtime.Immutable

enum class PieceCode(
    val canonicalName: String,
    val lichessName: String,
    val isWhite: Boolean
) {
    WP("wp", "wP", true),
    WN("wn", "wN", true),
    WB("wb", "wB", true),
    WR("wr", "wR", true),
    WQ("wq", "wQ", true),
    WK("wk", "wK", true),
    BP("bp", "bP", false),
    BN("bn", "bN", false),
    BB("bb", "bB", false),
    BR("br", "bR", false),
    BQ("bq", "bQ", false),
    BK("bk", "bK", false);

    companion object {
        val ALL: List<PieceCode> = entries
        private val byCanonical = entries.associateBy { it.canonicalName }
        private val byLichess = entries.associateBy { it.lichessName }
        private val byLower = entries.associateBy { it.canonicalName.lowercase() }

        fun fromExactChessCom(baseName: String): PieceCode? = byCanonical[baseName]
        fun fromExactLichess(baseName: String): PieceCode? = byLichess[baseName]
        fun fromCaseInsensitive(baseName: String): PieceCode? = byLower[baseName.lowercase()]
    }
}

enum class PieceFormat(val extension: String, val priority: Int) {
    SVG("svg", 3),
    WEBP("webp", 2),
    PNG("png", 1),
    MIXED("", 0)
}

enum class PieceNamingScheme {
    CHESS_COM,
    LICHESS,
    CUSTOM
}

enum class BoardTextureMode {
    NONE,
    FULL_BOARD,
    TILE_PAIR
}

enum class AudioFormat(val extension: String, val priority: Int) {
    OGG("ogg", 4),
    WAV("wav", 3),
    WEBM("webm", 2),
    MP3("mp3", 1)
}

enum class SoundEvent(
    val fileKey: String,
    val priority: Int,
    val defaultVolumeScale: Float,
    val cooldownMs: Long,
    val fallbackChain: List<String>
) {
    GAME_END("game-end", 100, 1.0f, 300L, emptyList()),
    GAME_START("game-start", 95, 0.9f, 300L, emptyList()),
    ILLEGAL("illegal", 90, 0.85f, 120L, emptyList()),
    MOVE_CHECK("move-check", 80, 1.0f, 55L, listOf("capture", "move-self")),
    PROMOTE("promote", 70, 1.0f, 55L, listOf("capture", "move-self")),
    CASTLE("castle", 60, 0.95f, 55L, listOf("move-self")),
    CAPTURE("capture", 50, 1.0f, 55L, listOf("move-self")),
    MOVE_OPPONENT("move-opponent", 40, 0.85f, 55L, listOf("move-self")),
    MOVE_SELF("move-self", 40, 0.9f, 55L, listOf("move-opponent")),
    PREMOVE("premove", 30, 0.65f, 60L, listOf("move-self")),
    TENSECONDS("tenseconds", 20, 0.9f, 900L, emptyList());

    companion object {
        private val byKey = entries.associateBy { it.fileKey }
        fun fromFileKey(key: String): SoundEvent? = byKey[key]
    }
}
```

### 6.2. Спецификации скина (`SkinPack`, `PieceSetSpec`, `BoardTheme`, `SoundPack`, `ActiveSkin`)

```kotlin
package ru.chezok.catchess.core.skins.model

import androidx.compose.runtime.Immutable

enum class SkinOrigin {
    BUILTIN,
    IMPORTED_MANIFEST,
    IMPORTED_HEURISTIC
}

@Immutable
sealed interface AssetRef {
    data class BundledAsset(val assetPath: String) : AssetRef
    data class LocalFile(val absolutePath: String) : AssetRef
}

@Immutable
data class PieceAssetRef(
    val code: PieceCode,
    val format: PieceFormat,
    val ref: AssetRef
)

@Immutable
data class PieceSetSpec(
    val id: String,
    val format: PieceFormat,
    val naming: PieceNamingScheme,
    val safeMarginRatio: Float,
    val pieces: Map<PieceCode, PieceAssetRef>
) {
    val isComplete: Boolean get() = pieces.size == PieceCode.ALL.size
}

@Immutable
data class BoardTextureSpec(
    val mode: BoardTextureMode,
    val fullBoard: AssetRef? = null,
    val lightTile: AssetRef? = null,
    val darkTile: AssetRef? = null
)

@Immutable
data class BoardTheme(
    val id: String,
    val name: String,
    val lightSquareArgb: Long,
    val darkSquareArgb: Long,
    val highlightLastMoveArgb: Long,
    val highlightLastMoveLightArgb: Long? = null,
    val highlightLastMoveDarkArgb: Long? = null,
    val highlightSelectedArgb: Long,
    val highlightCheckArgb: Long,
    val highlightPremoveArgb: Long,
    val coordinateLightArgb: Long,
    val coordinateDarkArgb: Long,
    val moveDotArgb: Long,
    val captureRingArgb: Long,
    val arrowBestArgb: Long,
    val arrowThreatArgb: Long,
    val arrowUserArgb: Long,
    val boardBorderArgb: Long,
    val textures: BoardTextureSpec = BoardTextureSpec(BoardTextureMode.NONE)
)

@Immutable
data class SoundAssetRef(
    val event: SoundEvent,
    val resolvedFrom: SoundEvent,
    val format: AudioFormat,
    val ref: AssetRef
)

@Immutable
data class SoundPack(
    val id: String,
    val volumeGain: Float = 1.0f,
    val sounds: Map<SoundEvent, SoundAssetRef>
)

@Immutable
data class SkinValidationReport(
    val warnings: List<SkinValidationWarning> = emptyList(),
    val hadManifest: Boolean
)

enum class SkinValidationWarning {
    MIXED_PIECE_FORMATS,
    INCOMPLETE_PIECE_SET,
    INCOMPLETE_BOARD_TEXTURE,
    MISSING_OPTIONAL_SOUNDS,
    FALLBACK_SOUND_APPLIED,
    AUDIO_MAY_TRUNCATE,
    MISSING_LICENSE_NOTE,
    AUTO_DERIVED_BOARD_COLORS
}

@Immutable
data class SkinPack(
    val id: String,
    val schemaVersion: Int,
    val name: String,
    val author: String,
    val version: String,
    val description: String = "",
    val licenseNote: String,
    val origin: SkinOrigin,
    val revision: Long,
    val pieceSet: PieceSetSpec? = null,
    val boardTheme: BoardTheme? = null,
    val soundPack: SoundPack? = null,
    val report: SkinValidationReport
)

@Immutable
data class ActiveSkin(
    val pieceSetOwnerId: String,
    val boardThemeOwnerId: String,
    val soundPackOwnerId: String,
    val pieceSet: PieceSetSpec,
    val pieceSetRevision: Long,
    val boardTheme: BoardTheme,
    val soundPack: SoundPack,
    val soundPackRevision: Long
)
```

### 6.3. Контракты `SkinLoader`, `SkinImportResult` и `SkinManager`

```kotlin
package ru.chezok.catchess.core.skins.loader

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow
import ru.chezok.catchess.core.skins.model.ActiveSkin
import ru.chezok.catchess.core.skins.model.SkinPack
import ru.chezok.catchess.core.skins.model.SkinValidationWarning

data class SkinImportOptions(
    val replaceExisting: Boolean = false,
    val preferredId: String? = null,
    val copyrightConsentConfirmed: Boolean = false
)

data class SkinImportPreview(
    val detectedName: String,
    val author: String?,
    val licenseNote: String?,
    val hasManifest: Boolean,
    val hasPieces: Boolean,
    val hasBoardTheme: Boolean,
    val hasSounds: Boolean,
    val warnings: List<SkinValidationWarning>
)

sealed interface SkinImportResult {
    data class Success(
        val skin: SkinPack,
        val warnings: List<SkinValidationWarning>
    ) : SkinImportResult

    data class CopyrightConsentRequired(
        val preview: SkinImportPreview
    ) : SkinImportResult

    data class Failure(
        val error: SkinImportError
    ) : SkinImportResult
}

sealed interface SkinImportError {
    data class ZipSlipDetected(val entryName: String) : SkinImportError
    data class ZipBombDetected(val reason: String) : SkinImportError
    data class InvalidManifest(val details: String) : SkinImportError
    data class UnsafeSvg(val fileName: String, val reason: String) : SkinImportError
    data class InvalidImage(val fileName: String, val reason: String) : SkinImportError
    data class InvalidAudio(val fileName: String, val reason: String) : SkinImportError
    data class CaseCollision(val details: String) : SkinImportError
    data class IncompleteAssetSet(val details: String) : SkinImportError
    data class SkinIdConflict(val skinId: String) : SkinImportError
    data class ReservedSkinId(val skinId: String) : SkinImportError
    data class IoFailure(val message: String, val cause: Throwable? = null) : SkinImportError
    data object Cancelled : SkinImportError
}

interface SkinLoader {
    suspend fun loadBuiltinPack(): SkinPack
    suspend fun loadInstalledSkins(): List<SkinPack>
    suspend fun loadSkin(skinId: String): SkinPack?

    suspend fun importZip(
        sourceUri: Uri,
        options: SkinImportOptions = SkinImportOptions()
    ): SkinImportResult

    suspend fun importDirectory(
        treeUri: Uri,
        options: SkinImportOptions = SkinImportOptions()
    ): SkinImportResult

    suspend fun deleteSkin(skinId: String): Result<Unit>
    suspend fun cleanupOrphanStaging(): Int
}

interface SkinManager {
    val activeSkin: StateFlow<ActiveSkin>
    val availableSkins: StateFlow<List<SkinPack>>
    val builtinBoardThemes: List<ru.chezok.catchess.core.skins.model.BoardTheme>

    suspend fun initialize()
    suspend fun switchFullSkin(skinId: String): Result<Unit>
    suspend fun applyParts(
        pieceSetSkinId: String? = null,
        boardThemeId: String? = null,
        soundPackSkinId: String? = null
    ): Result<Unit>
    suspend fun refreshInstalledSkins()
}
```

### 6.4. Контракты `PieceRendererCache`

```kotlin
package ru.chezok.catchess.core.skins.render

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import ru.chezok.catchess.core.skins.model.PieceCode
import ru.chezok.catchess.core.skins.model.PieceSetSpec

@Immutable
data class PieceCacheKey(
    val skinId: String,
    val skinRevision: Long,
    val pieceCode: PieceCode,
    val pixelSizeBucket: Int,
    val densityDpi: Int
)

@Immutable
data class PieceCacheStats(
    val hitCount: Long,
    val missCount: Long,
    val evictionCount: Long,
    val currentBytes: Long,
    val maxBytes: Long,
    val entryCount: Int
)

interface PieceRendererCache {
    /**
     * Строго O(1), без I/O и парсинга SVG. Безопасен для вызова внутри Compose DrawScope.
     */
    fun getOrNull(key: PieceCacheKey): ImageBitmap?

    /**
     * Возвращает кэшированный ImageBitmap либо рендерит его на Dispatchers.Default
     * с дедупликацией параллельных запросов по одинаковому ключу.
     */
    suspend fun getOrRender(
        pieceSet: PieceSetSpec,
        skinRevision: Long,
        pieceCode: PieceCode,
        rawSquarePx: Int,
        densityDpi: Int
    ): ImageBitmap

    /**
     * Предрендер всех 12 фигур набора на фоновом диспетчере.
     */
    suspend fun preloadSkin(
        pieceSet: PieceSetSpec,
        skinRevision: Long,
        rawSquarePx: Int,
        densityDpi: Int
    ): Map<PieceCode, ImageBitmap>

    fun toPixelSizeBucket(rawSquarePx: Int): Int
    fun evictSkin(skinId: String)
    fun onTrimMemory(level: Int)
    fun stats(): PieceCacheStats
}
```

### 6.5. Контракты `ChessAudioEngine`

```kotlin
package ru.chezok.catchess.core.skins.audio

import android.view.View
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.StateFlow
import ru.chezok.catchess.core.skins.model.SoundEvent
import ru.chezok.catchess.core.skins.model.SoundPack

enum class AudioMixPolicy {
    SINGLE_HIGHEST,
    LAYERED_CHECK
}

@Immutable
data class MoveSoundFlags(
    val isOpponentMove: Boolean = false,
    val isCapture: Boolean = false,
    val isCastle: Boolean = false,
    val isPromotion: Boolean = false,
    val isCheck: Boolean = false,
    val isIllegal: Boolean = false,
    val isGameEnd: Boolean = false
)

@Immutable
data class AudioEngineState(
    val activeSoundPackId: String = "default",
    val isPreloading: Boolean = false,
    val loadedCount: Int = 0,
    val totalCount: Int = 0,
    val volume: Float = 0.85f,
    val isMuted: Boolean = false,
    val hapticEnabled: Boolean = true,
    val respectSilentMode: Boolean = true,
    val mixPolicy: AudioMixPolicy = AudioMixPolicy.SINGLE_HIGHEST,
    val isReleased: Boolean = false
)

interface ChessAudioEngine {
    val state: StateFlow<AudioEngineState>

    suspend fun preload(soundPack: SoundPack, revision: Long)
    fun resolveMoveEvent(flags: MoveSoundFlags): SoundEvent
    fun playMove(flags: MoveSoundFlags, hapticAnchor: View? = null)
    fun playEvent(event: SoundEvent, hapticAnchor: View? = null)

    fun setVolume(volume: Float)
    fun setMuted(muted: Boolean)
    fun setHapticsEnabled(enabled: Boolean)
    fun setRespectSilentMode(respect: Boolean)
    fun setMixPolicy(policy: AudioMixPolicy)

    fun onTrimMemory(level: Int)
    fun release()
}
```

---

## 7. Зависимости Gradle и структура исходников `:core:skins`

```text
core/skins/
├── build.gradle.kts
└── src/
    ├── main/
    │   ├── assets/skins/default/...
    │   └── kotlin/ru/chezok/catchess/core/skins/
    │       ├── model/        # PieceCode, SoundEvent, SkinPack, BoardTheme, ActiveSkin
    │       ├── loader/       # SkinLoaderImpl, HeuristicScanner, SafTreeReader, AtomicInstaller
    │       ├── security/     # ZipSecurityGuard, SvgSanitizer, RasterValidator, AudioValidator
    │       ├── render/       # AndroidSvgRenderer, PieceRendererCacheImpl, BoardTextureCache
    │       ├── audio/        # SoundPoolAudioEngine, HapticController, MoveSoundArbiter
    │       ├── builtin/      # BuiltinSkinProvider (CatChess Dark Default + 5 тем)
    │       └── manager/      # SkinManagerImpl, ActiveSkinStore
    └── test/
        └── kotlin/ru/chezok/catchess/core/skins/...
```

Минимальный набор зависимостей `:core:skins`:
- `com.caverock:androidsvg-aar:1.4` — векторный рендер SVG;
- `org.jetbrains.kotlinx:kotlinx-serialization-json` — строгий парсинг `catchess-skin.json` (`ignoreUnknownKeys = false` для валидации схемы, отдельная обработка `schemaVersion`);
- `org.jetbrains.kotlinx:kotlinx-coroutines-android` — фоновые операции I/O и предрендера;
- `androidx.compose.runtime:runtime` и `androidx.compose.ui:ui-graphics` — `@Immutable` и `ImageBitmap`;
- `androidx.collection:collection-ktx` — `LruCache` с байтовым бюджетом;
- `androidx.datastore:datastore-preferences` — хранение `active_skin` слотов и настроек аудио/haptic.

---

## 8. Стратегия тестирования и критерии приёмки (Quality Gate)

### 8.1. JVM Unit & Security тесты (CI на GitHub Actions)

1. **Zip Slip Corpus:** архивы с `../evil.svg`, `pieces/../../evil.svg`, `\\..\\evil.svg`, `/etc/passwd`, null-байтом -> 100% отклонён с `SkinImportError.ZipSlipDetected`, ни один файл не создан вне `staging`.
2. **Zip Bomb Corpus:** архив с поддельным `ZipEntry.size = 100` и реальным потоком > 50 MB нулей, архив со степенью сжатия > 100:1, архив с > 256 записями -> гарантированное прерывание с `ZipBombDetected` без OOM.
3. **SVG Security Corpus:**
   - `<script>alert(1)</script>` -> `UnsafeSvg`;
   - `<foreignObject>` -> `UnsafeSvg`;
   - `<image href="https://example.com/a.png"/>` и `xlink:href="file:///etc/passwd"` -> `UnsafeSvg`;
   - `<!DOCTYPE svg [<!ENTITY xxe SYSTEM "file:///etc/hosts">]>` -> `UnsafeSvg` (без обращения к ФС);
   - `onclick="x()"` -> `UnsafeSvg`;
   - `style="fill:url(http://evil/a)"` -> `UnsafeSvg`;
   - валидный SVG с локальным `<linearGradient id="g1"/>` и `fill="url(#g1)"` -> **успешно принят**.
4. **Case-Sensitivity / Heuristic Scanner:**
   - архив Chess.com (`wp.svg..bk.svg`) в вложенной папке `my_skin/assets/pieces/` -> распознан, `root` развёрнут;
   - архив Lichess (`wP.svg..bK.svg`) -> распознан и нормализован в `wp.svg..bk.svg`;
   - конфликтный архив (`wp.svg` + `wP.svg` в одной папке без манифеста) -> детерминированный `CaseCollision`;
   - частичный архив (только звуки) -> импортируется как `soundPack`-only пакет с `fallbackMap`.
5. **Atomic Install & Rollback:** имитация ошибки записи/переименования на этапе коммита -> прежний скин сохранён в целостности, `staging` очищен.
6. **Audio Arbitration & Fallback:**
   - `capture + check` -> `MOVE_CHECK` (`SINGLE_HIGHEST`);
   - `promotion + capture` -> `PROMOTE`;
   - `promotion + check` -> `MOVE_CHECK`;
   - `castle + check` -> `MOVE_CHECK`;
   - отсутствие `move-opponent.ogg` и `castle.ogg` -> оба резолвятся на `soundId` файла `move-self.ogg` без дублирования загрузки.
7. **Pixel Size Bucketing & Cache Eviction:** округление `rawSquarePx` строго вверх в `SIZE_BUCKETS`, соблюдение байтового лимита L1, отсутствие лишних задач при параллельных вызовах `getOrRender` (in-flight coalescing = 1 рендер на ключ).

### 8.2. Instrumented / Device-проверки (фаза интеграции)

1. Холодный старт: предрендер 12 SVG `CatChess Dark Default` на `256 px` занимает `< 80 мс` на `Dispatchers.Default`, первый кадр доски без джанка.
2. Перетаскивание фигуры при 60/120 FPS: 0 вызовов `AndroidSVG` на UI-потоке, 0 пропущенных кадров из-за рендера фигур.
3. `SoundPool`: отсутствие предупреждений о неготовом `soundId` при мгновенном ходе сразу после старта, корректное поведение при `RINGER_MODE_SILENT` и `RINGER_MODE_VIBRATE`.
4. Горячее переключение скина во время активной партии: нулевое смещение доски (`0 px`), сохранение позиции и хода, отсутствие мигания пустых клеток.
