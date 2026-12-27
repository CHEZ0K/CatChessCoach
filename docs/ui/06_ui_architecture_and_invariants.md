# 06. Архитектура UI, дизайн-система и инвариант Zero-Jump Board (`CatChessCoach`)

- **Проект:** CatChessCoach (`ru.chezok.catchess`)
- **Агент:** 6 — Ведущий инженер UI/UX и Zero-Jump доски (`Jetpack Compose UI Architect`)
- **Целевые модули:** `:core:ui` (дизайн-система, векторные примитивы, `ChessBoardCanvas`, `EvalBar`, `ZeroJumpBoardLayout`), `:feature:play`, `:feature:review`, `:feature:journal`, `:feature:settings`
- **Связанные спецификации:** `docs/engine/04_eval_see_classification_math.md` (Агент 4), `docs/engine/05_rules_and_analysis_pipeline.md` (Агент 5), `docs/assets/07_skin_loader_spec.md` (Агент 7), `docs/ai/08_ai_coach_and_fallback_spec.md` (Агент 8), `docs/data/09_database_and_journal_spec.md` (Агент 9), `docs/10_system_architecture_and_ci.md` (Агент 10)
- **Платформа:** Android, Kotlin 2.x, Jetpack Compose (Material 3 Dark customized), целевой бюджет кадров — 60 / 90 / 120 FPS

---

## Обязательные архитектурные инварианты UI

1. **Строгий запрет на Unicode-эмодзи.** Ни одного символа эмодзи в коде, строковых ресурсах, UI-компонентах, уведомлениях, промптах по умолчанию, комментариях к ходам и CI-логах UI-модулей. Вся иконография, значки классификации ходов, индикаторы угроз, стрелки, графики и аватар кота-тренера реализуются исключительно через **SVG / Jetpack Compose `ImageVector` / `Canvas`**.
2. **Zero-Jump Board (`0f px` сдвиг).** Прямоугольник шахматной доски (`boundsInRoot()`) определяется исключительно размерами окна (`constraints`), ориентацией и суммой константных высот зарезервированных слотов. Никакой динамический контент (ответ ИИ-тренера, баннер угрозы, название дебюта, строки `MultiPV`, индикатор раздумий движка, оценка `cp`/`M#`, превращение пешки) не имеет права изменять размер или координаты доски даже на `1 px`.
3. **WCAG 2.1 AA для текста и значков (`>= 4.5:1`).** Все семантические цвета текста, акцентов и бейджей классификации математически проверены относительно всех тёмных поверхностей приложения (`#121210`, `#161512`, `#262421`, `#312E2B`).
4. **Стабильность рекомпозиции (`@Immutable`).** Все UI-состояния экранов и подкомпонентов размечаются `@Immutable` и используют `kotlinx.collections.immutable` (`ImmutableList`, `ImmutableMap`, `ImmutableSet`) либо явные `@Immutable`-обёртки, чтобы Compose Compiler пропускал избыточные рекомпозиции доски при обновлении часов, стриминга текста или линий `MultiPV`.
5. **Числа без джиттера (`tnum`).** Все таймеры, оценки `cp`/`M#`, счётчики ходов, точность `Accuracy/CAPS`, рейтинг и показатели CPU/RAM рендерятся с `fontFeatureSettings = "tnum"`.

---

## 1. Тёмная дизайн-система уровня Chess.com (Material 3 Dark customized)

### 1.1 Семантическая цветовая палитра (Hex)

Палитра построена на тёплых графитовых оттенках без чистого `#000000`/`#FFFFFF` для снижения ореолов (halation) на OLED-экранах. Все значения контраста ниже вычислены по формуле относительной яркости WCAG 2.1.

#### Поверхности (Surfaces) и границы (Borders)

| Токен | Hex | M3-маппинг | Назначение |
|-------|-----|------------|------------|
| `BgCanvas` | `#121210` | `background` | Корневой фон окна, фон за доской на широких экранах |
| `BgApp` | `#161512` | `surfaceContainerLowest` | Основной фон экранов (`Scaffold`) |
| `BgRecessed` | `#1C1A17` | `surfaceContainerLow` | Углублённые контейнеры: лента `CoachBannerSlot`, поля ввода, лоток кода PGN |
| `BgSurface` | `#262421` | `surface` / `surfaceContainer` | Карточки, панели игроков, нижний бар, элементы списка |
| `BgElevated` | `#312E2B` | `surfaceContainerHigh` | Активная строка хода, hover/pressed карточек, диалоги, `ModalBottomSheet` |
| `BgOverlay` | `#3A3733` | `surfaceContainerHighest` | Скелетоны, фоновые чипы, трек ползунков |
| `BorderSubtle` | `#3A3733` | `outlineVariant` | Разделители между строками и слотами Zero-Jump |
| `BorderDefault` | `#46433E` | `outline` | Обводка карточек, неактивных полей ввода, кнопок `Outlined` |
| `BorderStrong` | `#5C5852` | — | Усиленная граница фокусных контейнеров и выбранных фильтров |
| `BorderFocus` | `#81B64C` | — | Кольцо фокуса (keyboard/D-pad/accessibility) |
| `Scrim` | `#B3121210` | `scrim` | Затемнение `70%` под `PromotionOverlay` и модальными листами |

#### Акценты (Brand Green — Chess.com) и системные статусы

| Токен | Hex | Контраст на `#262421` | Контраст на `#312E2B` | Применение |
|-------|-----|----------------------|----------------------|------------|
| `AccentPrimary` | `#81B64C` | `6.43:1` | `5.61:1` | Кнопка `Primary` (`Играть`, `Анализ`, `Сохранить`), индикатор активного хода, `Best Move` |
| `AccentHover` | `#95C95F` | `7.96:1` | `6.94:1` | Состояние hover / фокус / подсветка |
| `AccentPressed` | `#6C9B3E` | `4.71:1` | `4.11:1` (только заливка кнопки) | Нажатое состояние кнопки `Primary` |
| `AccentMuted` | `#2E3D22` | — | — | Мягкая заливка выделенных чипов/фильтров с текстом `AccentHover` |
| `OnAccent` | `#121210` | `7.80:1` на `#81B64C` | `5.71:1` на `#6C9B3E` | **Важно:** на `#81B64C` используется тёмный текст `#121210`, а не `#FFFFFF` (`2.41:1` — не проходит WCAG) |
| `StatusInfo` | `#7FB5E8` | `7.13:1` | `6.22:1` | Информационные индикаторы, `MultiPV 2`, `Thinking`-статус |
| `StatusWarning` | `#F7C631` | `9.64:1` | `8.40:1` | Предупреждение о нагреве, лимитах RAM, неточность |
| `StatusDanger` | `#FF6B5E` | `5.54:1` | `4.83:1` | Ошибка API, цейтнот (`< 10 сек`), индикатор угрозы |

#### Текст (Typography Colors)

| Токен | Hex | `#121210` | `#161512` | `#262421` | `#312E2B` | Статус WCAG AA |
|-------|-----|-----------|-----------|-----------|-----------|----------------|
| `TextPrimary` | `#EDEBE9` | `15.77:1` | `15.36:1` | `13.02:1` | `11.35:1` | PASS (AAA) |
| `TextSecondary` | `#B8B5B0` | `9.18:1` | `8.93:1` | `7.57:1` | `6.60:1` | PASS (AA/AAA) |
| `TextMuted` | `#9E9A93` | `6.70:1` | `6.52:1` | `5.53:1` | `4.82:1` | PASS (AA на всех фонах) |
| `TextDisabled` | `#66635E` | — | — | — | — | Освобождено WCAG (disabled) |

#### Цвета 10 категорий классификации ходов (согласовано с `:core:analytics`)

Каждая категория имеет:
- `badgeFill` — заливка векторного бейджа (и одновременно цвет текста/иконки на тёмных поверхностях);
- `badgeGlyph` — цвет векторного символа внутри бейджа (`#121210` даёт контраст от `6.83:1` до `11.68:1`);
- `badgeSurface` — полупрозрачная подложка строки/карточки (`badgeFill` с alpha `0.14f` поверх `#262421`).

| Enum (`MoveClass`) | Маркер (вектор, не Unicode-текст) | `badgeFill` | `badgeGlyph` | На `#262421` | На `#312E2B` | Глиф на бейдже | Семантика (RU) |
|--------------------|----------------------------------|-------------|--------------|--------------|--------------|----------------|----------------|
| `BOOK` | Книга | `#D5A47D` | `#121210` | `6.95:1` | `6.06:1` | `8.43:1` | Теория (дебют) |
| `BRILLIANT` | `!!` | `#26C2A3` | `#121210` | `6.88:1` | `5.99:1` | `8.33:1` | Блестящий ход |
| `GREAT` | `!` | `#74A9D8` | `#121210` | `6.20:1` | `5.40:1` | `7.51:1` | Сильный ход |
| `BEST` | Звезда (`star`) | `#81B64C` | `#121210` | `6.43:1` | `5.61:1` | `7.80:1` | Лучший ход |
| `EXCELLENT` | Двойная/толстая галочка | `#9BC25B` | `#121210` | `7.56:1` | `6.59:1` | `9.16:1` | Отличный ход |
| `GOOD` | Галочка (`check`) | `#9BB58F` | `#121210` | `6.93:1` | `6.04:1` | `8.39:1` | Хороший ход |
| `MISS` | Косой крест (`miss-x`) | `#FF8066` | `#121210` | `6.29:1` | `5.48:1` | `7.62:1` | Упущенный шанс |
| `INACCURACY` | `?!` | `#F7C631` | `#121210` | `9.64:1` | `8.40:1` | `11.68:1` | Неточность |
| `MISTAKE` | `?` | `#FFA459` | `#121210` | `7.89:1` | `6.88:1` | `9.56:1` | Ошибка |
| `BLUNDER` | `??` | `#FF6E5E` | `#121210` | `5.63:1` | `4.91:1` | `6.83:1` | Зевок |

> **Примечание для Агента 4:** При отказе от классического `#FA412D` в пользу `#FF6E5E` удалось гарантировать контраст `>= 4.91:1` даже на приподнятой поверхности `#312E2B`, не теряя узнаваемости красного сигнала зевка. На тёмной доске дополнительная внешняя обводка бейджа `#121210` (`1.5dp`) отделяет его от светлых и зелёных клеток.

#### Цвета интерактивной доски (дефолтная тема, до загрузки скина Агентом 7)

