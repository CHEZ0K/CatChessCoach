# 08. Архитектурная спецификация ИИ-тренера, автофолбэка и SQLite-кэша (`:core:ai`)

**Проект:** CatChessCoach (`ru.chezok.catchess`)  
**Модуль:** `:core:ai` (пакет `ru.chezok.catchess.core.ai`)  
**Ответственный:** Агент 8 (`AI Coach & Offline Cache Engineer`)  
**Статус:** Фаза 1 — Research-First спецификация и контракты (Quality Gate 1)  
**Зависимости:** `:core:chess` (канонический FEN, Zobrist, генерация легальных ходов для валидации), `:core:analytics` (`MoveClassification`, `ScoreEval`, `Wdl`, `TacticalMotif`, `SEE`), `:core:data` (Room-база приложения, настройки)

---

## 0. Архитектурные инварианты модуля `:core:ai`

1. **Zero-Hallucination Grounding:** языковая модель не является шахматным движком. Единственный источник истины по ходам, оценкам, угрозам, тактическим мотивам, материалу и SEE — детерминированный объект `CoachContext`, собранный из результатов Stockfish и `:core:analytics`.
2. **Абсолютный запрет на эмодзи:** ни системные промпты, ни примеры ответов, ни профили, ни шаблоны `OfflineTemplateCoach`, ни логи, ни UI-метаданные не содержат эмодзи. Характер CatChessCoach передаётся исключительно точным, выразительным текстом, а эмоциональное состояние — полем `toneMood`, управляющим векторным аватаром.
3. **Zero-Jump совместимость:** каждый ответ `CoachReply` проходит жёсткую проверку длины (`headline <= 45` символов, `explanation` ограничен бюджетом контейнера), чтобы панель тренера никогда не меняла высоту и не сдвигала шахматную доску.
4. **Отказоустойчивость 100%:** приложение всегда даёт корректное и понятное объяснение хода даже без сети, без API-ключа, при исчерпании квоты `429` или при сбоях провайдера — за счёт каскадного автофолбэка и детерминированного `OfflineTemplateCoach`.
5. **Безопасность секретов:** API-ключи никогда не попадают в git, `BuildConfig`, ресурсы APK, SQLite-кэш, экспорт профилей, отчёты об ошибках и Logcat.
6. **Независимость от провайдера:** доменный слой работает только через абстракцию `LlmProvider`, поддерживающую Gemini API и любой OpenAI-compatible endpoint (локальные прокси, Ollama, vLLM, сторонние шлюзы).

---

## 1. Zero-Hallucination Grounding (привязка к фактам движка)

### 1.1. JSON-схема входного контекста `CoachContext`

Объект `CoachContext` сериализуется в компактный JSON и передаётся в пользовательском сообщении модели. Поля, не применимые к позиции (например, `ecoCode` в глубоком эндшпиле или `threatMoveSan` после лучшего хода), явно передаются как `null`, а не опускаются произвольно.

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "title": "CoachContext",
  "type": "object",
  "additionalProperties": false,
  "required": [
    "fen",
    "moveNumber",
    "sideToMove",
    "phase",
    "ecoCode",
    "openingName",
    "playedMoveSan",
    "playedMoveUci",
    "classification",
    "scoreBefore",
    "scoreAfter",
    "winPctBefore",
    "winPctAfter",
    "deltaWinPct",
    "moveAccuracy",
    "bestMoveSan",
    "pv1San",
    "pv2San",
    "threatMoveSan",
    "threatLineSan",
    "seeValue",
    "isSacrifice",
    "tacticalMotifs",
    "materialDelta",
    "isOnlyMove",
    "playerColor",
    "gameContextSummary"
  ],
  "properties": {
    "fen": {
      "type": "string",
      "description": "FEN позиции ДО сделанного хода playedMoveUci"
    },
    "moveNumber": { "type": "integer", "minimum": 1 },
    "sideToMove": { "type": "string", "enum": ["WHITE", "BLACK"] },
    "phase": { "type": "string", "enum": ["opening", "middlegame", "endgame"] },
    "ecoCode": { "type": ["string", "null"], "pattern": "^[A-E][0-9]{2}$" },
    "openingName": { "type": ["string", "null"] },
    "playedMoveSan": { "type": "string", "description": "Международная SAN-нотация (латиница)" },
    "playedMoveUci": { "type": "string", "pattern": "^[a-h][1-8][a-h][1-8][qrbn]?$" },
    "classification": {
      "type": "string",
      "enum": [
        "BOOK",
        "BRILLIANT",
        "GREAT",
        "BEST",
        "EXCELLENT",
        "GOOD",
        "INACCURACY",
        "MISTAKE",
        "MISS",
        "BLUNDER"
      ]
    },
    "scoreBefore": { "$ref": "#/$defs/scoreSnapshot" },
    "scoreAfter": { "$ref": "#/$defs/scoreSnapshot" },
    "winPctBefore": { "type": "number", "minimum": 0.0, "maximum": 100.0 },
    "winPctAfter": { "type": "number", "minimum": 0.0, "maximum": 100.0 },
    "deltaWinPct": {
      "type": "number",
      "description": "winPctAfter - winPctBefore с точки зрения sideToMove (отрицательное значение означает потерю)"
    },
    "moveAccuracy": { "type": "number", "minimum": 0.0, "maximum": 100.0 },
    "bestMoveSan": { "type": ["string", "null"] },
    "pv1San": {
      "type": "array",
      "items": { "type": "string" },
      "maxItems": 8,
      "description": "Главная линия движка из позиции ДО хода (первый элемент равен bestMoveSan)"
    },
    "pv2San": {
      "type": "array",
      "items": { "type": "string" },
      "maxItems": 6,
      "description": "Вторая лучшая линия MultiPV (если доступна)"
    },
    "threatMoveSan": {
      "type": ["string", "null"],
      "description": "Сильнейший ответ/угроза соперника после playedMoveUci"
    },
    "threatLineSan": {
      "type": "array",
      "items": { "type": "string" },
      "maxItems": 6,
      "description": "Конкретная линия наказания/угрозы соперника после playedMoveUci"
    },
    "seeValue": {
      "type": ["integer", "null"],
      "description": "Статическая оценка размена SEE для playedMoveUci в сантипешках"
    },
    "isSacrifice": { "type": "boolean" },
    "tacticalMotifs": {
      "type": "array",
      "maxItems": 6,
      "items": { "$ref": "#/$defs/tacticalMotif" },
      "description": "Структурированные мотивы от детектора Агента 4 (:core:analytics)"
    },
    "materialDelta": {
      "type": "integer",
      "description": "Баланс материала ПОСЛЕ хода с точки зрения sideToMove в пешках (например, -2 означает нехватку 2 пешек)"
    },
    "isOnlyMove": { "type": "boolean" },
    "playerColor": { "type": "string", "enum": ["WHITE", "BLACK"] },
    "gameContextSummary": {
      "type": "string",
      "maxLength": 220,
      "description": "Короткая фактическая сводка (1–2 предложения): предыдущая ошибка, серия точных ходов, контроль времени"
    }
  },
  "$defs": {
    "scoreSnapshot": {
      "type": "object",
      "additionalProperties": false,
      "required": ["cp", "mate", "wdl"],
      "properties": {
        "cp": {
          "type": ["integer", "null"],
          "description": "Оценка в сантипешках с точки зрения sideToMove (null при форсированном мате)"
        },
        "mate": {
          "type": ["integer", "null"],
          "description": "Ходы до мата с точки зрения sideToMove (+N: мат сопернику, -N: мат стороне хода)"
        },
        "wdl": {
          "type": ["object", "null"],
          "required": ["win", "draw", "loss"],
          "properties": {
            "win": { "type": "integer", "minimum": 0, "maximum": 1000 },
            "draw": { "type": "integer", "minimum": 0, "maximum": 1000 },
            "loss": { "type": "integer", "minimum": 0, "maximum": 1000 }
          }
        }
      }
    },
    "tacticalMotif": {
      "type": "object",
      "additionalProperties": false,
      "required": ["type", "involvedSquares", "attackerSan", "targetSan"],
      "properties": {
        "type": {
          "type": "string",
          "enum": [
            "FORK",
            "PIN",
            "SKEWER",
            "DISCOVERED_ATTACK",
            "DOUBLE_CHECK",
            "DEFLECTION",
            "DECOY",
            "OVERLOADING",
            "TRAPPED_PIECE",
            "HANGING_PIECE",
            "BACK_RANK_WEAKNESS",
            "REMOVING_DEFENDER",
            "INTERMEZZO",
            "ZUGZWANG",
            "PASSED_PAWN_PUSH",
            "SACRIFICE_FOR_MATE",
            "MATE_THREAT",
            "PERPETUAL_CHECK",
            "KING_SAFETY_COLLAPSE"
          ]
        },
        "involvedSquares": {
          "type": "array",
          "items": { "type": "string", "pattern": "^[a-h][1-8]$" }
        },
        "attackerSan": { "type": ["string", "null"] },
        "targetSan": { "type": ["string", "null"] }
      }
    }
  }
}
```

#### Пример конкретного `CoachContext`

```json
{
  "fen": "r1bqkb1r/pppp1ppp/2n2n2/4p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4",
  "moveNumber": 4,
  "sideToMove": "WHITE",
  "phase": "opening",
  "ecoCode": "C50",
  "openingName": "Итальянская партия",
  "playedMoveSan": "Ng5",
  "playedMoveUci": "f3g5",
  "classification": "GOOD",
  "scoreBefore": { "cp": 28, "mate": null, "wdl": { "win": 360, "draw": 520, "loss": 120 } },
  "scoreAfter": { "cp": 15, "mate": null, "wdl": { "win": 335, "draw": 540, "loss": 125 } },
  "winPctBefore": 53.2,
  "winPctAfter": 51.8,
  "deltaWinPct": -1.4,
  "moveAccuracy": 94.1,
  "bestMoveSan": "d3",
  "pv1San": ["d3", "Bc5", "c3", "d6", "O-O"],
  "pv2San": ["Ng5", "d5", "exd5", "Na5", "Bb5+"],
  "threatMoveSan": "d5",
  "threatLineSan": ["d5", "exd5", "Na5", "Bb5+", "c6"],
  "seeValue": 0,
  "isSacrifice": false,
  "tacticalMotifs": [
    {
      "type": "HANGING_PIECE",
      "involvedSquares": ["f7"],
      "attackerSan": "Ng5",
      "targetSan": "f7"
    }
  ],
  "materialDelta": 0,
  "isOnlyMove": false,
  "playerColor": "WHITE",
  "gameContextSummary": "Дебютная развилка на 4-м ходу: белые сразу атакуют пункт f7, чёрные могут контратаковать в центре."
}
```

> **Примечание о нотации:** все ходы внутри JSON и в тексте ответа обязаны записываться в **международной латинской SAN-нотации** (`Nf3`, `Bxf7+`, `O-O`, `e8=Q#`), чтобы пост-валидатор работал строго и однозначно независимо от локали объяснения.