| Токен | Hex | Назначение |
|-------|-----|------------|
| `BoardLight` | `#EBECD0` | Светлая клетка (тема «Classic Green») |
| `BoardDark` | `#739552` | Тёмная клетка |
| `BoardLastMoveLight` | `#F5F682` | Подсветка последнего хода (светлая клетка, alpha `0.62f`) |
| `BoardLastMoveDark` | `#B9CA43` | Подсветка последнего хода (тёмная клетка, alpha `0.78f`) |
| `BoardSelected` | `#F6F669` | Выбранная клетка (alpha `0.55f`) |
| `BoardPremoveLight` | `#E87A72` | Предход (светлая клетка, alpha `0.55f`) |
| `BoardPremoveDark` | `#D15B54` | Предход (тёмная клетка, alpha `0.55f`) |
| `BoardCheckCenter` | `#FF3B30` | Центр радиального градиента шаха (alpha `0.92f` -> `0.00f`) |
| `BoardLegalDot` | `#40121210` | Точка легального хода на пустой клетке (`25%` от `#121210`) |
| `BoardLegalRing` | `#52121210` | Кольцо взятия на занятой клетке (`32%` от `#121210`) |
| `ArrowBest` | `#CC81B64C` | Векторная стрелка `Best Move` (`80%`) |
| `ArrowThreat` | `#CCFF6E5E` | Векторная стрелка `Threat Arrow` (`80%`) |
| `ArrowPv2` | `#B374A9D8` | Стрелка `MultiPV 2` (динамическая alpha `0.45f..0.75f` по разрыву `cp`) |
| `ArrowPv3` | `#8C9E9A93` | Стрелка `MultiPV 3` (динамическая alpha `0.28f..0.55f` по разрыву `cp`) |
| `ArrowUserOrange` | `#D9FFA459` | Пользовательская стрелка по умолчанию |
| `EvalWhite` | `#EDEBE9` | Секция белых в `EvalBar` |
| `EvalBlack` | `#2B2825` | Секция чёрных в `EvalBar` |

#### Спецификация Material 3 `ColorScheme`

```kotlin
package ru.chezok.catchess.core.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

val CatChessDarkColorScheme = darkColorScheme(
    primary = Color(0xFF81B64C),
    onPrimary = Color(0xFF121210),
    primaryContainer = Color(0xFF2E3D22),
    onPrimaryContainer = Color(0xFF95C95F),
    secondary = Color(0xFF74A9D8),
    onSecondary = Color(0xFF121210),
    secondaryContainer = Color(0xFF233240),
    onSecondaryContainer = Color(0xFFA7CCF0),
    tertiary = Color(0xFFD5A47D),
    onTertiary = Color(0xFF121210),
    background = Color(0xFF121210),
    onBackground = Color(0xFFEDEBE9),
    surface = Color(0xFF262421),
    onSurface = Color(0xFFEDEBE9),
    surfaceVariant = Color(0xFF312E2B),
    onSurfaceVariant = Color(0xFFB8B5B0),
    surfaceContainerLowest = Color(0xFF161512),
    surfaceContainerLow = Color(0xFF1C1A17),
    surfaceContainer = Color(0xFF262421),
    surfaceContainerHigh = Color(0xFF312E2B),
    surfaceContainerHighest = Color(0xFF3A3733),
    outline = Color(0xFF46433E),
    outlineVariant = Color(0xFF3A3733),
    error = Color(0xFFFF6B5E),
    onError = Color(0xFF121210),
    errorContainer = Color(0xFF4A211E),
    onErrorContainer = Color(0xFFFFB4AB),
    scrim = Color(0xB3121210),
)
```

---

### 1.2 Типографика и `tnum`

Используются локально встроенные в APK шрифты (без сетевых запросов, 100% офлайн):
- **UI-гарнитура (`SansFamily`):** `Inter` (Regular 400, Medium 500, SemiBold 600, Bold 700) с полной поддержкой кириллицы и латиницы.
- **Моноширинная (`MonoFamily`):** `JetBrains Mono` (Medium 500, SemiBold 600, Bold 700) для нотации, UCI-линий, таймеров, `cp`/`M#`, дебюта ECO и системных метрик (`Depth`, `NPS`, `Hash`).

| Стиль | Шрифт / Вес | Размер / LineHeight | Tracking | `fontFeatureSettings` | Применение |
|-------|-------------|---------------------|----------|-----------------------|------------|
| `displayLarge` | Inter Bold | `28sp / 34sp` | `-0.5sp` | default | Заголовок главного экрана, итог партии |
| `titleLarge` | Inter SemiBold | `20sp / 26sp` | `-0.2sp` | default | Заголовки экранов, имя соперника в карточке |
| `titleMedium` | Inter SemiBold | `16sp / 22sp` | `0sp` | default | Заголовки секций, заголовок `MoveCard` |
| `bodyLarge` | Inter Regular | `14sp / 20sp` | `0.1sp` | default | Текст ИИ-тренера в `CoachBannerSlot` / карточке хода |
| `bodyMedium` | Inter Regular | `13sp / 18sp` | `0.15sp` | default | Описания параметров, строки фильтра |
| `labelLarge` | Inter SemiBold | `14sp / 18sp` | `0.1sp` | default | Подписи кнопок |
| `labelMedium` | Inter Medium | `12sp / 16sp` | `0.2sp` | default | Вторичные подписи, чипы статусов |
| `labelSmall` | Inter Medium | `11sp / 14sp` | `0.3sp` | default | Строка дебюта (одна строка, `ellipsis`), координаты доски |
| `monoClock` | JetBrains Mono Bold | `18sp / 22sp` | `-0.3sp` | `"tnum"` | Шахматные часы (обязательно `"tnum"`) |
| `monoEval` | JetBrains Mono Bold | `12sp / 14sp` | `0sp` | `"tnum"` | Подпись `EvalBar` (`+1.42`, `-0.08`, `M4`) |
| `monoNotation` | JetBrains Mono Medium | `13sp / 18sp` | `0sp` | `"tnum"` | SAN-ходы (`14. Nxf7+`), `MultiPV` линии, ECO (`B90`) |
| `monoMetric` | JetBrains Mono SemiBold | `12sp / 16sp` | `0sp` | `"tnum"` | `Depth 22`, `1.8 MN/s`, `Accuracy 91.4%`, `RAM 512 MB` |

**Строгое правило по часам и оценкам:** любой `TextStyle`, отображающий изменяющиеся цифры (`clock`, `eval`, `accuracy`, `nps`, `depth`, `rating`, `ply`), **обязан** указывать:
```kotlin
fontFeatureSettings = "tnum"
```
В дополнение к `"tnum"`, контейнер часов имеет фиксированную ширину `minWidth = 76.dp` (для `MM:SS.d`), контейнер оценки в `EvalBar` или шапке — фиксированную ширину `48.dp`.

---

### 1.3 Сетка отступов (`4dp` Base Unit), скругления и elevation

| Группа | Токен | Значение | Применение |
|--------|-------|----------|------------|
| Отступы | `Space1` (`xs`) | `4.dp` | Минимальный зазор, gap между `EvalBar` и доской |
| | `Space2` (`sm`) | `8.dp` | Внутренние зазоры чипов, строк `MultiPV`, кнопок навигации |
| | `Space3` (`md`) | `12.dp` | Горизонтальные отступы внутри панелей игроков и карточек |
| | `Space4` (`lg`) | `16.dp` | Внешние поля экранов-списков (Главный, Журнал, Настройки) |
| | `Space5` (`xl`) | `20.dp` | Разделение логических групп в настройках |
| | `Space6` (`xxl`) | `24.dp` | Отступы верхних блоков на главном экране |
| Скругления | `RadiusXs` | `4.dp` | `EvalBar`, угловые индикаторы, индикатор материала |
| | `RadiusSm` | `8.dp` | Кнопки, чипы, поля ввода, мини-карточки пресетов |
| | `RadiusMd` | `12.dp` | Основные карточки, `CoachBannerSlot`, предпросмотр мини-доски |
| | `RadiusLg` | `16.dp` | `ModalBottomSheet`, диалог `PromotionOverlay` |
| | `RadiusFull` | `999.dp` | Аватар кота, бейджи классификации, радио-точки |
| Elevation | `Level0` | `0.dp` | Доска, слоты Zero-Jump (отделяются 1dp-линией `BorderSubtle`, без теней) |
| | `Level1` | `1.dp` (`#121210` + border `1.dp` `#3A3733`) | Карточки |
| | `Level2` | `4.dp` | Выпадающие меню, всплывающие подсказки (тултипы) |
| | `Level3` | `8.dp` | Перетаскиваемая фигура под пальцем, `PromotionOverlay` |

> Тёмный стиль Chess.com минимизирует размытые тени: глубина передаётся контрастом ступеней поверхности (`#121210` -> `#161512` -> `#262421` -> `#312E2B`) и тонкой рамкой `1.dp` цвета `BorderSubtle`.

---

### 1.4 Анимации 60–120 FPS (motion specs)

Все анимации обязаны работать исключительно в фазах **draw** или **layout/graphicsLayer** (без вызова рекомпозиции всего дерева доски на каждый кадр).

| Элемент | API | Спецификация | Длительность | Назначение |
|---------|-----|--------------|--------------|------------|
| Перемещение фигуры (tap / ход соперника / стрелки review) | `animateOffsetAsState` / `Animatable<Offset>` | `tween(durationMillis = 140, easing = FastOutSlowInEasing)` | `120–160 ms` | Плавная интерполяция от клетки `from` до `to` |
| Отпускание фигуры при drag-and-drop | `Animatable<Offset>` | `spring(stiffness = 700f, dampingRatio = 0.85f)` | ~`110 ms` | Мягкая доводка в центр клетки без отскока |
| Масштаб поднятой фигуры | `animateFloatAsState` | `spring(stiffness = 600f, dampingRatio = 0.72f)` | ~`120 ms` | `1.0f -> 1.18f` (учёт `graphicsLayer { scaleX; scaleY }`) |
| Плавный `EvalBar` | `animateFloatAsState` | `spring(stiffness = 220f, dampingRatio = 0.88f)` | ~`260 ms` | Плавный сдвиг границы белых/чёрных по `winProb` |
| Появление бейджа классификации | `Animatable<Float>` | `spring(stiffness = 500f, dampingRatio = 0.65f)` | ~`180 ms` | Масштаб `0.6f -> 1.0f` внутри клетки (не влияет на layout) |
| Появление/скрытие `PromotionOverlay` | `animateFloatAsState` | `tween(150, FastOutSlowInEasing)` | `150 ms` | Fade + `scale` **внутри** `BoardSlot` (через `graphicsLayer`) |
| Подсветка клетки / шаха | `Animatable<Float>` | `tween(180, LinearOutSlowInEasing)` | `180 ms` | Мягкий fade-in без «мигающего» стробоскопа |
| Стрелки `Best` / `Threat` / `PV` | `animateFloatAsState` | `tween(160, FastOutSlowInEasing)` | `160 ms` | Интерполяция alpha (и длины хвоста `0..1`) |
| Переход между экранами | `NavHost` transitions | `fadeIn(180ms)` + `slideInHorizontally(180ms)` | `180 ms` | Лёгкая навигация без задержки |
| Состояние `thinking` кота-тренера | `rememberInfiniteTransition` | `tween(900, EaseInOutSine, Reverse)` | цикл `1.8 s` | Тихое колебание зрачков/точек индикатора внутри SVG-слота |

**Обязательный флаг доступности:** уважать системный `ValueAnimator.areAnimatorsEnabled()` / `reducedMotion` — при отключённых анимациях длительность всех переходов сбрасывается в `0 ms`.

---

## 2. Инвариант Zero-Jump Board (гарантия `0 px` сдвига)

### 2.1 Архитектурный принцип: жёстко фиксированные слоты + кастомный `Layout`

Классический `Column` в Jetpack Compose позволяет детям пересчитывать свою высоту при изменении текста, видимости баннеров или количества строк. Даже `Modifier.weight(1f)` внутри `Column` **не защищает доску**, если соседние блоки (`OpeningLine`, `CoachBanner`, `ThreatBanner`) не имеют фиксированной высоты — при росте баннера доска сжимается или съезжает вниз.

В `CatChessCoach` игровой экран и экран `Game Review` используют **одноцелевой кастомный `Layout` (`ZeroJumpPlayLayout` / `ZeroJumpReviewLayout`)**, который вычисляет прямоугольник доски **до** измерения любого динамического потомка.

#### Формула расчёта `BoardSlot`

##### Портретная ориентация (`maxWidth < maxHeight` и `maxWidth < 600.dp`)

Все высоты верхних и нижних фиксированных слотов заданы как compile-time константы (`Dp`, переведённые в `Px` через `LocalDensity`):

```text
Игровой экран (Play):
  TOP_BAR_DP          = 44.dp   // Назад, режим/время, меню настроек
  OPENING_SLOT_DP     = 24.dp   // 1 строка ECO + название дебюта (ellipsis)
  COACH_BANNER_DP     = 68.dp   // Аватар 40dp + текст с verticalScroll + fade edge
  OPPONENT_BAR_DP     = 48.dp   // Имя/рейтинг, материал, часы tnum
  PLAYER_BAR_DP       = 48.dp   // Имя/рейтинг, материал, часы tnum
  BOTTOM_ACTIONS_DP   = 56.dp   // Кнопки: Подсказка, Отмена, Сдаться, Поворот, Ещё
  EVAL_GUTTER_DP      = 18.dp   // 14.dp вертикальный EvalBar + 4.dp зазор
  ------------------------------------------------------------------
  FIXED_VERTICAL_DP   = 44 + 24 + 68 + 48 + 48 + 56 = 288.dp

  topBoardAnchorPx    = topBarPx + openingSlotPx + coachBannerPx + opponentBarPx
                      = (44 + 24 + 68 + 48).dp.roundToPx()   // = 184.dp (КОНСТАНТА!)

  rawBoardSidePx      = min(constraints.maxWidth - evalGutterPx,
                            constraints.maxHeight - fixedVerticalPx)
  boardSidePx         = (rawBoardSidePx / 8) * 8             // кратно 8 px -> 0 субпиксельных швов!
  boardLeftPx         = evalGutterPx + (constraints.maxWidth - evalGutterPx - boardSidePx) / 2
  boardTopPx          = topBoardAnchorPx

  flexibleBelowPx     = (constraints.maxHeight - topBoardAnchorPx - boardSidePx
                         - playerBarPx - bottomActionsPx).coerceAtLeast(0)
```

> **Ключевое свойство:** `boardLeftPx`, `boardTopPx` и `boardSidePx` зависят **исключительно** от `constraints.maxWidth`, `constraints.maxHeight` и `density`. Остаточное пространство `flexibleBelowPx` **всегда** помещается **под** доской и **под** `PlayerBar` — его наполнение (`MoveStrip`, `MultiPV`, пустое пространство) физически не способно сдвинуть доску.

> **Вариант для особо узкого `maxWidth` / горизонтального `EvalBar`:** по умолчанию используется вертикальный `EvalBar` (`14.dp` + `4.dp` зазор слева от доски), так как он **не отнимает высоту** на компактных экранах `16:9` (`312.dp` вместо `292.dp`). Если пользователь включает настройку «Горизонтальная полоса оценки», `EVAL_BAR_H_DP = 18.dp` добавляется в константу `FIXED_VERTICAL_DP` один раз на этапе настройки и остаётся постоянной в ходе всей партии.

##### Расчёт бюджета высот (проверено для реальных экранов)

| Форм-фактор | Окно (`dp`) | Системные бары (top+bot) | Safe height (`dp`) | `Play` доска (`dp`) | `Play` `flexBelow` (`dp`) | `Review` доска (`dp`) | `Review` `flexBelow` (`dp`) |
|-------------|-------------|--------------------------|--------------------|---------------------|---------------------------|-----------------------|-----------------------------|
| 16:9 компакт | `360 x 640` | `24 + 16 = 40` | `600` | `312` (`39`/клетка) | `0` | `272` (`34`/клетка) | `0` |
| Малый 18:9 | `360 x 720` | `28 + 16 = 44` | `676` | `336` (`42`/клетка) | `52` | `336` (`42`/клетка) | `12` |
| 19.5:9 стандарт | `393 x 852` | `44 + 24 = 68` | `784` | `368` (`46`/клетка) | `128` | `368` (`46`/клетка) | `88` |
| 20:9 высокий | `412 x 915` | `36 + 24 = 60` | `855` | `392` (`49`/клетка) | `175` | `392` (`49`/клетка) | `135` |
| Смартфон Landscape | `852 x 393` | `24 + 16 = 40` | `353` | `240` (`30`/клетка) | боковая панель `578` | `240` (`30`/клетка) | боковая панель `578` |
| Планшет Landscape | `1280 x 800` | `24 + 24 = 48` | `752` | `640` (`80`/клетка) | боковая панель `606` | `640` (`80`/клетка) | боковая панель `606` |

*(Значения `dp` округлены вниз до кратности `8`, в рантайме кратность `8` применяется непосредственно в пикселях `px`.)*

Для экрана **`Game Review`** константы (`FIXED_REVIEW_DP`):
- `TOP_BAR_DP = 44.dp` (Назад, «Анализ партии», бейдж `Accuracy` с `tnum`)
- `OPENING_SLOT_DP = 24.dp` (1 строка ECO + дебют, `ellipsis`)
- `OPPONENT_BAR_DP = 40.dp` (компактная строка игроков + точность)
- `PLAYER_BAR_DP = 40.dp`
- `MOVE_CARD_DP = 76.dp` (классификация, чипы SEE-мотивов, краткий текст с `verticalScroll` + fade)
- `MINI_EVAL_GRAPH_MIN_DP = 48.dp` (интерактивный график оценки всегда видим ниже `MoveCard`; при `flexBelow >= 72.dp` под ним раскрываются 3 фиксированные строки `MultiPV` — `3 x 24.dp = 72.dp` — без сдвига доски!)
- `BOTTOM_NAV_DP = 56.dp` (`|<`, `<`, `>`, `>|`, Поворот, Ветка `Sandbox`)
- **Итого `FIXED_REVIEW_DP` = `44 + 24 + 40 + 40 + 76 + 48 + 56 = 328.dp`**, `topBoardAnchorPx = (44 + 24 + 40).dp = 108.dp` (константа!).
- На компактном `16:9` (`flexBelow = 0.dp`) переключение вкладок `Ход / SEE`, `Линии PV`, `График` происходит **внутри фиксированной области `76 + 48 = 124.dp` под доской** — доска остаётся неподвижной.

---

### 2.2 ASCII-макеты всех форм-факторов

#### Портрет 16:9 (`360 x 640 dp`, компактный, Play)

```text
+------------------------------------------+
| [<]   Блиц 3+2  |  Stockfish Lvl 4  [=] |  44dp  TopBar (fixed)
+------------------------------------------+
| B90 Сицилианская, вариант Найдорфа...    |  24dp  OpeningLineSlot (1 line, ellipsis)
+------------------------------------------+
| (CAT) [THREAT] Грозит вилка Кc7+. Защи-  |  68dp  CoachBannerSlot (fixed, verticalScroll
|       тите поле c7 ходом Фc8 или Лc8...  |        + bottom/top fade gradient)
+------------------------------------------+
| [o] Бот (1600)    +Ф -Л            02:41 |  48dp  OpponentBarSlot (fixed, tnum)
+--+---------------------------------------+
|  |  8 r . b q k . . r                    |
|E |  7 . p . . p p b p                    |
|V |  6 p . n p . n p .                    |
|A |  5 . . . . . . . .                    |  312dp BoardRow
|L |  4 . . . N P . . .                    |  (EvalBar 14dp + gap 4dp + Board 312dp)
|  |  3 . . N . B . . .                    |  topBoardAnchor = 184dp (fixed!)
|14|  2 P P P . . P P P                    |
|dp|  1 R . . Q K B . R                    |
|  |    a b c d e f g h                    |
+--+---------------------------------------+
| [*] Вы (1580)                      02:58 |  48dp  PlayerBarSlot (fixed, tnum)
+------------------------------------------+
|  [?]   [<-]   [X]   [Rot]   [...]        |  56dp  BottomActionsSlot (fixed)
+------------------------------------------+
```

#### Портрет 19.5:9 (`393 x 852 dp`, стандарт) и 20:9 (`412 x 915 dp`, высокий)

```text
+----------------------------------------------+
| [<]    Рапид 10+0  |  Coach Cat        [=]   |  44dp  TopBar (fixed)
+----------------------------------------------+
| C65 Испанская партия, Берлинская защита...   |  24dp  OpeningLineSlot (fixed, 1 line)
+----------------------------------------------+
| (CAT) Отличный контроль центра. Можно        |  68dp  CoachBannerSlot (fixed,
|       подготовить c3 и d4. [v scroll]        |        verticalScroll + fade edge)
+----------------------------------------------+
| [o] Stockfish (1800)   +К              08:12 |  48dp  OpponentBarSlot (fixed)
+--+-------------------------------------------+
|E |                                           |
|V |          ChessBoardCanvas                 |  368dp (19.5:9) / 392dp (20:9)
|A |            (8x8, int*8 px)                |  topBoardAnchor = 184dp (fixed!)
|L |   [PromotionOverlay рисуется ВНУТРИ!]     |
+--+-------------------------------------------+
| [*] Вы (1750)                          08:45 |  48dp  PlayerBarSlot (fixed)
+----------------------------------------------+
|  12. Bd2 O-O  13. Re1 d6  14. h3 Re8         |  flexBelow:
|  ------------------------------------------- |   128dp (19.5:9) / 175dp (20:9)
|  PV1 (+0.48) d4 exd4 cxd4 Bb6                |  Скроллируемая лента ходов / MultiPV
|  PV2 (+0.31) c3 Bb6 d4 Bg4                   |  (НИКОГДА не влияет на boardTopPx!)
|  PV3 (+0.19) a3 Bxc3 Bxc3                    |
+----------------------------------------------+
|  [?]    [<-]    [||]    [Rot]    [...]       |  56dp  BottomActionsSlot (fixed)
+----------------------------------------------+
```

#### Landscape: Компактный смартфон (`852 x 393 dp`) и Планшет (`1280 x 800 dp`)

```text
+-------------------------------+---+------------------------------------+
| [o] Opponent     +П     04:12 |   | [<] Режим партии | [Rot] [Settings]| 44dp
+-------------------------------+   +------------------------------------+
|                               | E | C65 Берлинская защита...           | 24dp
|                               | V +------------------------------------+
|      ChessBoardCanvas         | A | (CAT)CoachBannerSlot (fixed 84dp,  |
|   (side = min(h-96, 0.56*w))  | L |       verticalScroll + fade edge)  | 84dp
|    центрирован вертикально    |   +------------------------------------+
|                               | 14| Лента ходов (2 колонки: Белые/Чёр.)|
|                               | dp| + MultiPV 1..3 (фиксир. 3 строки)  | flex
|                               |   | + Мини Eval Graph (в Review)       |
+-------------------------------+   +------------------------------------+
| [*] Player              04:39 |   |  [?]   [<-]   [>]   [Sandbox] [=]  | 56dp
+-------------------------------+---+------------------------------------+
         boardColumn                  sidePanelW = maxW - boardCol - 18dp
```

---