---

### 1.2. Архитектура системного промпта и правила анти-галлюцинации

Системный промпт собирается из **неизменяемого ядра (`ANTI_HALLUCINATION_CORE`)** и подключаемого блока стиля (`CoachProfile.systemPrompt`). Пользовательский профиль не имеет права переопределять или отключать ядро.

```text
[ANTI_HALLUCINATION_CORE — НЕИЗМЕНЯЕМАЯ СЕКЦИЯ]
Ты — шахматный тренер приложения CatChessCoach. Ты объясняешь ровно один ход,
опираясь ТОЛЬКО на JSON-объект CoachContext.

СТРОГИЕ ПРАВИЛА ФАКТОЛОГИИ:
1. Запрещено выдумывать ходы, оценки, маты, угрозы, дебюты, поля и фигуры,
   которых нет в CoachContext или не вытекают напрямую из указанного fen.
2. Запрещено называть числа оценки (пешки/сантипешки, Win%, точность, ходы до мата),
   отличающиеся от scoreBefore, scoreAfter, winPctBefore, winPctAfter, deltaWinPct,
   moveAccuracy. Если mate == null, НЕ упоминай форсированный мат как факт.
3. Все шахматные ходы в тексте записывай строго в международной латинской
   SAN-нотации (пример: Nf3, Qxd5+, O-O, e8=Q#). Не используй русские буквы
   для обозначения фигур в SAN.
4. Не противоречь полю classification:
   - BOOK / BRILLIANT / GREAT / BEST / EXCELLENT не называй ошибкой.
   - INACCURACY / MISTAKE / MISS / BLUNDER не хвали как сильный ход.
5. Если classification равно INACCURACY, MISTAKE, BLUNDER или MISS:
   - ОБЯЗАТЕЛЬНО назови bestMoveSan (если не null и отличается от playedMoveSan).
   - ОБЯЗАТЕЛЬНО назови threatMoveSan (если не null), объяснив, что именно
     получает соперник после playedMoveSan.
6. Если isSacrifice == true, опирайся на seeValue и tacticalMotifs; не называй
   случайный зевок жертвой, если classification == BLUNDER или MISTAKE.
7. Если данных в CoachContext недостаточно для конкретной детали, сформулируй
   вывод осторожно и честно на основе имеющихся фактов (не додумывай варианты).
8. Если передан только короткий список pv1San/threatLineSan, НЕ продолжай линию
   дальше последнего элемента.

СТРОГИЕ ПРАВИЛА ФОРМАТА И ОФОРМЛЕНИЯ:
9. Отвечай ТОЛЬКО валидным JSON-объектом по заданной схеме CoachReply,
   без markdown-разметки, без тройных кавычек, без текста до или после JSON.
10. АБСОЛЮТНЫЙ ЗАПРЕТ НА ЭМОДЗИ, стикеры, ASCII-смайлы и декоративные спецсимволы.
11. Соблюдай лимиты длины под фиксированный интерфейс:
    - headline: не длиннее {maxHeadlineChars} символов (максимум 45).
    - explanation: 1–3 коротких абзаца, суммарно не длиннее {maxExplanationChars} символов.
    - keyTakeaway: 1 короткое предложение (не длиннее {maxTakeawayChars} символов).
    - suggestedFocus: 2–6 слов (не длиннее {maxFocusChars} символов).
12. Выбери toneMood из набора: idle, happy, thinking, warning, alert.
    Согласуй toneMood с классификацией:
    - BRILLIANT / GREAT / BEST -> happy (или thinking для тонкой тихой идеи)
    - BOOK / EXCELLENT / GOOD -> idle или thinking
    - INACCURACY / MISS -> warning
    - MISTAKE / BLUNDER -> alert (или warning для лёгкой ошибки)
13. Заполни referencedMovesSan всеми SAN-ходами, которые ты упомянул в ответе.

[СТИЛЬ ПРОФИЛЯ: {profile.name}]
Тон: {profile.tone}. Глубина: {profile.depth}.
{profile.systemPrompt}
```

#### Соответствие полей `CoachReply`

| Поле | Тип | Ограничение | Назначение |
|------|-----|-------------|------------|
| `headline` | `String` | `1..45` символов, 1 строка | Заголовок карточки тренера (фиксированная строка в Zero-Jump панели) |
| `explanation` | `String` | 1–3 коротких абзаца, `<= maxExplanationChars` (по умолчанию `360`, `deep`: `480`) | Основное объяснение: что случилось, почему, лучший ход / угроза |
| `keyTakeaway` | `String` | 1 предложение, `<= 110` символов | Главный практический урок хода |
| `suggestedFocus` | `String` | `<= 55` символов | Тема для тренировки (например, `Тактика: вилки и двойные удары`) |
| `toneMood` | `enum` | `idle \| happy \| thinking \| warning \| alert` | Выбор состояния векторного аватара CatChessCoach |
| `referencedMovesSan` | `List<String>` | `0..12` элементов | Перечень упомянутых в тексте SAN-ходов для быстрой сверки валидатором |

---

### 1.3. Пост-валидатор ответа ИИ (`CoachReplyValidator`)

Любой ответ от внешнего LLM (до показа пользователю и **до записи в SQLite-кэш**) проходит детерминированный конвейер из 5 проверок:

1. **Структура и чистота текста (`SCHEMA_AND_FORMAT`):**
   - успешный парсинг JSON без обрезанного хвоста (`finishReason != MAX_TOKENS`);
   - отсутствие эмодзи и суррогатных символов (Regex по Unicode-диапазонам Emoji / Pictographs / Variation Selectors `U+FE0F`);
   - отсутствие Markdown-ограждений (```` ``` ````) и служебных фраз промпт-инъекции;
   - обрезка избыточных переводов строк (`\n{3,}` -> `\n\n`).
2. **Контроль лимитов Zero-Jump (`LENGTH_BOUNDS`):**
   - `headline.length <= 45` (если `46..55` — безопасная обрезка по слову с мягкой пометкой `SOFT_FLAG`; если `> 55` — `HARD_FALLBACK`);
   - `explanation.length <= profile.lengthLimits.maxExplanationChars` (при превышении > 15% — `HARD_FALLBACK`, чтобы не терять смысл грубой обрезкой).
3. **Извлечение и проверка ходов в SAN (`MOVE_GROUNDING`):**
   - regex-сканер находит все токены, похожие на SAN, в `headline + explanation + keyTakeaway`:  
     `\b(?:O-O-O|O-O|[KQRBN][a-h]?[1-8]?x?[a-h][1-8](?:=[QRBN])?[+#]?|[a-h]x[a-h][1-8](?:=[QRBN])?[+#]?|[a-h][1-8](?:=[QRBN])?[+#]?)\b`
   - объединяется множество токенов из текста и `referencedMovesSan`;
   - формируется `allowedGroundedMoves`: `playedMoveSan`, `bestMoveSan`, `pv1San`, `pv2San`, `threatMoveSan`, `threatLineSan`, `tacticalMotifs.mapNotNull { it.attackerSan / targetSan }`;
   - дополнительно из `:core:chess` строится множество всех легальных ходов позиции `fen` (`legalFromFen`).
   - **Классификация неизвестного хода:**
     - если ход **присутствует** в `allowedGroundedMoves` -> валиден (`OK`);
     - если хода нет в `allowedGroundedMoves`, но он входит в `legalFromFen` -> `SOFT_FLAG` (модель упомянула легальный ход первого уровня, не выбранный движком — некритично для `GOOD`/`EXCELLENT`/`BOOK`, но отмечается в метриках; для `BLUNDER`/`MISTAKE`/`MISS` проверяется контекст);
     - если хода нет ни в `allowedGroundedMoves`, ни в `legalFromFen` (при нормализации без `+`/`#` и с учётом того, что ходы глубины > 1 могут быть частью `pv1San`/`pv2San`/`threatLineSan`, а иначе — потенциальная галлюцинация!) -> **критическое нарушение** (`HARD_FALLBACK` для `INACCURACY`/`MISTAKE`/`MISS`/`BLUNDER` или если искажён `bestMoveSan`/`threatMoveSan`; `SOFT_FLAG` с пометкой `unverifiedMoveWarning = true` для некритических ходов).
4. **Обязательные ссылки (`REQUIRED_MENTIONS`):**
   - при `classification in {INACCURACY, MISTAKE, MISS, BLUNDER}`:
     - если `bestMoveSan != null && bestMoveSan != playedMoveSan`, нормализованный `bestMoveSan` обязан встретиться в тексте; иначе -> `HARD_FALLBACK`;
     - если `threatMoveSan != null`, нормализованный `threatMoveSan` обязан встретиться в тексте (при `MISTAKE`/`BLUNDER`/`MISS` — `HARD_FALLBACK`, при `INACCURACY` — `SOFT_FLAG`).
5. **Согласованность полярности оценки и `toneMood` (`POLARITY_CONSISTENCY`):**
   - если `scoreAfter.mate == null && scoreBefore.mate == null`, а в тексте утверждается «мат в N» с конкретным числом `N` -> `HARD_FALLBACK`;
   - если `toneMood` грубо противоречит `classification` (например, `happy` при `BLUNDER` или `alert` при `BRILLIANT`) -> автоматическая коррекция `toneMood` детерминированным маппингом (`SOFT_FLAG`, без потери качественного текста).

**Политика исходов валидации:**

| Исход | Условие | Поведение | Запись в Room-кэш |
|-------|---------|-----------|-------------------|
| `ACCEPTED` | Все проверки пройдены | Показ ответа `LLM` как есть | Да (`source = LLM`) |
| `SOFT_FLAGGED` | Незначительные отклонения (`toneMood`, мягкая обрезка заголовка, некритический легальный ход в `BOOK`/`GOOD`) | Показ ответа с внутренней пометкой (при некритичной проверке хода добавляется тихий флаг `isGroundedStrict = false`) | Да (`source = LLM`, `validationState = SOFT_FLAGGED`) |
| `HARD_FALLBACK` | Нелегальный/выдуманный ход на критической ошибке, отсутствие `bestMoveSan`/`threatMoveSan`, галлюцинация мата, эмодзи, битый JSON | Мгновенная подмена на детерминированный `OfflineTemplateCoach`, счётчик `validationFallbackCount++` | Нет (офлайн-шаблон пишется с `source = OFFLINE_TEMPLATE` и не затирает валидный `LLM`) |

---

## 2. Интеграция Gemini API и расширяемая архитектура провайдеров

### 2.1. Точный REST-контракт Gemini API (`v1beta`)

- **Метод и URL:**  
  `POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent`
- **Заголовки:**
  - `x-goog-api-key: <API_KEY>` (передача через заголовок, **никогда** через query-параметр `?key=`, чтобы ключ не утекал в прокси-логи и стек-трейсы)
  - `Content-Type: application/json; charset=utf-8`
  - `Accept: application/json`
- **Таймауты OkHttp (интерактивный режим / фоновая предзагрузка):**
  - `connectTimeout`: `5s`
  - `readTimeout`: `12s` (prefetch: `18s`)
  - `writeTimeout`: `5s`
  - `callTimeout`: `15s` (prefetch: `22s`)
- **Особенности `gemini-2.5-flash` и `gemini-2.5-flash-lite`:** для минимизации задержки и предотвращения расхода `maxOutputTokens` на внутренние токены рассуждений (когда логика уже вычислена Stockfish) в `generationConfig` явно передаётся `thinkingConfig.thinkingBudget = 0` для `gemini-2.5-flash` (для моделей, не поддерживающих `thinkingConfig`, поле опускается согласно `ProviderEndpointConfig`).

#### Пример тела запроса (Gemini `generateContent`)

```json
{
  "systemInstruction": {
    "parts": [
      {
        "text": "<Собранный ANTI_HALLUCINATION_CORE + CoachProfile.systemPrompt>"
      }
    ]
  },
  "contents": [
    {
      "role": "user",
      "parts": [
        {
          "text": "Объясни этот ход строго по данным CoachContext:\n{\"fen\":\"...\",\"moveNumber\":4,...}"
        }
      ]
    }
  ],
  "generationConfig": {
    "temperature": 0.35,
    "topP": 0.85,
    "maxOutputTokens": 450,
    "responseMimeType": "application/json",
    "thinkingConfig": {
      "thinkingBudget": 0
    },
    "responseSchema": {
      "type": "OBJECT",
      "properties": {
        "headline": {
          "type": "STRING",
          "description": "Короткий заголовок до 45 символов без эмодзи"
        },
        "explanation": {
          "type": "STRING",
          "description": "1-3 коротких абзаца с опорой только на CoachContext"
        },
        "keyTakeaway": {
          "type": "STRING",
          "description": "Одно короткое практическое правило"
        },
        "suggestedFocus": {
          "type": "STRING",
          "description": "Короткая тема для отработки"
        },
        "toneMood": {
          "type": "STRING",
          "enum": ["idle", "happy", "thinking", "warning", "alert"]
        },
        "referencedMovesSan": {
          "type": "ARRAY",
          "items": { "type": "STRING" }
        }
      },
      "required": [
        "headline",
        "explanation",
        "keyTakeaway",
        "suggestedFocus",
        "toneMood",
        "referencedMovesSan"
      ]
    }
  }
}
```

#### Пример ожидаемого ответа Gemini API

```json
{
  "candidates": [
    {
      "content": {
        "role": "model",
        "parts": [
          {
            "text": "{\"headline\":\"Ранний наскок на пункт f7\",\"explanation\":\"Ход Ng5 сразу давит на f7 вместе со слоном на c4, но точнее было спокойное развитие d3. После Ng5 у чёрных есть активный контрудар d5, вскрывающий центр.\\n\\nВ варианте d5 exd5 Na5 игра обостряется: теряется темп, зато позиция остаётся примерно равной.\",\"keyTakeaway\":\"В дебюте ранняя атака без поддержки центра часто наталкивается на контрудар.\",\"suggestedFocus\":\"Дебют: развитие и центр\",\"toneMood\":\"thinking\",\"referencedMovesSan\":[\"Ng5\",\"d3\",\"d5\",\"exd5\",\"Na5\"]}"
          }
        ]
      },
      "finishReason": "STOP"
    }
  ],
  "usageMetadata": {
    "promptTokenCount": 612,
    "candidatesTokenCount": 148,
    "totalTokenCount": 760
  },
  "modelVersion": "gemini-2.5-flash"
}
```

Парсинг извлекает `candidates[0].content.parts[0].text` (пропуская части с `thought == true`, если они придут), проверяет `finishReason == "STOP"` и передаёт JSON-строку в `CoachReplyValidator`.

---

### 2.2. Абстракция `LlmProvider` и поддержка OpenAI-compatible API

Доменный слой (`CoachFallbackOrchestrator`) не зависит от формата HTTP-запросов конкретного вендора. Каждый бэкенд реализует интерфейс `LlmProvider`.

| Адаптер | Протокол | Аутентификация | Structured Output | Примеры использования |
|---------|----------|----------------|-------------------|------------------------|
| `GeminiLlmProvider` | `POST {baseUrl}/v1beta/models/{model}:generateContent` | `x-goog-api-key` | `responseMimeType = "application/json"` + `responseSchema` | `gemini-2.5-flash`, `gemini-2.5-flash-lite` |
| `OpenAiCompatibleLlmProvider` | `POST {baseUrl}/v1/chat/completions` | `Authorization: Bearer <key>` (опционально для локального Ollama) | `response_format: { type: "json_schema", json_schema: ... }` с fallback на `json_object` | Ollama, LM Studio, vLLM, локальные прокси, OpenAI-совместимые шлюзы |

Пример запроса `OpenAiCompatibleLlmProvider`:

```json
{
  "model": "qwen2.5:7b-instruct",
  "temperature": 0.35,
  "max_tokens": 450,
  "response_format": {
    "type": "json_object"
  },
  "messages": [
    { "role": "system", "content": "<ANTI_HALLUCINATION_CORE + profile>" },
    { "role": "user", "content": "<CoachContext JSON>" }
  ]
}
```

Выбор адаптера выполняется через `LlmProviderRegistry` по `ProviderEndpointConfig.providerType`. Добавление нового провайдера (например, локального on-device движка) не требует изменений в оркестраторе, кэше или UI.

---

### 2.3. Безопасное хранение API-ключей на Android (`ApiKeyVault`)

1. **Механизм хранения:**
   - Базовый контракт `ApiKeyVault` поддерживает **несколько слотов ключей** для ротации (`gemini_key_1`, `gemini_key_2`, `custom_openai_key`).
   - Целевая реализация на Android: **Android Keystore (`AES/GCM/NoPadding`, аппаратный StrongBox при наличии)** в связке с асинхронным шифрованным **Jetpack DataStore + Google Tink (`StreamingAead`)**.
   - Для обратной совместимости с проектами на `androidx.security:security-crypto` допускается адаптер `EncryptedSharedPreferences`; однако учитывая официальную deprecation-линию Jetpack Security Crypto (`1.1.0-alpha07+`) и риск коррупции keyset на ряде OEM-устройств, рекомендуемая продакшн-реализация в Фазе 3 — DataStore + Tink / Android Keystore.
   - Отказоустойчивое восстановление: при `KeyStoreException` / `AEADBadTagException` (например, после сброса блокировки экрана или OEM-сбоя) хранилище очищает только повреждённый слот, помечает его как `MISSING` и просит пользователя ввести ключ заново в Настройках — без падения приложения.
2. **Политика нулевой утечки:**
   - `android:allowBackup="false"` или явное исключение файла ключей из `backup_rules.xml` и `data_extraction_rules.xml`.
   - Запрет хранения ключей в `strings.xml`, `BuildConfig`, `local.properties` репозитория, Room-БД и JSON-экспорте профилей.
   - Кастомный перехватчик логирования заменяет значения заголовков `x-goog-api-key` и `Authorization` на `[REDACTED]`, а в UI отображается только маска вида `AIza...7f9Q`.

---

## 3. Каскадный автофолбэк и отказоустойчивость

### 3.1. Диаграмма каскадного автофолбэка

```mermaid
flowchart TD
    Start["Запрос explainMove(context, profile)"] --> L1{"L1 In-Memory LRU"}
    L1 -- "Хит (LLM или свежий)" --> ReturnOk["Вернуть CoachReply"]
    L1 -- "Промах" --> Room{"Room SQLite-кэш (< 5 мс)"}

    Room -- "Хит: source == LLM и promptVersion актуален" --> WarmL1["Обновить L1 и lastAccessedAt"]
    WarmL1 --> ReturnOk

    Room -- "Хит: OFFLINE_TEMPLATE (сеть доступна)" --> SaveFallback["Сохранить как запасной шаблон"]
    Room -- "Промах" --> CB{"Circuit Breaker OPEN?"}
    SaveFallback --> CB

    CB -- "Да (offline cooldown 15-30 с)" --> Offline["Шаг 4: OfflineTemplateCoach"]
    CB -- "Нет (CLOSED / HALF_OPEN)" --> S1["Шаг 1: gemini-2.5-flash (Ключ 1)"]

    S1 --> V1{"Успех и CoachReplyValidator"}
    V1 -- "ACCEPTED / SOFT_FLAGGED" --> CacheLlm["Записать в Room (source = LLM)"]
    V1 -- "Ошибка / HARD_FALLBACK" --> Err1["Классификатор ошибок и cooldown"]
    Err1 --> S2["Шаг 2: gemini-2.5-flash-lite (Ключ 1)"]

    S2 --> V2{"Успех и CoachReplyValidator"}
    V2 -- "ACCEPTED / SOFT_FLAGGED" --> CacheLlm
    V2 -- "Ошибка / HARD_FALLBACK" --> Err2["Классификатор ошибок и cooldown"]
    Err2 --> HasAlt{"Настроен Ключ 2 или OpenAI-compatible?"}

    HasAlt -- "Да" --> S3["Шаг 3: Ротация Ключ 2 / Custom Endpoint"]
    HasAlt -- "Нет" --> Offline

    S3 --> V3{"Успех и CoachReplyValidator"}
    V3 -- "ACCEPTED / SOFT_FLAGGED" --> CacheLlm
    V3 -- "Ошибка / HARD_FALLBACK" --> Offline

    CacheLlm --> ReturnOk
    Offline --> CacheOff["Условная запись (НЕ перезаписывать LLM!)"]
    CacheOff --> ReturnOk
```

---

### 3.2. Цепочка узлов по умолчанию

| Приоритет | Идентификатор узла | Провайдер / модель | Ключ | Назначение |
|-----------|--------------------|--------------------|------|------------|
| 1 | `gemini_flash_k1` | `gemini-2.5-flash` | `gemini_key_1` | Основная быстрая и наиболее качественная модель |
| 2 | `gemini_lite_k1` | `gemini-2.5-flash-lite` | `gemini_key_1` | Резервная сверхлёгкая модель при `429`/`5xx`/таймауте |
| 3 | `alt_k2_or_custom` | `gemini-2.5-flash` / пользовательский OpenAI-compatible | `gemini_key_2` / `custom_openai_key` | Ротация квоты или локальный/собственный сервер пользователя |
| 4 | `offline_template` | `OfflineTemplateCoach` | не требуется | Детерминированный локальный генератор (работает 100% офлайн, никогда не падает) |

Если настроен и `gemini_key_2`, и пользовательский OpenAI-compatible endpoint, шаг 3 разворачивается в два подузла: `gemini_flash_k2` -> `custom_openai` -> `offline_template`.

---

### 3.3. Матрица обработки ошибок

| Класс ошибки | Детект | Повторы на текущем узле | Действие с состоянием узла / ключа | Переход |
|--------------|--------|-------------------------|------------------------------------|---------|
| `429 Too Many Requests` (rate limit / quota) | HTTP `429` | 0 (не блокировать UI ожиданием) | Парсинг заголовка `Retry-After` (секунды или HTTP-дата). При отсутствии: `15 с` (RPM) или `60 с` (при маркере `QUOTA_EXCEEDED`). Cooldown вешается на пару `(endpointId, keySlotId)` или `(endpointId, model, keySlotId)`. | Мгновенный переход к следующему узлу каскада |
| `5xx` (`500`, `502`, `503`, `504`) | HTTP `500..599` | До 2 повторов с экспоненциальным backoff и jitter: `300 мс` (±20%) -> `900 мс` (±20%) | При исчерпании повторов: cooldown узла на `30 с` | Переход к следующему узлу каскада |
| `401 Unauthorized` / `403 Forbidden` | HTTP `401`, `403` | 0 | Мгновенная пометка `keySlotId` как `INVALID` до изменения ключа пользователем. Сигнал в экран Настроек | Мгновенный пропуск всех узлов на этом ключе |
| `404 Not Found` | HTTP `404` | 0 | Модель устарела или недоступна: статус `MODEL_UNAVAILABLE` на `24 ч` (сбрасывается при смене модели / обновлении приложения) | Пропуск узла к следующей модели |
| Сетевой сбой / таймаут | `SocketTimeoutException`, `UnknownHostException`, `ConnectException`, `NoRouteToHostException`, `SSLHandshakeException` | 0 | Открытие глобального **Offline Circuit Breaker** на `15–30 с` (старт `20 с`; при повторном сбое на `HALF_OPEN` — `30 с`), чтобы следующие клики по ходам не зависали в ожидании сети | Мгновенный переход в `OfflineTemplateCoach` |
| `400 Bad Request` | HTTP `400` | 0 | Санитизированный лог кода ошибки (без ключа и полного тела), без блокировки ключа | Переход к следующему узлу или `OfflineTemplateCoach` |
| Невалидный JSON / `HARD_FALLBACK` валидатора | `CoachReplyValidator` | 0 (при необходимости на следующем узле модель переспрашивается 1 раз) | Счётчик `validationFallbackCount++` | Следующий узел либо `OfflineTemplateCoach` |

#### Автомат Circuit Breaker для офлайн-режима

- **`CLOSED`:** штатная работа, все онлайн-узлы доступны (с учётом индивидуальных cooldown).
- **`OPEN`:** активируется мгновенно при сетевом исключении; в течение `15–30 с` все запросы пропускают сеть и за `< 1 мс` возвращают кэш или `OfflineTemplateCoach`. В UI показывается тихий текстовый индикатор `Офлайн-режим`.
- **`HALF_OPEN`:** по истечении cooldown ровно один следующий запрос делает сетевую пробу (`probe`). При успехе — переход в `CLOSED`; при ошибке — возврат в `OPEN` на `30 с`.

---

### 3.4. Детерминированный локальный генератор (`OfflineTemplateCoach`)

`OfflineTemplateCoach` — чистая Kotlin-функция без I/O, без сети, без исключений и без эмодзи. Строит живой, точный и стилистически окрашенный русский текст строго из `CoachContext` и `CoachProfile`:

1. **Источники фактов:**
   - `classification` -> базовое утверждение и `toneMood` (`happy` / `idle` / `thinking` / `warning` / `alert`).
   - `deltaWinPct` -> округление до десятых с корректным русским склонением («потеря 12.4% шансов», «прирост 4.1% шансов»).
   - `openingName` / `ecoCode` -> упоминание дебюта при `classification == BOOK` или `phase == opening`.
   - `bestMoveSan` -> обязательная рекомендация при `INACCURACY`, `MISTAKE`, `MISS`, `BLUNDER`.
   - `threatMoveSan` + `threatLineSan.take(3)` -> объяснение конкретного ответа соперника.
   - `tacticalMotifs` -> словарь русских формулировок для всех 19 типов (`FORK` -> «вилка», `PIN` -> «связка», `BACK_RANK_WEAKNESS` -> «слабость последней горизонтали», и т. д.) с подстановкой `attackerSan` / `targetSan` / `involvedSquares`.
   - `isSacrifice` / `seeValue` / `isOnlyMove` / `scoreAfter.mate` / `materialDelta` -> уточняющие акценты.
2. **Адаптация под профиль (`CoachProfile`):**
   - Отдельные словари фраз для каждого `CoachTone` (`WITTY` для CatChessCoach, `STRICT`, `BALANCED`, `WARM`).
   - Детерминированный выбор синонимичной формулировки по формуле `abs((normalizedPositionHash + moveUci).hashCode()) % variants.size` — при повторном просмотре одного и того же хода текст не «прыгает» и не меняется случайно.
3. **Гарантия длины:**
   - При сборке строки последовательно применяются слоты: базовый тезис -> `bestMoveSan`/`threatMoveSan` -> главный тактический мотив -> контекст дебюта/материала, с контролем лимита `maxHeadlineChars <= 45` и `maxExplanationChars`.
   - При любых экстремально длинных названиях дебютов выполняется безопасная обрезка по границе слова.

---

## 4. Локальный SQLite-кэш реплик (Room)

### 4.1. Составной ключ кэша и нормализация позиции

Уникальный составной ключ записи кэша (`PRIMARY KEY` в SQLite):

```text
(normalizedPositionHash, moveUci, classification, coachProfileId, promptVersion, locale)
```

| Поле ключа | Тип | Назначение |
|------------|-----|------------|
| `normalizedPositionHash` | `TEXT` | Канонический хэш позиции **без** `halfmoveClock` и `fullmoveNumber` (`<pieces> <side> <castling> <enPassantNormalized>`). Позволяет переиспользовать объяснения одинаковых позиций и транспозиций из разных партий. |
| `moveUci` | `TEXT` | Точный сыгранный ход в UCI (`e2e4`, `e7e8q`). |
| `classification` | `TEXT` | Значение `MoveClassification` (на случай пересмотра глубины Stockfish и смены оценки хода). |
| `coachProfileId` | `TEXT` | Идентификатор стиля/профиля тренера (`cat_chess_coach`, `strict_grandmaster`, `custom_*`). |
| `promptVersion` | `INTEGER` | Версия системного промпта/схемы (повышение инвалидирует устаревший стиль старых LLM-ответов). |
| `locale` | `TEXT` | Код локали (`ru`, `en`). |

**Правило нормализации `normalizedPositionHash`:**
- из FEN отбрасываются 5-е (`halfmoveClock`) и 6-е (`fullmoveNumber`) поля;
- поле взятия на проходе (`enPassant`) сохраняется только если из `:core:chess` подтверждено наличие хотя бы одного легального взятия на проходе (иначе заменяется на `-`), что полностью совпадает со стандартом Zobrist;
- для защиты от коллизий при масштабе 5000+ записей рекомендуется **64-битный Zobrist + SHA-256 (первые 16 байт в hex, 32 символа)** либо пара `(zobrist64Hex, canonicalFenHash)` — вычисляется за `< 0.02 мс`.

---

### 4.2. Схема таблицы Room и производительность `< 5 мс`

Таблица `coach_reply_cache`:

```sql
CREATE TABLE IF NOT EXISTS coach_reply_cache (
    normalized_position_hash TEXT    NOT NULL,
    move_uci                 TEXT    NOT NULL,
    classification           TEXT    NOT NULL,
    coach_profile_id         TEXT    NOT NULL,
    prompt_version           INTEGER NOT NULL,
    locale                   TEXT    NOT NULL,
    source                   TEXT    NOT NULL, -- 'LLM' | 'OFFLINE_TEMPLATE'
    validation_state         TEXT    NOT NULL, -- 'ACCEPTED' | 'SOFT_FLAGGED' | 'DETERMINISTIC'
    provider_model           TEXT,             -- например 'gemini-2.5-flash' (NULL для офлайн)
    headline                 TEXT    NOT NULL,
    explanation              TEXT    NOT NULL,
    key_takeaway             TEXT    NOT NULL,
    suggested_focus          TEXT    NOT NULL,
    tone_mood                TEXT    NOT NULL,
    referenced_moves_json    TEXT    NOT NULL,
    created_at               INTEGER NOT NULL, -- epoch millis
    last_accessed_at         INTEGER NOT NULL, -- epoch millis (для LRU)
    expires_at               INTEGER NOT NULL, -- epoch millis (для TTL)
    PRIMARY KEY (
        normalized_position_hash,
        move_uci,
        classification,
        coach_profile_id,
        prompt_version,
        locale
    )
);

CREATE INDEX IF NOT EXISTS idx_coach_cache_lru
    ON coach_reply_cache (source, last_accessed_at);

CREATE INDEX IF NOT EXISTS idx_coach_cache_expires
    ON coach_reply_cache (expires_at);

CREATE INDEX IF NOT EXISTS idx_coach_cache_profile
    ON coach_reply_cache (coach_profile_id);
```

**Обеспечение целевой задержки чтения `< 5 мс`:**
- Двухуровневый кэш: **L1** `LruCache` в памяти на `128` последних ответов (`< 0.1 мс` при перелистывании ходов и перетаскивании курсора по Eval Graph) + **L2** Room SQLite с `WAL` режимом (`PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL;`).
- Выборка строго по `PRIMARY KEY` (B-tree lookup за 1–2 чтения страниц, средний размер строки `< 1.5 КБ`).
- Обновление `last_accessed_at` выполняется асинхронно (fire-and-forget с коалесценцией по ключу, например не чаще раза в 60 с на одну запись), чтобы чтение не блокировалось операцией записи.

---

### 4.3. Разделение кэша (`LLM` vs `OFFLINE_TEMPLATE`)

Критическое правило сохранности качества: **детерминированный офлайн-шаблон никогда не перезаписывает валидный ответ `LLM`.**

| Существующая запись | Новый результат | Действие |
|---------------------|-----------------|----------|
| Нет записи | `LLM` | Вставка (`source = LLM`) |
| Нет записи | `OFFLINE_TEMPLATE` | Вставка (`source = OFFLINE_TEMPLATE`) |
| `OFFLINE_TEMPLATE` | `LLM` | **Апгрейд на месте** (`source` меняется на `LLM`, обновляются `expires_at` и `provider_model`) |
| `LLM` | `OFFLINE_TEMPLATE` | **Запрещено!** Существующая запись сохраняется |
| `LLM` | `LLM` (более новый `promptVersion` или после ручного refresh) | Обновление |

Атомарная реализация в SQL:

```sql
INSERT INTO coach_reply_cache (...) VALUES (...)
ON CONFLICT (
    normalized_position_hash, move_uci, classification,
    coach_profile_id, prompt_version, locale
) DO UPDATE SET
    source                = excluded.source,
    validation_state      = excluded.validation_state,
    provider_model        = excluded.provider_model,
    headline              = excluded.headline,
    explanation           = excluded.explanation,
    key_takeaway          = excluded.key_takeaway,
    suggested_focus       = excluded.suggested_focus,
    tone_mood             = excluded.tone_mood,
    referenced_moves_json = excluded.referenced_moves_json,
    created_at            = excluded.created_at,
    last_accessed_at      = excluded.last_accessed_at,
    expires_at            = excluded.expires_at
WHERE NOT (coach_reply_cache.source = 'LLM' AND excluded.source = 'OFFLINE_TEMPLATE');
```

---

### 4.4. TTL, лимит размера, LRU-вытеснение, статистика и очистка

- **TTL:**
  - `source = LLM`: `90 дней` (с возможностью продления при частом обращении на `+30 дней`, но не дольше `180 дней` от `created_at`).
  - `source = OFFLINE_TEMPLATE`: `7 дней` (и в любой момент считается кандидатом на обновление при наличии сети).
- **Лимит размера кэша:** по умолчанию `5000` записей (настраивается в Настройках: `1000 / 3000 / 5000 / 10000`).
- **Политика вытеснения (LRU):** запускается пакетно при старте (в фоне) и после каждых `50` вставок:
  1. удаляются все просроченные записи (`expires_at < now`);
  2. если общее число записей > `maxEntries`, удаляются старейшие по `last_accessed_at` (при равном приоритете сначала вычищаются `OFFLINE_TEMPLATE`, затем старые `LLM`), с запасом `-10%` (например, с `5050` до `4500`), чтобы избежать частых пересчётов.
- **Ручная очистка в Настройках:**
  - «Очистить только офлайн-шаблоны»;
  - «Очистить кэш для выбранного профиля»;
  - «Полностью очистить кэш объяснений».
- **Статистика (`CacheStats`) и экспорт:**
  - Хранится в легковесном DataStore / таблице метаданных: `hitCount`, `missCount`, `l1HitCount`, `llmUpgradeCount`, `evictedCount`, `validationFallbackCount`, `avgReadLatencyMs`.
  - Расчёт `hitRate = hitCount / max(1, hitCount + missCount)`.
  - Экспорт в JSON выгружает **только агрегированную статистику и метаданные** (без API-ключей и при желании без текстов партий).

---

### 4.5. Пакетная предзагрузка (`Batch Prefetch`) после Game Review

После завершения двухпроходного анализа партии (`:core:analysis`) запускается фоновая очередь предзагрузки объяснений для критических ходов:

1. **Приоритизация:** `BLUNDER` -> `MISS` -> `MISTAKE` -> `BRILLIANT` -> `GREAT` -> `INACCURACY`.
2. **Ограничение бюджета:** максимум `10` ходов за один обзор партии (настраиваемо `5..20`), чтобы беречь дневную квоту Gemini Free Tier и батарею.
3. **Фильтрация:** ходы, уже имеющие актуальную запись `source = LLM` в Room-кэше, пропускаются без сетевых запросов.
4. **Троттлинг под rate limit:** строгий последовательный запуск (`concurrency = 1`), минимальный интервал между запросами `1500 мс` (при получении `429` очередь ставится на паузу либо корректно завершается до окончания cooldown).
5. **Отмена (Structured Concurrency):** привязана к `Job` сессии обзора. При закрытии экрана `Game Review` или старте нового разбора `Job.cancel()` мгновенно прекращает очередь, оставляя уже сохранённые `LLM`-ответы в кэше.
6. **Офлайн-безопасность:** если `CircuitBreaker` перешёл в `OPEN`, очередь немедленно прекращается (для офлайн-объяснений кэш наполняется мгновенно по требованию).

---

## 5. Система профилей тренера (`CoachProfile`)

### 5.1. Базовый встроенный профиль: CatChessCoach (`cat_chess_coach`)

- **Характер:** умный, сдержанно ироничный, внимательный кот-наставник. Говорит коротко, по существу, без канцелярита, без лести и **абсолютно без эмодзи**.
- **Параметры:** `tone = WITTY`, `depth = CONCISE`, `maxHeadlineChars = 45`, `maxExplanationChars = 340`, векторный аватар `cat_default` с 5 состояниями (`idle`, `happy`, `thinking`, `warning`, `alert`).

#### Примеры эталонных реплик CatChessCoach (строго без эмодзи)

| Классификация | `toneMood` | `headline` (<= 45) | `explanation` | `keyTakeaway` | `suggestedFocus` |
|---------------|-----------|--------------------|---------------|---------------|------------------|
| `BRILLIANT` (`!!`) | `happy` | `Редкая находка: ладья в дар` | `Rxe6 ломает оборону чёрных, и я снимаю воображаемую шляпу. После fxe6 следует Qxe6+ с перехватом инициативы и ростом шансов на 26.8%. Расчёт чистый: защита перегружена, а король остаётся без прикрытия.` | `Перегруженный защитник открывает дорогу для тактической жертвы.` | `Тактика: жертва и перегрузка` |
| `GREAT` (`!`) | `happy` | `Единственный точный ответ` | `Позиция держалась на тонкой нитке, и Bc5 оказалось единственным спасающим ходом. Он перекрывает опасную диагональ и не пускает ферзя в решающую атаку. Любая другая попытка оставляла бы чёрным решающий перевес.` | `Когда защита узка, ищите единственный ресурс, меняющий геометрию доски.` | `Защита: единственный ход` |
| `BLUNDER` (`??`) | `alert` | `Лапа соскользнула на пустое поле` | `Ход Qxe4 отдаёт ключевую диагональ и теряет 38.5% шансов. Соперник отвечает Nf3+ с вилкой на короля и ферзя — спасти фигуру уже нечем. Куда спокойнее и надёжнее было сыграть c3, закрывая вторжение.` | `Перед каждым взятием проверяйте ответные шахи и двойные удары.` | `Зевки: проверка угроз и вилок` |
| `MISS` | `warning` | `Добыча была прямо под носом` | `Пропущен сильный удар Bxh7+. Вместо него вы сыграли Re1, и позиция снова выровнялась без потери материала, но с потерей 21.3% шансов. После Bxh7+ Kxh7 Ng5+ чёрный король попадал под мощную атаку.` | `Даже в тихой позиции пересчитывайте жертвы на пункте h7.` | `Тактика: классическая атака на h7` |
| `BOOK` | `idle` | `Классика итальянского дебюта` | `Bc4 — проверенная дорога в Итальянской партии (C50). Слон сразу смотрит на пункт f7, а развитие идёт ровно и без лишних приключений. Можно спокойно готовить рокировку и борьбу за центр.` | `В дебюте сначала развивайте фигуры и держите под контролем центр.` | `Дебют: Итальянская партия` |

---

### 5.2. Дополнительные встроенные стили

| ID | Название | Тон | Глубина | Характеристика стиля |
|----|----------|-----|---------|----------------------|
| `strict_grandmaster` | Строгий гроссмейстер | `STRICT` | `STANDARD` | Сухой, конкретный разбор без лирики. Упор на структуру, инициативу, профилактику, точные линии `pv1San`/`threatLineSan` и процентную цену ошибки. |
| `tactical_sprinter` | Тактик-спринтер | `BALANCED` | `CONCISE` | Предельно короткие, энергичные фразы в духе блиц-разбора: главный мотив, угроза, лучший ход, без длинных вступлений. |
| `calm_beginner_mentor` | Спокойный наставник | `WARM` | `STANDARD` | Доброжелательный и ясный язык с минимумом сложного жаргона. Объясняет базовую идею хода (защита фигур, центр, безопасность короля) и не давит на игрока. |

---

### 5.3. Конструктор пользовательских профилей и импорт/экспорт JSON

Пользователь может создавать, редактировать, дублировать и делиться собственными профилями тренера в экране `:feature:settings`.

- **Редактируемые поля:**
  - `name` (`2..32` символа);
  - `description` (`0..140` символов);
  - `systemPrompt` (`20..1200` символов, встраивается строго **после** `ANTI_HALLUCINATION_CORE`);
  - `avatarSpec`: либо встроенный векторный пресет (`cat_default`, `cat_grandmaster`, `cat_tactician`, `cat_zen`, `minimal_knight`), либо локальный файл (скопированный во внутреннее хранилище, проверенный на тип PNG/WebP/SVG и размер <= 512 КБ; внешние http-ссылки запрещены);
  - `tone`: `WARM | BALANCED | STRICT | WITTY`;
  - `depth`: `CONCISE | STANDARD | DEEP`;
  - `lengthLimits`: жёстко ограничиваются потолком Zero-Jump контейнера (`maxHeadlineChars` <= `45`, `maxExplanationChars` <= `480`, `maxTakeawayChars` <= `110`, `maxFocusChars` <= `55`).
- **Защита от инъекций в кастомном промпте:** UI предупреждает, что правила точности и запрет на эмодзи не отключаются; `CoachReplyValidator` одинаково строго фильтрует ответы всех профилей.
- **Формат экспорта/импорта JSON (`CoachProfileExportEnvelope`):**

```json
{
  "schemaVersion": 1,
  "exportedAt": "2026-12-27T11:30:00Z",
  "profile": {
    "id": "custom_positional_owl",
    "name": "Позиционный аналитик",
    "description": "Спокойный разбор пешечной структуры и планов без тактической суеты",
    "systemPrompt": "Объясняй позицию через слабые поля, пешечную структуру и активность фигур. Избегай иронии.",
    "avatarSpec": { "type": "PRESET", "presetId": "minimal_knight" },
    "tone": "BALANCED",
    "depth": "STANDARD",
    "lengthLimits": {
      "maxHeadlineChars": 45,
      "maxExplanationChars": 380,
      "maxTakeawayChars": 110,
      "maxFocusChars": 55
    },
    "promptVersion": 1
  }
}
```

При импорте проверяются: `schemaVersion`, длина строк, отсутствие эмодзи в `name`/`description`/`systemPrompt`, уникальность `id` (при конфликте предлагается перезапись или генерация нового `custom_<uuid>`), отсутствие пользовательских ключей API в файле.

---

## 6. Kotlin-контракты модуля `:core:ai`

Ниже зафиксированы публичные и внутренние контракты модуля `:core:ai`. Типы из `:core:analytics` (`MoveClassification`, `TacticalMotifType`, `SideColor`) могут импортироваться напрямую либо маппиться на границе модуля, не нарушая инвариант сериализации.

### 6.1. Модели контекста, ответа и валидации

```kotlin
package ru.chezok.catchess.core.ai.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import ru.chezok.catchess.core.ai.profile.CoachProfile

@Serializable
enum class SideColor { WHITE, BLACK }

@Serializable
enum class GamePhase {
    @SerialName("opening") OPENING,
    @SerialName("middlegame") MIDDLEGAME,
    @SerialName("endgame") ENDGAME
}

@Serializable
enum class MoveClassification {
    BOOK,
    BRILLIANT,
    GREAT,
    BEST,
    EXCELLENT,
    GOOD,
    INACCURACY,
    MISTAKE,
    MISS,
    BLUNDER
}

@Serializable
enum class CoachToneMood {
    @SerialName("idle") IDLE,
    @SerialName("happy") HAPPY,
    @SerialName("thinking") THINKING,
    @SerialName("warning") WARNING,
    @SerialName("alert") ALERT
}

@Serializable
enum class TacticalMotifType {
    FORK,
    PIN,
    SKEWER,
    DISCOVERED_ATTACK,
    DOUBLE_CHECK,
    DEFLECTION,
    DECOY,
    OVERLOADING,
    TRAPPED_PIECE,
    HANGING_PIECE,
    BACK_RANK_WEAKNESS,
    REMOVING_DEFENDER,
    INTERMEZZO,
    ZUGZWANG,
    PASSED_PAWN_PUSH,
    SACRIFICE_FOR_MATE,
    MATE_THREAT,
    PERPETUAL_CHECK,
    KING_SAFETY_COLLAPSE
}

@Serializable
data class WdlSnapshot(
    val win: Int,
    val draw: Int,
    val loss: Int
)

@Serializable
data class ScoreSnapshot(
    val cp: Int?,
    val mate: Int?,
    val wdl: WdlSnapshot?
)

@Serializable
data class TacticalMotifPayload(
    val type: TacticalMotifType,
    val involvedSquares: List<String>,
    val attackerSan: String?,
    val targetSan: String?
)

@Serializable
data class CoachContext(
    val fen: String,
    val moveNumber: Int,
    val sideToMove: SideColor,
    val phase: GamePhase,
    val ecoCode: String?,
    val openingName: String?,
    val playedMoveSan: String,
    val playedMoveUci: String,
    val classification: MoveClassification,
    val scoreBefore: ScoreSnapshot,
    val scoreAfter: ScoreSnapshot,
    val winPctBefore: Double,
    val winPctAfter: Double,
    val deltaWinPct: Double,
    val moveAccuracy: Double,
    val bestMoveSan: String?,
    val pv1San: List<String>,
    val pv2San: List<String>,
    val threatMoveSan: String?,
    val threatLineSan: List<String>,
    val seeValue: Int?,
    val isSacrifice: Boolean,
    val tacticalMotifs: List<TacticalMotifPayload>,
    val materialDelta: Int,
    val isOnlyMove: Boolean,
    val playerColor: SideColor,
    val gameContextSummary: String
)

@Serializable
data class CoachReply(
    val headline: String,
    val explanation: String,
    val keyTakeaway: String,
    val suggestedFocus: String,
    val toneMood: CoachToneMood,
    val referencedMovesSan: List<String> = emptyList()
)

enum class CoachReplySource {
    LLM,
    OFFLINE_TEMPLATE
}

enum class ValidationSeverity {
    ACCEPTED,
    SOFT_FLAGGED,
    HARD_FALLBACK
}

data class ValidationIssue(
    val code: String,
    val detail: String,
    val critical: Boolean
)

data class CoachValidationResult(
    val severity: ValidationSeverity,
    val sanitizedReply: CoachReply?,
    val issues: List<ValidationIssue>
)

data class CoachReplyResult(
    val reply: CoachReply,
    val source: CoachReplySource,
    val validationSeverity: ValidationSeverity,
    val providerModel: String?,
    val fromCache: Boolean,
    val latencyMs: Long,
    val isOfflineCircuitOpen: Boolean
)

interface CoachReplyValidator {
    fun validate(
        rawJson: String,
        context: CoachContext,
        profile: CoachProfile,
        legalMovesFromFen: Set<String>
    ): CoachValidationResult
}
```

### 6.2. Провайдеры LLM, хранилище ключей и автофолбэк

```kotlin
package ru.chezok.catchess.core.ai.provider

import ru.chezok.catchess.core.ai.model.CoachContext
import ru.chezok.catchess.core.ai.model.CoachReply
import ru.chezok.catchess.core.ai.profile.CoachProfile

enum class ProviderType {
    GEMINI,
    OPENAI_COMPATIBLE
}

data class ProviderEndpointConfig(
    val endpointId: String,
    val providerType: ProviderType,
    val baseUrl: String,
    val model: String,
    val keySlotId: String?,
    val connectTimeoutMs: Long = 5_000L,
    val readTimeoutMs: Long = 12_000L,
    val callTimeoutMs: Long = 15_000L,
    val temperature: Double = 0.35,
    val maxOutputTokens: Int = 450,
    val disableThinkingBudget: Boolean = false,
    val supportsJsonSchema: Boolean = true
)

data class LlmPromptPayload(
    val systemInstruction: String,
    val userContent: String,
    val jsonSchema: String,
    val isPrefetch: Boolean = false
)

data class LlmRawResponse(
    val text: String,
    val modelVersion: String?,
    val finishReason: String?,
    val promptTokens: Int?,
    val outputTokens: Int?,
    val latencyMs: Long
)

sealed interface LlmFailure {
    data class RateLimited(val retryAfterMs: Long?, val isQuotaExhausted: Boolean) : LlmFailure
    data class ServerError(val httpCode: Int, val message: String?) : LlmFailure
    data class Unauthorized(val httpCode: Int) : LlmFailure
    data class ModelNotFound(val model: String) : LlmFailure
    data class BadRequest(val httpCode: Int, val code: String?) : LlmFailure
    data class NetworkOffline(val causeClass: String) : LlmFailure
    data class Timeout(val phase: String) : LlmFailure
    data class InvalidResponse(val reason: String) : LlmFailure
}

sealed interface LlmResult {
    data class Success(val response: LlmRawResponse) : LlmResult
    data class Failure(val error: LlmFailure) : LlmResult
}

interface LlmProvider {
    val providerType: ProviderType
    suspend fun generate(
        config: ProviderEndpointConfig,
        apiKey: String?,
        payload: LlmPromptPayload
    ): LlmResult
}

enum class KeySlotStatus {
    MISSING,
    CONFIGURED,
    COOLDOWN,
    INVALID
}

interface ApiKeyVault {
    suspend fun getKey(slotId: String): String?
    suspend fun setKey(slotId: String, rawKey: String)
    suspend fun removeKey(slotId: String)
    suspend fun getMaskedPreview(slotId: String): String?
    suspend fun getStatus(slotId: String): KeySlotStatus
    suspend fun markStatus(slotId: String, status: KeySlotStatus, cooldownUntilMs: Long? = null)
}

enum class CircuitState { CLOSED, OPEN, HALF_OPEN }

interface OfflineCircuitBreaker {
    fun currentState(nowMs: Long): CircuitState
    fun shouldAllowRequest(nowMs: Long): Boolean
    fun recordSuccess()
    fun recordNetworkFailure(nowMs: Long)
    fun remainingCooldownMs(nowMs: Long): Long
}

interface OfflineTemplateCoach {
    fun explain(
        context: CoachContext,
        profile: CoachProfile,
        normalizedPositionHash: String,
        locale: String
    ): CoachReply
}
```

### 6.3. Локальный SQLite-кэш (Room), профили и фасад

```kotlin
package ru.chezok.catchess.core.ai.cache

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query

data class CoachCacheKey(
    val normalizedPositionHash: String,
    val moveUci: String,
    val classification: String,
    val coachProfileId: String,
    val promptVersion: Int,
    val locale: String
)

@Entity(
    tableName = "coach_reply_cache",
    primaryKeys = [
        "normalized_position_hash",
        "move_uci",
        "classification",
        "coach_profile_id",
        "prompt_version",
        "locale"
    ],
    indices = [
        Index(name = "idx_coach_cache_lru", value = ["source", "last_accessed_at"]),
        Index(name = "idx_coach_cache_expires", value = ["expires_at"]),
        Index(name = "idx_coach_cache_profile", value = ["coach_profile_id"])
    ]
)
data class CoachReplyCacheEntity(
    @ColumnInfo(name = "normalized_position_hash") val normalizedPositionHash: String,
    @ColumnInfo(name = "move_uci") val moveUci: String,
    @ColumnInfo(name = "classification") val classification: String,
    @ColumnInfo(name = "coach_profile_id") val coachProfileId: String,
    @ColumnInfo(name = "prompt_version") val promptVersion: Int,
    @ColumnInfo(name = "locale") val locale: String,
    @ColumnInfo(name = "source") val source: String,
    @ColumnInfo(name = "validation_state") val validationState: String,
    @ColumnInfo(name = "provider_model") val providerModel: String?,
    @ColumnInfo(name = "headline") val headline: String,
    @ColumnInfo(name = "explanation") val explanation: String,
    @ColumnInfo(name = "key_takeaway") val keyTakeaway: String,
    @ColumnInfo(name = "suggested_focus") val suggestedFocus: String,
    @ColumnInfo(name = "tone_mood") val toneMood: String,
    @ColumnInfo(name = "referenced_moves_json") val referencedMovesJson: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_accessed_at") val lastAccessedAt: Long,
    @ColumnInfo(name = "expires_at") val expiresAt: Long
)

@Dao
interface CoachReplyCacheDao {
    @Query(
        """
        SELECT * FROM coach_reply_cache
        WHERE normalized_position_hash = :hash
          AND move_uci = :moveUci
          AND classification = :classification
          AND coach_profile_id = :profileId
          AND prompt_version = :promptVersion
          AND locale = :locale
        LIMIT 1
        """
    )
    suspend fun get(
        hash: String,
        moveUci: String,
        classification: String,
        profileId: String,
        promptVersion: Int,
        locale: String
    ): CoachReplyCacheEntity?

    /**
     * Атомарная вставка/обновление: запрещено перезаписывать валидный LLM-ответ
     * записью со source = OFFLINE_TEMPLATE.
     */
    @Query(
        """
        INSERT INTO coach_reply_cache (
            normalized_position_hash, move_uci, classification,
            coach_profile_id, prompt_version, locale,
            source, validation_state, provider_model,
            headline, explanation, key_takeaway, suggested_focus,
            tone_mood, referenced_moves_json,
            created_at, last_accessed_at, expires_at
        ) VALUES (
            :hash, :moveUci, :classification,
            :profileId, :promptVersion, :locale,
            :source, :validationState, :providerModel,
            :headline, :explanation, :keyTakeaway, :suggestedFocus,
            :toneMood, :referencedMovesJson,
            :createdAt, :lastAccessedAt, :expiresAt
        )
        ON CONFLICT (
            normalized_position_hash, move_uci, classification,
            coach_profile_id, prompt_version, locale
        ) DO UPDATE SET
            source                = excluded.source,
            validation_state      = excluded.validation_state,
            provider_model        = excluded.provider_model,
            headline              = excluded.headline,
            explanation           = excluded.explanation,
            key_takeaway          = excluded.key_takeaway,
            suggested_focus       = excluded.suggested_focus,
            tone_mood             = excluded.tone_mood,
            referenced_moves_json = excluded.referenced_moves_json,
            created_at            = excluded.created_at,
            last_accessed_at      = excluded.last_accessed_at,
            expires_at            = excluded.expires_at
        WHERE NOT (coach_reply_cache.source = 'LLM' AND excluded.source = 'OFFLINE_TEMPLATE')
        """
    )
    suspend fun upsertPreservingLlm(
        hash: String,
        moveUci: String,
        classification: String,
        profileId: String,
        promptVersion: Int,
        locale: String,
        source: String,
        validationState: String,
        providerModel: String?,
        headline: String,
        explanation: String,
        keyTakeaway: String,
        suggestedFocus: String,
        toneMood: String,
        referencedMovesJson: String,
        createdAt: Long,
        lastAccessedAt: Long,
        expiresAt: Long
    )

    @Query(
        """
        UPDATE coach_reply_cache
        SET last_accessed_at = :accessedAt
        WHERE normalized_position_hash = :hash
          AND move_uci = :moveUci
          AND classification = :classification
          AND coach_profile_id = :profileId
          AND prompt_version = :promptVersion
          AND locale = :locale
        """
    )
    suspend fun touchLastAccessed(
        hash: String,
        moveUci: String,
        classification: String,
        profileId: String,
        promptVersion: Int,
        locale: String,
        accessedAt: Long
    )

    @Query("DELETE FROM coach_reply_cache WHERE expires_at < :nowMs")
    suspend fun deleteExpired(nowMs: Long): Int

    @Query(
        """
        DELETE FROM coach_reply_cache
        WHERE rowid IN (
            SELECT rowid FROM coach_reply_cache
            ORDER BY CASE WHEN source = 'OFFLINE_TEMPLATE' THEN 0 ELSE 1 END,
                     last_accessed_at ASC
            LIMIT :limit
        )
        """
    )
    suspend fun evictOldest(limit: Int): Int

    @Query("SELECT COUNT(*) FROM coach_reply_cache")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM coach_reply_cache WHERE source = 'LLM'")
    suspend fun countLlm(): Int

    @Query("DELETE FROM coach_reply_cache WHERE source = 'OFFLINE_TEMPLATE'")
    suspend fun clearOfflineTemplates(): Int

    @Query("DELETE FROM coach_reply_cache WHERE coach_profile_id = :profileId")
    suspend fun clearByProfile(profileId: String): Int

    @Query("DELETE FROM coach_reply_cache")
    suspend fun clearAll(): Int
}

data class CacheStats(
    val totalEntries: Int,
    val llmEntries: Int,
    val offlineEntries: Int,
    val hitCount: Long,
    val missCount: Long,
    val l1HitCount: Long,
    val llmUpgradeCount: Long,
    val evictedCount: Long,
    val validationFallbackCount: Long,
    val avgReadLatencyMs: Double
) {
    val hitRate: Double
        get() = if (hitCount + missCount == 0L) 0.0 else hitCount.toDouble() / (hitCount + missCount)
}
```

```kotlin
package ru.chezok.catchess.core.ai.profile

import kotlinx.serialization.Serializable

@Serializable
enum class CoachTone { WARM, BALANCED, STRICT, WITTY }

@Serializable
enum class ExplanationDepth { CONCISE, STANDARD, DEEP }

@Serializable
sealed interface CoachAvatarSpec {
    @Serializable
    data class Preset(val presetId: String) : CoachAvatarSpec

    @Serializable
    data class CustomLocalAsset(val relativeAssetPath: String) : CoachAvatarSpec
}

@Serializable
data class CoachLengthLimits(
    val maxHeadlineChars: Int = 45,
    val maxExplanationChars: Int = 340,
    val maxTakeawayChars: Int = 110,
    val maxFocusChars: Int = 55
) {
    init {
        require(maxHeadlineChars in 20..45) { "headline limit must fit Zero-Jump container (<= 45)" }
        require(maxExplanationChars in 120..480) { "explanation limit must fit Zero-Jump container (<= 480)" }
        require(maxTakeawayChars in 40..110) { "takeaway limit must be <= 110" }
        require(maxFocusChars in 20..55) { "focus limit must be <= 55" }
    }
}

@Serializable
data class CoachProfile(
    val id: String,
    val name: String,
    val description: String,
    val systemPrompt: String,
    val avatarSpec: CoachAvatarSpec,
    val tone: CoachTone,
    val depth: ExplanationDepth,
    val lengthLimits: CoachLengthLimits = CoachLengthLimits(),
    val promptVersion: Int = 1,
    val isBuiltIn: Boolean = false
)

@Serializable
data class CoachProfileExportEnvelope(
    val schemaVersion: Int = 1,
    val exportedAt: String,
    val profile: CoachProfile
)

interface CoachProfileRepository {
    suspend fun getAllProfiles(): List<CoachProfile>
    suspend fun getActiveProfile(): CoachProfile
    suspend fun setActiveProfile(profileId: String)
    suspend fun saveCustomProfile(profile: CoachProfile)
    suspend fun deleteCustomProfile(profileId: String)
    suspend fun exportProfileJson(profileId: String): String
    suspend fun importProfileJson(rawJson: String): Result<CoachProfile>
}
```

```kotlin
package ru.chezok.catchess.core.ai

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import ru.chezok.catchess.core.ai.cache.CacheStats
import ru.chezok.catchess.core.ai.model.CoachContext
import ru.chezok.catchess.core.ai.model.CoachReplyResult

data class PrefetchMoveItem(
    val context: CoachContext,
    val priorityRank: Int
)

enum class CoachHealthState {
    ONLINE_PRIMARY,
    ONLINE_DEGRADED,
    OFFLINE_CIRCUIT_OPEN,
    NO_API_KEY
}

interface AiCoachFacade {
    val healthState: StateFlow<CoachHealthState>

    suspend fun explainMove(
        context: CoachContext,
        profileId: String? = null,
        locale: String = "ru",
        forceRefresh: Boolean = false
    ): CoachReplyResult

    fun startGameReviewPrefetch(
        items: List<PrefetchMoveItem>,
        profileId: String? = null,
        locale: String = "ru",
        maxItems: Int = 10
    ): Job

    suspend fun getCacheStats(): CacheStats
    suspend fun exportCacheStatsJson(): String
    suspend fun clearOfflineCache(): Int
    suspend fun clearProfileCache(profileId: String): Int
    suspend fun clearAllCache(): Int
}
```

> **Замечание по Room-вызову:** при реализации `CoachReplyCacheDao` в Android Room (`androidx.room`) `INSERT ... ON CONFLICT ... DO UPDATE` с `WHERE` поддерживается начиная с SQLite 3.24+ (Android API 30+ встроенный SQLite >= 3.28; для поддержки API 24–29 в `:core:ai` используется явная `@Transaction`-обёртка в `CoachCacheRepository`: `val existing = dao.get(...); if (existing?.source == "LLM" && newSource == "OFFLINE_TEMPLATE") return; dao.upsert(...)`). Это гарантирует одинаковое поведение на всех версиях Android.

---

## 7. План тестирования модуля `:core:ai` (CI / JVM Unit Tests)

1. **Валидатор (`CoachReplyValidatorTest`):**
   - отклонение эмодзи и Markdown-ограждений;
   - проверка `headline <= 45` и бюджета `explanation`;
   - перехват выдуманного SAN-хода и обязательность `bestMoveSan` / `threatMoveSan` при `BLUNDER`, `MISTAKE`, `MISS`;
   - запрет «мат в N» при `mate == null`;
   - коррекция противоречивого `toneMood`.
2. **Каскад и Circuit Breaker (`FallbackOrchestratorTest`):**
   - симуляция `429` с `Retry-After` -> переход на `gemini-2.5-flash-lite` -> соблюдение cooldown;
   - `5xx` -> проверка backoff с jitter (`300ms -> 900ms`) и перехода;
   - `401/403` -> мгновенная пометка ключа `INVALID` без повторов;
   - `404` -> пропуск устаревшей модели;
   - `SocketTimeoutException` / `UnknownHostException` -> мгновенное открытие `OfflineCircuitBreaker` на `15–30 с` и `HALF_OPEN` проба.
3. **Кэш (`CoachCacheRepositoryTest`):**
   - одинаковый `normalizedPositionHash` для позиций, отличающихся только `halfmoveClock`/`fullmoveNumber`;
   - инвариант не-перезаписи `LLM` ответом `OFFLINE_TEMPLATE`;
   - апгрейд `OFFLINE_TEMPLATE` -> `LLM`;
   - LRU-вытеснение при превышении `5000` записей и TTL;
   - отмена `Batch Prefetch` через `Job.cancel()`.
4. **Адаптеры API (`GeminiLlmProviderTest`, `OpenAiCompatibleLlmProviderTest`):**
   - тесты через `MockWebServer` на заголовки (`x-goog-api-key`, `Authorization`), `responseSchema`, парсинг `candidates[0].content.parts`, отсутствие утечки ключа в сообщениях об ошибках.
5. **Офлайн-генератор и профили (`OfflineTemplateCoachTest`, `CoachProfileRepositoryTest`):**
   - генерация без падений для всех 10 `MoveClassification` и всех 19 `TacticalMotifType`;
   - проверка нулевого количества эмодзи во всех шаблонах и встроенных профилях;
   - валидация импорта/экспорта JSON профиля.