### 2.3 Механика жёсткой фиксации слотов и запрет `AnimatedVisibility` над доской

1. **`CoachBannerSlot` (фиксированная высота `68.dp` / `76.dp` в Review):**
   - Внутри: аватар кота (`40.dp x 40.dp`) слева, разделитель `8.dp`, справа — `Box` с `Modifier.fillMaxSize().verticalScroll(rememberScrollState())`.
   - Верхний и нижний край прокручиваемой области оформляются альфа-градиентом (`graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)` + `BlendMode.DstIn`), когда `scrollState.canScrollBackward` / `canScrollForward == true` — пользователь видит, что длинную реплику на 500 слов можно листать, при этом внешние границы контейнера **никогда** не меняются.
   - Индикатор **Threat Banner** (`[THREAT] Грозит мат в 2 хода`) занимает заранее зарезервированную верхнюю полоску `18.dp` **внутри** `CoachBannerSlot` либо накладывается на фиксированный правый бейдж-чип в `OpeningLineSlot` (`height = 24.dp`). Он никогда не вставляется отдельным элементом между `OpeningLineSlot` и доской!
2. **`OpeningLineSlot` (фиксированная высота `24.dp`):**
   - `Text(maxLines = 1, overflow = TextOverflow.Ellipsis)`.
   - Когда дебют ещё не определён или скрыт, слот остаётся высотой `24.dp` (отображается нейтральная строка `Начальная позиция` или пустой резерв).
3. **`MultiPV`-блок:**
   - В `Play` и `Review` всегда выделяется либо фиксированные `3 x 24.dp = 72.dp` внутри `flexibleBelowPx` (под доской), либо переключаемая вкладка внутри нижнего фиксированного слота на `16:9`. Количество строк в разметке всегда `3` (незагруженные линии отображаются как тонкие серые placeholder-полосы `10.dp` в `BorderSubtle`).
4. **Почему категорически ЗАПРЕЩЁН `AnimatedVisibility` без зарезервированного места над доской:**
   - `AnimatedVisibility` использует `shrinkVertically`/`expandVertically`, которые **каждый кадр** изменяют `measuredHeight` слота от `0 px` до `N px`.
   - При каждом таком кадре пересчитывается `y`-координата доски и/или её размер `boardSidePx`: доска «дёргается» прямо под пальцем игрока во время драга фигуры, срывает `tap-to-move`, ломает попадание по клеткам (`hitTest`) и вызывает массовую рекомпозицию/переотрисовку кэша фигур (`8x8` квадратов + `SVG/Bitmap` спрайтов).
   - **Допустимые способы анимации над доской:** только `graphicsLayer { alpha = ...; translationY = ... }` внутри слота с **константной высотой** (высота всегда равна максимуму, контент сменяется через `Crossfade` или fade `alpha`).

#### Реализация `ZeroJumpPlayLayout` (Kotlin-контракт)

```kotlin
package ru.chezok.catchess.core.ui.layout

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.min

enum class PlaySlot {
    TopBar, OpeningLine, CoachBanner, OpponentBar, EvalBar, Board, PlayerBar, BottomActions, FlexBelow
}

@Composable
fun ZeroJumpPlayLayout(
    isLandscape: Boolean,
    showVerticalEvalBar: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(modifier = modifier, content = content) { measurables, constraints ->
        val maxW = constraints.maxWidth
        val maxH = constraints.maxHeight

        val topBarPx = 44.dp.roundToPx()
        val openingPx = 24.dp.roundToPx()
        val coachPx = 68.dp.roundToPx()
        val opponentPx = 48.dp.roundToPx()
        val playerPx = 48.dp.roundToPx()
        val actionsPx = 56.dp.roundToPx()
        val evalWidthPx = if (showVerticalEvalBar) 14.dp.roundToPx() else 0
        val evalGapPx = if (showVerticalEvalBar) 4.dp.roundToPx() else 0
        val evalGutterPx = evalWidthPx + evalGapPx

        val byId = measurables.associateBy { it.layoutId }

        if (!isLandscape) {
            val fixedVertPx = topBarPx + openingPx + coachPx + opponentPx + playerPx + actionsPx
            val rawSide = min(maxW - evalGutterPx, maxH - fixedVertPx).coerceAtLeast(160)
            val boardSide = (rawSide / 8) * 8 // 0 субпиксельных швов между клетками
            val rowWidth = evalGutterPx + boardSide
            val rowLeft = ((maxW - rowWidth) / 2).coerceAtLeast(0)
            val boardLeft = rowLeft + evalGutterPx
            val boardTop = topBarPx + openingPx + coachPx + opponentPx
            val flexHeight = (maxH - boardTop - boardSide - playerPx - actionsPx).coerceAtLeast(0)

            val topBar = byId[PlaySlot.TopBar]?.measure(Constraints.fixed(maxW, topBarPx))
            val opening = byId[PlaySlot.OpeningLine]?.measure(Constraints.fixed(maxW, openingPx))
            val coach = byId[PlaySlot.CoachBanner]?.measure(Constraints.fixed(maxW, coachPx))
            val opponent = byId[PlaySlot.OpponentBar]?.measure(Constraints.fixed(maxW, opponentPx))
            val evalBar = if (showVerticalEvalBar) {
                byId[PlaySlot.EvalBar]?.measure(Constraints.fixed(evalWidthPx, boardSide))
            } else null
            val board = byId[PlaySlot.Board]?.measure(Constraints.fixed(boardSide, boardSide))
            val player = byId[PlaySlot.PlayerBar]?.measure(Constraints.fixed(maxW, playerPx))
            val flexBelow = byId[PlaySlot.FlexBelow]?.measure(Constraints.fixed(maxW, flexHeight))
            val actions = byId[PlaySlot.BottomActions]?.measure(Constraints.fixed(maxW, actionsPx))

            layout(maxW, maxH) {
                var y = 0
                topBar?.placeRelative(0, y); y += topBarPx
                opening?.placeRelative(0, y); y += openingPx
                coach?.placeRelative(0, y); y += coachPx
                opponent?.placeRelative(0, y)
                evalBar?.placeRelative(rowLeft, boardTop)
                board?.placeRelative(boardLeft, boardTop)
                val playerTop = boardTop + boardSide
                player?.placeRelative(0, playerTop)
                flexBelow?.placeRelative(0, playerTop + playerPx)
                actions?.placeRelative(0, maxH - actionsPx)
            }
        } else {
            val rawSide = min(maxH - opponentPx - playerPx, (maxW * 0.56f).toInt() - evalGutterPx)
                .coerceAtLeast(160)
            val boardSide = (rawSide / 8) * 8
            val boardColTop = ((maxH - (opponentPx + boardSide + playerPx)) / 2).coerceAtLeast(0)
            val sideLeft = boardSide + evalGutterPx
            val sideW = (maxW - sideLeft).coerceAtLeast(0)
            val coachLandPx = 84.dp.roundToPx()
            val flexSideH = (maxH - topBarPx - openingPx - coachLandPx - actionsPx).coerceAtLeast(0)

            val opponent = byId[PlaySlot.OpponentBar]?.measure(Constraints.fixed(boardSide + evalGutterPx, opponentPx))
            val board = byId[PlaySlot.Board]?.measure(Constraints.fixed(boardSide, boardSide))
            val evalBar = if (showVerticalEvalBar) {
                byId[PlaySlot.EvalBar]?.measure(Constraints.fixed(evalWidthPx, boardSide))
            } else null
            val player = byId[PlaySlot.PlayerBar]?.measure(Constraints.fixed(boardSide + evalGutterPx, playerPx))
            val topBar = byId[PlaySlot.TopBar]?.measure(Constraints.fixed(sideW, topBarPx))
            val opening = byId[PlaySlot.OpeningLine]?.measure(Constraints.fixed(sideW, openingPx))
            val coach = byId[PlaySlot.CoachBanner]?.measure(Constraints.fixed(sideW, coachLandPx))
            val flexBelow = byId[PlaySlot.FlexBelow]?.measure(Constraints.fixed(sideW, flexSideH))
            val actions = byId[PlaySlot.BottomActions]?.measure(Constraints.fixed(sideW, actionsPx))

            layout(maxW, maxH) {
                opponent?.placeRelative(0, boardColTop)
                board?.placeRelative(0, boardColTop + opponentPx)
                evalBar?.placeRelative(boardSide + evalGapPx, boardColTop + opponentPx)
                player?.placeRelative(0, boardColTop + opponentPx + boardSide)

                var sy = 0
                topBar?.placeRelative(sideLeft, sy); sy += topBarPx
                opening?.placeRelative(sideLeft, sy); sy += openingPx
                coach?.placeRelative(sideLeft, sy); sy += coachLandPx
                flexBelow?.placeRelative(sideLeft, sy)
                actions?.placeRelative(sideLeft, maxH - actionsPx)
            }
        }
    }
}
```

---

### 2.4 Спецификация Compose UI-теста `ZeroJumpBoardTest`

Тест располагается в `app/src/androidTest/kotlin/ru/chezok/catchess/ui/ZeroJumpBoardTest.kt` (а также прогоняется через Roborazzi/Robolectric на JVM в CI, если нет Android-эмулятора).

**Проверяемые сценарии:**
1. Пустой текст тренера (`""`) -> базовый снимок `baselineBounds`.
2. 1 слово (`"Точно."`) -> сравнение `boundsInRoot()` с допуском `0f`.
3. 500 слов (связный русский абзац со знаками препинания и сан-нотацией) -> сравнение `boundsInRoot()` с допуском `0f`, плюс проверка, что `CoachBannerSlot` стал прокручиваемым.
4. Появление баннера угрозы (`threatBanner != null`) и его скрытие (`null`) -> сравнение `0f`.
5. Пустое название дебюта -> длинное название (`"C65 Испанская партия, Берлинская защита, эндшпильный вариант Рио-де-Жанейро с отклонением"`) -> сравнение `0f`.
6. Появление / изменение / очистка 3 строк `MultiPV` -> сравнение `0f`.
7. Открытие и закрытие `PromotionOverlay` -> сравнение `0f`.
8. Стресс-тест на обоих экранах (`Play` и `Game Review`) и в двух ориентациях (`360x640` 16:9 и `412x915` 20:9).

```kotlin
package ru.chezok.catchess.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import ru.chezok.catchess.core.ui.theme.CatChessTheme

class ZeroJumpBoardTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun boardBoundsNeverShift_whenDynamicContentMutates() {
        val state = mutableStateOf(PlayUiState.fixtureEmpty())
        val long500Words = List(500) { i -> "слово$i" }.joinToString(" ")

        composeRule.setContent {
            CatChessTheme {
                PlayScreen(uiState = state.value, onAction = {})
            }
        }

        val board = composeRule.onNodeWithTag(TestTags.CHESS_BOARD).assertIsDisplayed()
        val baseline: Rect = board.fetchSemanticsNode().boundsInRoot

        fun assertUnchanged(step: String) {
            composeRule.waitForIdle()
            val current: Rect = board.fetchSemanticsNode().boundsInRoot
            assertEquals("$step: left shifted", baseline.left, current.left, 0f)
            assertEquals("$step: top shifted", baseline.top, current.top, 0f)
            assertEquals("$step: right shifted", baseline.right, current.right, 0f)
            assertEquals("$step: bottom shifted", baseline.bottom, current.bottom, 0f)
        }

        // 1. 1 слово от ИИ-тренера
        state.value = state.value.copy(
            coach = state.value.coach.copy(message = "Точно.")
        )
        assertUnchanged("1 word coach message")

        // 2. 500 слов от ИИ-тренера
        state.value = state.value.copy(
            coach = state.value.coach.copy(message = long500Words)
        )
        assertUnchanged("500 words coach message")

        // 3. Появление и скрытие баннера угрозы
        state.value = state.value.copy(
            coach = state.value.coach.copy(
                threatBanner = ThreatBannerUi(label = "Грозит мат в 2 хода", targetSquare = "h7")
            )
        )
        assertUnchanged("threat banner shown")
        state.value = state.value.copy(
            coach = state.value.coach.copy(threatBanner = null)
        )
        assertUnchanged("threat banner hidden")

        // 4. Смена дебюта: пусто -> очень длинное название
        state.value = state.value.copy(
            openingText = "B90 Сицилианская защита, вариант Найдорфа, атака с f4 и длинной рокировкой"
        )
        assertUnchanged("long opening name")

        // 5. Появление 3 MultiPV-линий
        state.value = state.value.copy(multiPvLines = PlayUiState.fixtureThreePvLines())
        assertUnchanged("3 MultiPV lines added")

        // 6. Появление и закрытие PromotionOverlay
        state.value = state.value.copy(promotionRequest = PromotionRequestUi(file = 4, isWhite = true))
        assertUnchanged("promotion overlay shown")
        state.value = state.value.copy(promotionRequest = null)
        assertUnchanged("promotion overlay closed")

        // 7. Возврат к пустому тексту
        state.value = state.value.copy(
            coach = state.value.coach.copy(message = "")
        )
        assertUnchanged("reset to empty")
    }
}
```

> **Примечание:** В `ZeroJumpBoardTest` используется **точная** проверка `fetchSemanticsNode().boundsInRoot` в пикселях с допуском `0f` (в отличие от округлённого `getBoundsInRoot(): DpRect`). Это исключает скрытый сдвиг на `0.5–1 px`.

---

## 3. Библиотека векторной графики (100% Vector / Canvas)

Все графические элементы создаются на `24x24` viewBox (или `48x48` для аватара кота) в пакете `ru.chezok.catchess.core.ui.icons`. Ни одного растрового PNG/JPG для иконок и ни одного Unicode-эмодзи.

### 3.1 Значки классификации ходов (`MoveClassificationBadge`)

Размещаются на доске в правом верхнем углу клетки назначения (диаметр бейджа `34%` от ширины клетки, мин. `14.dp`, макс. `26.dp`, центр смещён к границе клетки на `+10%`, с ограничением, чтобы не выходить за край доски на вертикали `h` и горизонтали `8`). В списках и `MoveCard` рендерятся как `20.dp` / `28.dp` `Canvas`-бейдж.

| Категория | Форма бейджа | Заливка | Обводка | Векторный глиф (`fill = #121210` или `stroke`, `24x24`) |
|-----------|--------------|---------|---------|--------------------------------------------------------|
| `BOOK` | Круг (`r=11`) | `#D5A47D` | `#121210` `1.5dp` | Раскрытая книга: 2 изогнутых контура страниц + центральный корешок (`strokeWidth=1.8`) |
| `BRILLIANT` | Круг (`r=11`) | `#26C2A3` | `#121210` `1.5dp` | Два параллельных восклицательных знака `!!` (две капсулы + две точки), лёгкий внешний ободок `#5EE7CC` `0.8dp` |
| `GREAT` | Круг (`r=11`) | `#74A9D8` | `#121210` `1.5dp` | Один жирный восклицательный знак `!` (капсула `M12,5 L12,13.5` + круг `r=1.6` на `y=17.5`) |
| `BEST` | Круг (`r=11`) | `#81B64C` | `#121210` `1.5dp` | Пятиконечная звезда (`Path` из 10 вершин, скругление `StrokeJoin.Round`) |
| `EXCELLENT` | Круг (`r=11`) | `#9BC25B` | `#121210` `1.5dp` | Жирная галочка с акцентированной короткой гранью (`M6.5,12.5 L10.2,16.2 L17.5,8.2`, `strokeWidth=2.6`) |
| `GOOD` | Круг (`r=11`) | `#9BB58F` | `#121210` `1.5dp` | Тонкая галочка (`M7,12.5 L10.5,16 L17,9`, `strokeWidth=2.0`) |
| `MISS` | Круг (`r=11`) | `#FF8066` | `#121210` `1.5dp` | Косой крест `X` (`M8,8 L16,16 M16,8 L8,16`, `strokeWidth=2.5`, `StrokeCap.Round`) |
| `INACCURACY` | Круг (`r=11`) | `#F7C631` | `#121210` `1.5dp` | Векторные `?!` (кривой знак `?` слева `x=9` + вертикальный `!` справа `x=16`) |
| `MISTAKE` | Круг (`r=11`) | `#FFA459` | `#121210` `1.5dp` | Один жирный вопросительный знак `?` (дуга + вертикаль + точка `r=1.5`) |
| `BLUNDER` | Круг (`r=11`) | `#FF6E5E` | `#121210` `1.5dp` | Два параллельных вопросительных знака `??` (`x=8.5` и `x=15.5`, утолщённый контур) |

---

### 3.2 Системные иконки (`CatChessIcons`, `ImageVector` `24x24`, stroke `1.8dp`, `StrokeCap.Round`)

| Группа | Имя `ImageVector` | Описание геометрии | Применение |
|--------|-------------------|--------------------|------------|
| Навигация | `NavBack` | Шеврон влево | Возврат на предыдущий экран |
| | `NavHome` | Геометрический домик | Нижняя/боковая навигация: Главная |
| | `NavJournal` | Стопка строк + вертикальный край | Журнал партий |
| | `NavSettings` | Шестигранная шестерёнка | Настройки / Stockfish Pro |
| | `NavMenu` | Три горизонтальных бара | Вторичные действия |
| Партия | `BoardFlip` | Две встречных изогнутых стрелки | Поворот доски |
| | `StepFirst` | Вертикальная черта + треугольник влево | В начало партии (`|<`) |
| | `StepPrev` | Треугольник влево | Предыдущий ход (`<`) |
| | `StepNext` | Треугольник вправо | Следующий ход (`>`) |
| | `StepLast` | Треугольник вправо + черта | В конец партии (`>|`) |
| | `HintBulb` | Стилизованная лампочка (контур) | Запрос подсказки |
| | `UndoMove` | Дуга возврата влево | Отменить ход |
| | `ResignFlag` | Флаг на древке | Сдаться |
| | `DrawOffer` | Две параллельных горизонтальных стрелки | Предложить ничью |
| Анализ | `AnalysisChart` | Ломаная кривая в прямоугольнике | Открыть Game Review / Eval Graph |
| | `ThreatAlert` | Треугольник с `!` (вектор) | Баннер угрозы, кнопка `Threat Arrow` |
| | `SandboxBranch` | Разветвление графа | Вход/выход из ветки анализа |
| | `EngineCpu` | Микросхема с выводами | Настройки Stockfish Pro / индикатор NPS |
| | `ThermalGauge` | Шкала/полукруг с указателем | Индикатор риска нагрева |
| | `MemoryBar` | Прямоугольные блоки RAM | Индикатор использования памяти Hash |
| Скины/ИИ | `PaletteSkin` | Контурный квадрат 2x2 (шахматка) | Менеджер скинов |
| | `SoundPlay` | Динамик + 2 волны | Тест звуков скина |
| | `ImportZip` | Коробка со стрелкой вниз | Импорт `.zip` / PGN |
| | `CacheDb` | Цилиндр базы данных | SQLite-кэш ИИ-тренера |
| | `BotPiece` | Стилизованный конь/силуэт | Выбор бота |

---

### 3.3 SVG-аватар маскота `CatChessCoach` (5 состояний)

Аватар рендерится как `Canvas` / `AnimatedVector` (`viewBox 0 0 48 48`) внутри круглой рамки `40.dp` (или `64.dp` в редакторе профилей). Базовая геометрия:
- **Фон:** круг `#262421` с кольцом состояния (`2.dp`).
- **Голова кота:** симметричный силуэт с двумя треугольными ушами (внутренние треугольники `#3A3733`), нос — маленький перевёрнутый треугольник (`#D5A47D`), 6 коротких усов (`strokeWidth = 1.2`).
- **Выбор палитры кота:** настраивается профилем тренера (базовый «Классический» — `#EDEBE9`, «Рыжий» — `#D5A47D`, «Ночной» — `#5C5852`, «Изумрудный» — `#81B64C`).

| Состояние (`CoachMood`) | Кольцо рамки | Форма глаз | Линия рта / ушей | Дополнительный векторный маркер |
|-------------------------|--------------|------------|------------------|---------------------------------|
| `IDLE` | `#46433E` | Спокойные овалы (`rx=2.5, ry=3.0`) | Нейтральный полукруг | Нет |
| `THINKING` | `#74A9D8` | Сдвиг зрачков влево-вправо (плавный цикл `1.8s`) | Прямая черта | 3 пульсирующие мини-точки справа сверху (`r=1.8`) |
| `HAPPY` | `#81B64C` | Прищуренные дуги вверх (`^ ^` как `Path`) | Улыбка-дуга | Маленькая зелёная звезда (`6x6`) у правого уха |
| `WARNING` | `#F7C631` | Приоткрытые круги, брови чуть сведены | Волна / наклон | Жёлтый ромб с `!` в углу аватара |
| `ALERT` | `#FF6E5E` | Широкие круги с маленькими зрачками | Тревожная дуга вниз, уши слегка прижаты | Красный треугольник с `!` в углу аватара |

---

### 3.4 Автоматический Lint/CI-запрет на Unicode-эмодзи (для Агента 10)

В GitHub Actions (шаг `check-no-emoji` перед сборкой APK) выполняется проверка исходников (`*.kt`, `*.kts`, `*.xml`, `*.json`, `*.md` в `docs/ui/` и ресурсах `res/values*/strings.xml`).

**Regex-правило (Python / PCRE2, режим Unicode):**

```regex
[\x{1F000}-\x{1FAFF}\x{2300}-\x{23FF}\x{2600}-\x{27BF}\x{2B00}-\x{2BFF}\x{FE0F}\x{200D}]
```

Расшифровка диапазонов:
- `U+1F000..U+1FAFF` — все блоки смайликов, пиктограмм, жестов, флагов, шахматных Unicode-символов (`U+2654..U+265F` также покрыт блоком ниже!).
- `U+2300..U+23FF` — технические пиктограммы-часы/песочные часы.
- `U+2600..U+27BF` — разнообразные символы и дингбаты (включая предупреждающие знаки и псевдоиконки, а также растровые Unicode-фигуры шахмат — вместо них строго векторные спрайты!).
- `U+2B00..U+2BFF` — звёзды и жирные стрелки из эмодзи-наборов.
- `U+FE0F` (Variation Selector-16) и `U+200D` (Zero Width Joiner) — маркеры склеенных эмодзи.

**Готовая проверка для GitHub Actions (скрипт `scripts/check_no_emoji.py`):**

```python
import pathlib, re, sys

PATTERN = re.compile(
    r"[\U0001F000-\U0001FAFF\u2300-\u23FF\u2600-\u27BF\u2B00-\u2BFF\uFE0F\u200D]"
)
EXTS = {".kt", ".kts", ".xml", ".json"}
TARGETS = [pathlib.Path("app"), pathlib.Path("core"), pathlib.Path("feature")]

violations = []
for root in TARGETS:
    if not root.exists():
        continue
    for p in root.rglob("*"):
        if p.suffix in EXTS and "build" not in p.parts:
            for lineno, line in enumerate(p.read_text(encoding="utf-8", errors="ignore").splitlines(), 1):
                m = PATTERN.search(line)
                if m:
                    violations.append(f"{p}:{lineno}: U+{ord(m.group(0)):04X}")

if violations:
    print("EMOJI BAN VIOLATION:")
    print("\n".join(violations))
    sys.exit(1)
print("OK: zero emoji characters found.")
```

> **Примечание:** В `docs/` правило допускает типографские символы в описательном Markdown-тексте (но в `06_ui_architecture_and_invariants.md` нет ни одного символа из запрещённого диапазона). Для исходников (`app/`, `core/`, `feature/`) проверка **строгая — exit code 1 при любом совпадении**. В Kotlin-файлах для `BEST`-значка используется только `Canvas`-путь звезды, а не литерал `U+2605`.

---

## 4. Интерактивный компонент доски (`ChessBoardCanvas`)

### 4.1 Слои отрисовки (строгий z-order внутри одного `Canvas`)

Один `Canvas` размером строго `boardSidePx x boardSidePx` (`boardSidePx % 8 == 0`, `sq = boardSidePx / 8f`). Пересчёт позиций фигур выполняется из кэшированного массива из 64 байтов/индексов без аллокаций в `onDraw`.

1. **Слой 0 — Сетка `8x8`:** светлая/тёмная клетка из активного `SkinTheme` (Агент 7). Поддержка `isFlipped` (белые или чёрные снизу).
2. **Слой 1 — Подсветка последнего хода (`lastMoveFrom`, `lastMoveTo`):** полупрозрачный прямоугольник (`BoardLastMoveLight` / `BoardLastMoveDark`).
3. **Слой 2 — Предходы (`premoveQueue`):** отдельная кораллово-красная заливка (`BoardPremoveLight` / `BoardPremoveDark`) с тонкой внутренней рамкой.
4. **Слой 3 — Выбранная клетка (`selectedSquare`) и hover-рамка перетаскивания:** при drag-and-drop под курсором рисуется белая/зелёная внутренняя рамка `3.dp` вокруг целевой клетки (`hoveredSquare`), чтобы игрок точно видел, куда упадёт фигура.
5. **Слой 4 — Шах (`checkSquare`):** `Brush.radialGradient` под королём (центр `BoardCheckCenter` `0.92f` -> `0.5f` -> `0.0f`, радиус `sq * 0.62f`).
6. **Слой 5 — Координаты (`a–h`, `1–8`):** рисуются внутри углов крайних клеток (ранги `1..8` — в левом верхнем углу столбца `0`; вертикали `a..h` — в правом нижнем углу строки `7`). Цвет — контрастный цвет противоположной клетки. Размер шрифта: `sq * 0.19f` (min `9.sp`, max `13.sp`).
7. **Слой 6 — Подсказки легальных ходов:**
   - Пустая целевая клетка: круг в центре радиусом `sq * 0.16f`, цвет `BoardLegalDot`.
   - Занятая клетка (взятие / en passant): полое кольцо радиусом `sq * 0.43f`, `strokeWidth = sq * 0.085f`, цвет `BoardLegalRing`.
8. **Слой 7 — Статические фигуры:** отрисовка из GPU-кэшированного `ImageBitmap`-атласа активного скина (Агент 7). Фигура, которая сейчас перетаскивается или анимируется, в этом слое пропускается.
9. **Слой 8 — Анимированная фигура хода:** интерполяция `Offset` за `120–160 ms`.
10. **Слой 9 — Векторные стрелки:**
    - `Best Move`: `#CC81B64C`
    - `Threat Arrow`: `#CCFF6E5E` (рисуется поверх `MultiPV`, под пользовательскими)
    - `MultiPV 2 / 3`: прозрачность вычисляется из разрыва оценки `deltaCp = abs(pv1Cp - pvKCp)`:
      ```kotlin
      // deltaCp = 0 -> maxAlpha; deltaCp >= 200 -> minAlpha
      val pv2Alpha = (0.75f - (deltaCp / 200f) * 0.30f).coerceIn(0.45f, 0.75f)
      val pv3Alpha = (0.55f - (deltaCp / 250f) * 0.27f).coerceIn(0.28f, 0.55f)
      ```
    - Пользовательские стрелки (долгий тап / правый клик + протяжка): `#D9FFA459` (по умолчанию), альтернативные цвета с модификаторами Shift/Ctrl/Alt на планшете с клавиатурой.
    - **Геометрия стрелки:** для ортогональных/диагональных линий — прямой ствол `strokeWidth = sq * 0.18f` с треугольным наконечником (`0.42f * sq` ширина, `0.38f * sq` длина), отступающим от центра клетки старта на `0.24f * sq`; для хода коня — Г-образный путь с закруглённым углом (`CornerPathEffect` / `quadraticTo`).
    - Если стрелок несколько и они выходят из одной клетки к разным — порядок рисования: `MultiPV 3` -> `MultiPV 2` -> `Best` -> `Threat` -> `User`.
11. **Слой 10 — Бейдж классификации хода:** в правом верхнем углу клетки назначения `lastMoveTo` (в режиме `Game Review` и после анализа хода).
12. **Слой 11 — Перетаскиваемая фигура под пальцем:** масштаб `1.18f`, тень `alpha=0.35f` снизу, **вертикальный offset `-0.60f * sq` вверх** над точкой касания на сенсорных экранах (для мыши/стилуса — offset `0f`), чтобы палец **никогда** не закрывал целевую клетку!

---

### 4.2 Жесты (Tap-to-move, Drag-and-drop, User Arrows, Promotion)

| Жест | Поведение |
|------|-----------|
| **Tap на свою фигуру** | Выделяет клетку, показывает легальные ходы. Повторный tap снимает выделение. |
| **Tap на легальную клетку** | Выполняет ход (или ставит в очередь `premove`, если ход соперника). Плавная анимация `140 ms`. |
| **Drag от своей фигуры** | При сдвиге `> touchSlop` (обычно `8.dp`) фигура «поднимается» с offset `-0.60f * sq` вверх. При отпускании: если центр целевой клетки легален — ход мгновенно фиксируется без повторной анимации с `from`; иначе — пружинный возврат `spring(700f, 0.85f)`. |
| **Долгий тап / Правый клик + протяжка** | Начинает рисование пользовательской стрелки (`UserArrow`) между `startSquare` и `endSquare`. Повторное проведение той же стрелки удаляет её. Одиночный tap по пустой клетке очищает все пользовательские стрелки. |
| **Правый клик / долгий тап на одной клетке** | Переключает кольцевую подсветку клетки. |
| **Превращение пешки (`PromotionOverlay`)** | Отрисовывается **поверх** `ChessBoardCanvas` **внутри границ `BoardSlot`**. Вертикальная колонка из 4 кнопок (`Q`, `R`, `B`, `N`) ровно шириной `sq` и высотой `4 * sq`, привязанная к вертикали превращения (от края доски вглубь). Остальная часть доски затемняется `Scrim` (`alpha = 0.50f`). Тап за пределами колонки отменяет ход. **0 px сдвига layout.** |

---

### 4.3 Плавный `EvalBar` (вертикальный и горизонтальный)

- **Вход:** `eval: EvalDisplayUi` (`winProbWhite: Float` в `[0.0f..1.0f]` из формулы WDL/sigmoid Агента 4, `label: String`, например `+1.42`, `-0.08`, `M4`, `isFlipped: Boolean`, `isMate: Boolean`, `isWhiteAdvantage: Boolean`).
- **Анимация:** `val animatedFill by animateFloatAsState(target = winProbWhite, animationSpec = spring(stiffness = 220f, dampingRatio = 0.88f))`.
- **Отрисовка:**
  - Вертикальный (`14.dp` ширина, `boardSidePx` высота, `RadiusXs = 4.dp`): тёмная база `EvalBlack` (`#2B2825`), поверх снизу (или сверху при `isFlipped`) белая полоса `EvalWhite` (`#EDEBE9`) на высоту `animatedFill * height`. В центре — тонкая риска `0.00` (`#8E8A84`, `1.dp`).
  - Подпись (`+1.4`, `M3`): рисуется **внутри** полосы на краю выигравшей стороны шрифтом `monoEval` (`9–10sp`, `fontFeatureSettings = "tnum"`). Для вертикальной полосы `14.dp` при малом месте подпись `+1.42` дублируется/выносится в фиксированную ячейку `48.dp` в `TopBar` или `OpponentBar`, чтобы цифры никогда не обрезались.
  - Горизонтальный (`height = 14.dp`, `width = boardSidePx`): та же логика по оси X.
- **Матовый режим (`M#`):** `winProbWhite = 1.0f` (если мат ставят белые) или `0.0f` (если чёрные); подпись `M3` / `-M3`.

---

## 5. Спецификация всех 7 экранов

### Общая навигационная схема

- **Портрет:** компактный `NavigationBar` (высота `56.dp`, фон `#262421`, верхняя линия `#3A3733`) на верхнеуровневых экранах (Главная, Журнал, Скины, Настройки). На экранах **Play** и **Game Review** нижний системный бар скрыт, чтобы максимизировать высоту доски и исключить случайные выходы во время партии.
- **Landscape / планшет (`>= 600.dp`):** `NavigationRail` шириной `64.dp` слева.

---

### Экран 1. Главный экран / Быстрый старт (`HomeScreen`)

**Задача:** мгновенный вход в игру, возврат к последней партии или анализу за 1 тап.

```text
+------------------------------------------+
| CatChessCoach                  [SF] [CFG]|  56dp
+------------------------------------------+
| +--------------------------------------+ |
| | ПОСЛЕДНЯЯ ПАРТИЯ                     | |
| | [mini-board]  Вы vs Бот Lvl 5  [1-0] | |
| |    96x96dp    B90 Сицилианская...    | |
| |               Точность: 88.4% (tnum) | |
| |  [Продолжить]       [Открыть Review] | |
| +--------------------------------------+ |
|                                          |
| +--------------------------------------+ |
| | [Primary #81B64C]   Быстрый матч     | |  52dp
| |   Контроль: [3+2] [5+0] [10+0] [Без] | |
| |   Уровень:  [Lvl 1..8 / Персона]     | |
| |   Цвет:     [Белые] [Случайно] [Чёр.]| |
| +--------------------------------------+ |
|                                          |
| +------------------+ +-----------------+ |
| |  Импорт PGN      | |  Game Review    | |
| |  файл / буфер    | |  последней      | |
| +------------------+ +-----------------+ |
|                                          |
| СВОДКА ЗА 7 ДНЕЙ                         |
| Партий: 14  |  Победы: 57%  |  Acc: 84.1 |
+------------------------------------------+
| [Главная] [Журнал] [Скины] [Настройки]   |  56dp
+------------------------------------------+
```

**Ключевые состояния:** пустое состояние (первый запуск без партий — карточка «Последняя партия» заменяется на приветственный блок с векторным `CatAvatar(HAPPY)` и кнопкой «Сыграть первую партию»), состояние быстрой загрузки движка (индикатор готовности Stockfish в правом чипе `[SF]`).

---

### Экран 2. Игровой экран (`PlayScreen`)

- **Контейнер:** `ZeroJumpPlayLayout` (инвариант `0f px`, см. Раздел 2).
- **Слоты:**
  - `TopBar` (`44.dp`): Назад, тип контроля/имя бота, компактный индикатор готовности движка/API, кнопка настроек.
  - `OpeningLineSlot` (`24.dp`): ECO + название дебюта в 1 строку (`ellipsis`). При наличии активной угрозы справа внутри этой же строки появляется компактный красный чип `[!] Угроза`.
  - `CoachBannerSlot` (`68.dp`): `CatAvatar` с настроением (`IDLE`/`THINKING`/`HAPPY`/`WARNING`/`ALERT`), `verticalScroll` + fade edge, кнопка быстрого разворачивания полного диалога в `ModalBottomSheet` (поверх, без сдвига доски!).
  - `OpponentBarSlot` (`48.dp`): аватар/значок бота, имя, рейтинг, иконки-векторы сбитых фигур + разница материала (`+3`, `tnum`), часы (`monoClock`, `tnum`). При `< 10 сек` фон контейнера часов подсвечивается `#4A211E`, текст `#FF6B5E`.
  - `BoardRow`: вертикальный `EvalBar` (`14.dp`, можно скрыть в настройках «Режим без подсказок») + `ChessBoardCanvas` (`boardSide = (raw/8)*8`).
  - `PlayerBarSlot` (`48.dp`): аналогично сопернику.
  - `FlexBelow`: лента сделанных ходов (горизонтальный скролл или 2 колонки в landscape) и при включённом анализе — фиксированные 3 строки `MultiPV`.
  - `BottomActionsSlot` (`56.dp`): `Подсказка`, `Отменить`, `Сдаться / Ничья`, `Поворот`, `Ещё` (открывает `BottomSheet`: копировать FEN/PGN, переключить звук, открыть в Sandbox).
- **Окончание партии:** результат показывается через центрированный диалог поверх `Scrim` (без изменения `BoardSlot`), с кнопками **«Game Review»**, **«Реванш»**, **«На главную»**.

---

### Экран 3. Экран Game Review (`ReviewScreen`)

- **Контейнер:** `ZeroJumpReviewLayout` (инвариант `0f px`, см. Раздел 2).
- **Ключевые компоненты:**
  - `TopBar` (`44.dp`): Назад, заголовок «Анализ», бейдж `Accuracy` (белые/чёрные, `tnum`), кнопка меню/экспорта.
  - `MoveCardSlot` (`76.dp`): бейдж классификации (`MoveClassificationBadge`, `28.dp`), SAN-ход + потеря точности (`-1.85 cp` / `Win% -14%`), горизонтальная строка чипов **SEE-мотивов** (`Вилка`, `Связка`, `Слабый тыл`, `Жертва`), краткий комментарий CatChessCoach (`verticalScroll` + fade edge).
  - `MiniEvalGraphSlot` (`48.dp` фиксированный минимум): интерактивный векторный `Canvas`-график оценки по всей партии:
    - горизонтальная ось — номера полуходов `0..N`;
    - вертикальная ось — сжатая `Win%` (`-100..+100`);
    - плавная заполненная область (белый верх `#EDEBE9` alpha `0.78f`, чёрный низ `#3A3733`);
    - точки-маркеры на `BLUNDER`, `MISTAKE`, `BRILLIANT` цветом их категории;
    - вертикальный курсор текущего хода (поддерживает **scrubbing пальцем** — мгновенная прокрутка позиции по доске!).
  - `MultiPV`-строки (в `flexBelow` на `19.5:9` / `20:9` или отдельная вкладка внутри нижнего слота на `16:9`): ровно 3 фиксированных строки (`24.dp` каждая), тап по строке подсвечивает и временно проигрывает линию в ветке.
  - **Стрелки на доске:** `Best Move` (зелёный), `Threat Arrow` (коралловый — toggle в `BottomNav`), `MultiPV 2/3` с прозрачностью по разрыву `cp`.
  - **Ветка `Sandbox`:** при нажатии кнопки `Sandbox` (или любом легальном ходе по доске в режиме Review) открывается альтернативная ветка: в `OpeningLineSlot` появляется векторный индикатор `[Ветка]`, над `BottomNav` (внутри `MoveCardSlot`) отображается кнопка возврата в главную линию без изменения размера доски.
  - `BottomNav` (`56.dp`): `|<`, `<`, `>` (или `Ключевой момент`), `>|`, `Угроза`, `Sandbox`.

---

### Экран 4. Журнал партий (`JournalScreen`)

Согласован с `:core:data` (Агент 9).

- **Верхняя панель поиска и фильтров:**
  - Поле поиска (`BgRecessed`, высота `40.dp`): поиск по сопернику, ECO, названию дебюта, заметкам.
  - Горизонтальный ряд `FilterChip`: `Все`, `Победы`, `Поражения`, `Ничьи`, `С анализом`, `Блиц`, `Рапид`, `Импорт PGN`.
- **Сводка прогресса (сворачиваемая карточка, т.к. здесь нет доски):**
  - 4 компактные KPI-ячейки (`tnum`): `Партий`, `Винрейт`, `Сред. Accuracy`, `Зевков/партию`.
  - Векторный спарклайн точности за последние 20 партий (`Canvas`, `#81B64C`).
- **Адаптивный список:**
  - **Телефон (портрет):** карточки в `LazyColumn` (дата, белые/чёрные, итог `1-0`/`0-1`/`1/2`, ECO + дебют, мини-бейджи числа `!!` / `??`, `Accuracy`, кнопка быстрого входа в Review).
  - **Планшет (landscape `>= 840.dp`):** табличный вид с фиксированными колонками (`Дата`, `Игроки`, `Результат`, `Контроль`, `Дебют`, `Точность`, `Действия`).
- **Действия:** свайп или контекстное меню — «Открыть Review», «Экспорт PGN», «Удалить» (с `Snackbar` и отменой `Undo`).

---

### Экран 5. Мастер **Stockfish Pro** (`StockfishProScreen`)

Согласован с `:core:engine` (Агент 2).

- **Шапка с автодетектом железа:** чипы (`CPU cores`, `ARMv8 / dotprod / i8mm`, `Total RAM`, `NNUE status`), всё `monoMetric` (`tnum`).
- **5 карточек-пресетов** (горизонтальный скролл или сетка 2+3):
  1. `Эконом` (батарея, минимальный нагрев)
  2. `Сбалансированный` (рекомендовано для телефона)
  3. `Турнирный` (глубокий анализ)
  4. `Максимум` (предел железа, предупреждение о нагреве)
  5. `Пользовательский` (активируется автоматически при сдвиге любого ползунка)
- **Индикаторы ресурсов (липкая панель сверху):**
  - Полоса `RAM Hash` (зелёная `< 45%` свободной RAM, жёлтая `45–70%`, красная `> 70%`).
  - Индикатор **риска нагрева** (`Низкий` / `Средний` / `Высокий`) с векторным `ThermalGauge` и подсказкой (например: «Рекомендуется снизить `Threads` с 6 до 4»).
- **Ручные ползунки** (каждый с кратким описанием влияния, текущим значением `tnum` и кнопкой сброса к значению пресета):
  - `Threads` (`1..maxCores`)
  - `Hash (MB)` (степени двойки `16..maxSafeMb`)
  - `MultiPV` (`1..5`)
  - `Skill Level` (`0..20`) / `UCI_LimitStrength` + `UCI_Elo` (`1320..3190`)
  - `Move Overhead (ms)` (`10..2000`)
  - `Contempt` / `Syzygy Path` (выбор директории таблиц + статус загрузки)
  - `Use NNUE` (переключатель)
- **Нижняя панель действий:** `Бенчмарк (5 сек)` (выводит `NPS` и `depth` в `monoMetric`) и `Применить`.

---

### Экран 6. Менеджер скинов (`SkinManagerScreen`)

Согласован с `:core:skins` (Агент 7).

- **Живой предпросмотр мини-доски (`4x4` или полная `8x8` квадратная мини-доска `240.dp`):**
  - Отображает реальный рендер `ChessBoardCanvas` с текущим выбранным скином фигур, доски, стрелкой `Best Move` и одним `MoveClassificationBadge`.
  - Под доской — переключатели быстрого теста: `Обычный ход`, `Взятие`, `Шах`, `Последний ход`.
- **Панель тестирования звуков (`SoundPool`):**
  - Ряд компактных кнопок с векторным `SoundPlay`: `Ход`, `Взятие`, `Шах`, `Рокировка`, `Конец`, `Громкость` (ползунок).
- **Секции выбора (вкладки):** `Доска`, `Фигуры`, `Звуки`, `Пакеты целиком`.
- **Импорт:** кнопка `Импорт .zip / папки` (системный `ActivityResultContracts.OpenDocument` / `OpenDocumentTree`). Отображается прогресс валидации манифеста (Chess.com / Lichess / custom), ошибки валидации (отсутствующие SVG/аудио) выводятся явным списком в карточке `StatusDanger`.
- **Управление кэшем скинов:** индикатор занятого места (`МБ`, `tnum`) и кнопка «Очистить кэш превью».

---

### Экран 7. Менеджер профилей ИИ-тренера (`AiCoachSettingsScreen`)

Согласован с `:core:ai` (Агент 8).

- **Список профилей** (карточки с `CatAvatar`, именем, тоном, глубиной объяснений, радио-выбором активного профиля): встроенные пресеты (например: «Кот-гроссмейстер», «Дружелюбный наставник», «Жёсткий тактик») + пользовательские профили, кнопка `+ Создать профиль`.
- **Редактор профиля (`ModalBottomSheet` или отдельный подэкран):**
  - Выбор векторного аватара `CatAvatar` (палитра окраса + предпросмотр 5 состояний `IDLE..ALERT`!).
  - Поля: `Название`, `Тон общения` (сегментированный выбор: `Поддерживающий`, `Строгий`, `Академический`, `Лаконичный`), `Глубина объяснений` (`Новичок`, `Любитель`, `Клубный`, `Мастер`), `Системный промпт` (многострочное `OutlinedTextField` на `BgRecessed` с кнопкой «Сбросить на базовый»).
  - Предупреждение в редакторе: автопроверка на запрещённые символы эмодзи в шаблонах промптов/ответов.
- **Секция API-цепочки и фолбэка:**
  - Упорядоченный список моделей (Gemini primary -> fallback 1 -> fallback 2 -> **офлайн-режим по SQLite**), переключатель активности, индикатор статуса ключа (`Настроен` / `Отсутствует` / `Rate limit`), безопасный ввод API-ключа (маскированный, хранение в `EncryptedSharedPreferences` / Android Keystore — контракт Агента 8).
  - Кнопка `Проверить соединение` (таймаут + latency в `ms`, `tnum`).
- **Секция локального кэша SQLite:**
  - Метрики (`Записей`, `Hit rate %`, `Размер МБ`, все с `tnum`).
  - Переключатель `Строго офлайн (только кэш)`, кнопки `Экспорт`, `Очистить устаревшие`.

---

## 6. Kotlin UI-State контракты (`@Immutable`)

Все контракты размещаются в `ru.chezok.catchess.core.ui.state`. Коллекции передаются через `ImmutableList` / `ImmutableSet` / `ImmutableMap` (`kotlinx.collections.immutable`), чтобы гарантировать `Strong Skipping` и полное отсутствие ложных рекомпозиций `ChessBoardCanvas`.

```kotlin
package ru.chezok.catchess.core.ui.state

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf

enum class MoveClass {
    BOOK, BRILLIANT, GREAT, BEST, EXCELLENT, GOOD, MISS, INACCURACY, MISTAKE, BLUNDER
}

enum class CoachMood {
    IDLE, THINKING, HAPPY, WARNING, ALERT
}

enum class ArrowKind {
    BEST_MOVE, THREAT, PV2, PV3, USER
}

@Immutable
data class ArrowUi(
    val fromSquare: Int,       // 0..63 (a1 = 0, h8 = 63)
    val toSquare: Int,
    val kind: ArrowKind,
    val alphaOverride: Float? = null,
)

@Immutable
data class ClassificationBadgeUi(
    val square: Int,
    val moveClass: MoveClass,
)

@Immutable
data class EvalDisplayUi(
    val winProbWhite: Float = 0.5f, // 0.0f..1.0f
    val formattedScore: String = "0.00",
    val isMate: Boolean = false,
    val isWhiteAdvantage: Boolean = true,
)

@Immutable
data class BoardStateUi(
    val fen: String,
    val squares: ImmutableList<Byte>,         // 64 элемента (тип + цвет фигуры, 0 = пусто)
    val isFlipped: Boolean = false,
    val selectedSquare: Int? = null,
    val legalTargets: ImmutableSet<Int> = persistentSetOf(),
    val lastMoveFrom: Int? = null,
    val lastMoveTo: Int? = null,
    val checkSquare: Int? = null,
    val premoveSquares: ImmutableList<Int> = persistentListOf(),
    val arrows: ImmutableList<ArrowUi> = persistentListOf(),
    val userHighlightedSquares: ImmutableSet<Int> = persistentSetOf(),
    val badge: ClassificationBadgeUi? = null,
    val lastAnimatedMoveFrom: Int? = null,
    val lastAnimatedMoveTo: Int? = null,
    val animateToken: Long = 0L,
)

@Immutable
data class PlayerBarUi(
    val name: String,
    val ratingLabel: String,
    val isWhite: Boolean,
    val clockFormatted: String,               // "04:58" или "00:08.4"
    val isLowTime: Boolean = false,
    val isActiveTurn: Boolean = false,
    val capturedPieces: ImmutableList<Byte> = persistentListOf(),
    val materialAdvantage: Int = 0,           // +3, 0, -2
    val accuracyLabel: String? = null,        // "89.4%" в Review
)

@Immutable
data class ThreatBannerUi(
    val label: String,
    val targetSquare: String,
)

@Immutable
data class MultiPvLineUi(
    val rank: Int,                            // 1..3
    val scoreFormatted: String,               // "+0.48" или "M3"
    val depth: Int,
    val sanPreview: String,                   // "d4 exd4 cxd4 Bb6"
    val cpDeltaFromBest: Int,                 // 0 для rank=1
)

@Immutable
data class PromotionRequestUi(
    val file: Int,                            // 0..7
    val isWhite: Boolean,
)

@Immutable
data class CoachBannerUi(
    val mood: CoachMood = CoachMood.IDLE,
    val message: String = "",
    val isStreaming: Boolean = false,
    val isFromCache: Boolean = false,
    val threatBanner: ThreatBannerUi? = null,
)

@Immutable
data class PlayUiState(
    val board: BoardStateUi,
    val eval: EvalDisplayUi = EvalDisplayUi(),
    val showEvalBar: Boolean = true,
    val isHorizontalEvalBar: Boolean = false,
    val opponent: PlayerBarUi,
    val player: PlayerBarUi,
    val openingText: String = "",             // 1 строка, ellipsis
    val coach: CoachBannerUi = CoachBannerUi(),
    val multiPvLines: ImmutableList<MultiPvLineUi> = persistentListOf(),
    val moveHistorySan: ImmutableList<String> = persistentListOf(),
    val promotionRequest: PromotionRequestUi? = null,
    val isEngineReady: Boolean = false,
    val gameOverDialog: GameOverUi? = null,
)

@Immutable
data class GameOverUi(
    val title: String,                        // "Победа белых" / "Ничья"
    val reason: String,                       // "Мат" / "Цейтнот" / "Пат"
    val resultPgn: String,                    // "1-0" / "0-1" / "1/2-1/2"
)

@Immutable
data class EvalGraphPointUi(
    val plyIndex: Int,
    val winProbWhite: Float,
    val moveClass: MoveClass?,
)

@Immutable
data class SeeMotifChipUi(
    val id: String,
    val label: String,                        // "Вилка", "Связка", "Жертва"
    val isCritical: Boolean = false,
)

@Immutable
data class ReviewUiState(
    val board: BoardStateUi,
    val eval: EvalDisplayUi,
    val opponent: PlayerBarUi,
    val player: PlayerBarUi,
    val openingText: String = "",
    val currentPly: Int = 0,
    val totalPlies: Int = 0,
    val currentMoveSan: String = "",
    val currentMoveClass: MoveClass? = null,
    val cpLossFormatted: String = "",
    val seeMotifs: ImmutableList<SeeMotifChipUi> = persistentListOf(),
    val coach: CoachBannerUi = CoachBannerUi(),
    val multiPvLines: ImmutableList<MultiPvLineUi> = persistentListOf(),
    val evalGraph: ImmutableList<EvalGraphPointUi> = persistentListOf(),
    val showThreatArrow: Boolean = true,
    val isSandboxBranch: Boolean = false,
    val compactReviewTab: ReviewTab = ReviewTab.MOVE,
)

enum class ReviewTab { MOVE, MULTI_PV, EVAL_GRAPH }

@Immutable
data class HomeUiState(
    val latestGame: JournalGameSummaryUi? = null,
    val selectedTimeControl: String = "5+0",
    val selectedBotLevel: Int = 4,
    val selectedColorSide: String = "AUTO",
    val weeklyGamesCount: Int = 0,
    val weeklyWinRatePercent: Float = 0f,
    val weeklyAvgAccuracy: Float = 0f,
    val isEngineReady: Boolean = false,
)

@Immutable
data class JournalGameSummaryUi(
    val id: Long,
    val dateFormatted: String,
    val whiteName: String,
    val blackName: String,
    val resultPgn: String,
    val ecoAndOpening: String,
    val timeControl: String,
    val accuracyFormatted: String?,
    val classCounts: ImmutableMap<MoveClass, Int> = persistentMapOf(),
    val thumbnailFen: String,
)

@Immutable
data class JournalUiState(
    val searchQuery: String = "",
    val activeFilter: String = "ALL",
    val games: ImmutableList<JournalGameSummaryUi> = persistentListOf(),
    val accuracyTrend: ImmutableList<Float> = persistentListOf(),
    val totalGames: Int = 0,
    val winRatePercent: Float = 0f,
    val avgAccuracy: Float = 0f,
    val blundersPerGame: Float = 0f,
)

@Immutable
data class StockfishProUiState(
    val cpuCores: Int,
    val isaFlags: String,                     // "armv8-a dotprod i8mm"
    val totalRamMb: Int,
    val activePresetId: String,
    val threads: Int,
    val hashMb: Int,
    val multiPv: Int,
    val skillLevel: Int,
    val limitStrength: Boolean,
    val uciElo: Int,
    val moveOverheadMs: Int,
    val useNnue: Boolean,
    val syzygyStatus: String,
    val ramUsageFraction: Float,
    val thermalRiskLevel: String,             // "LOW" / "MEDIUM" / "HIGH"
    val benchmarkNpsFormatted: String? = null,
    val isBenchmarkRunning: Boolean = false,
)

@Immutable
data class SkinItemUi(
    val id: String,
    val name: String,
    val sourceFormat: String,                 // "CHESSCOM" / "LICHESS" / "CUSTOM"
    val isSelected: Boolean,
)

@Immutable
data class SkinManagerUiState(
    val previewBoard: BoardStateUi,
    val boardSkins: ImmutableList<SkinItemUi> = persistentListOf(),
    val pieceSets: ImmutableList<SkinItemUi> = persistentListOf(),
    val soundPacks: ImmutableList<SkinItemUi> = persistentListOf(),
    val soundVolume: Float = 0.8f,
    val cacheSizeMbFormatted: String = "0.0 MB",
    val importError: String? = null,
    val isImporting: Boolean = false,
)

@Immutable
data class CoachProfileItemUi(
    val id: String,
    val name: String,
    val tone: String,
    val explanationDepth: String,
    val avatarPaletteId: String,
    val systemPrompt: String,
    val isActive: Boolean,
    val isBuiltIn: Boolean,
)

@Immutable
data class ApiChainStepUi(
    val modelId: String,
    val displayName: String,
    val status: String,                       // "OK" / "NO_KEY" / "RATE_LIMIT" / "OFFLINE"
    val isEnabled: Boolean,
    val lastLatencyMs: Int? = null,
)

@Immutable
data class AiCoachSettingsUiState(
    val profiles: ImmutableList<CoachProfileItemUi> = persistentListOf(),
    val apiChain: ImmutableList<ApiChainStepUi> = persistentListOf(),
    val offlineOnly: Boolean = false,
    val cacheEntriesCount: Int = 0,
    val cacheHitRatePercent: Float = 0f,
    val cacheSizeMbFormatted: String = "0.0 MB",
    val hasApiKey: Boolean = false,
    val connectionCheckMessage: String? = null,
)
```

---

## 7. Чек-лист приёмки UI-архитектуры (Quality Gate 1–3)

- [x] Тёмная палитра уровня Chess.com полностью определена с проверкой WCAG 2.1 AA (`>= 4.5:1`) на всех фонах (`#121210` / `#161512` / `#262421` / `#312E2B`).
- [x] `OnAccent = #121210` зафиксирован для `#81B64C` (`7.80:1`).
- [x] Все 10 категорий классификации (`BOOK`..`BLUNDER`) имеют проверенные контрастные пары (минимум `4.91:1` на `#312E2B` и `6.83:1` для глифа на бейдже).
- [x] Типографика включает `fontFeatureSettings = "tnum"` для часов, `cp`/`M#`, точности и метрик движка.
- [x] `ZeroJumpPlayLayout` и `ZeroJumpReviewLayout` вычисляют `boardSide` (`(raw / 8) * 8`) до измерения динамических слотов; запрещён `AnimatedVisibility` без резерва над доской.
- [x] Спецификация `ZeroJumpBoardTest` требует `0f px` допуск на `boundsInRoot()` по всем мутациям.
- [x] Полностью описаны 100% векторные значки классификации, системные `ImageVector`, 5 состояний `CatAvatar` и CI regex-запрет на эмодзи.
- [x] Описаны все 12 слоёв `ChessBoardCanvas`, drag-offset `-0.60f * sq`, `PromotionOverlay` внутри границ доски, векторные стрелки и плавный `EvalBar`.
- [x] Специфицированы все 7 экранов приложения и `@Immutable` UI-state контракты.
