package ru.chezok.catchess.core.ai

import ru.chezok.catchess.core.analytics.MoveClassification
import ru.chezok.catchess.core.analytics.ScoreType
import ru.chezok.catchess.core.analytics.TacticalMotif
import java.util.Locale
import kotlin.math.abs

/**
 * Deterministic, 100% offline Russian coach generator.
 * Never throws, never uses network, strictly emoji-free, strictly respects Zero-Jump limits.
 */
object OfflineTemplateCoach {
    fun explain(
        context: CoachContext,
        profile: CoachProfile = BuiltInCoachProfiles.CatChessCoach,
        normalizedPositionHash: String = context.fen,
        locale: String = "ru"
    ): CoachReply {
        val seed = abs((normalizedPositionHash + "|" + context.playedMoveUci).hashCode())
        val toneMood = CoachReplyValidator.expectedToneMood(context.classification)
        val maxHeadline = profile.lengthLimits.maxHeadlineChars.coerceAtMost(CoachLengthLimits.MAX_HEADLINE_CHARS)
        val maxExplanation = profile.lengthLimits.maxExplanationChars
        val maxTakeaway = profile.lengthLimits.maxTakeawayChars
        val maxFocus = profile.lengthLimits.maxFocusChars

        val headline = CoachReplyValidator.trimToWordBoundary(
            pickHeadline(context, profile.tone, seed),
            maxHeadline
        )
        val explanation = CoachReplyValidator.trimToWordBoundary(
            buildExplanation(context, profile.tone, seed),
            maxExplanation
        )
        val keyTakeaway = CoachReplyValidator.trimToWordBoundary(
            pickTakeaway(context, profile.tone, seed),
            maxTakeaway
        )
        val suggestedFocus = CoachReplyValidator.trimToWordBoundary(
            pickFocus(context),
            maxFocus
        )

        val referencedMoves = buildList {
            add(context.playedMoveSan)
            context.bestMoveSan?.let { if (it != context.playedMoveSan) add(it) }
            context.threatMoveSan?.let { add(it) }
            context.threatLineSan.take(3).forEach { add(it) }
            context.pv1San.take(2).forEach { add(it) }
        }.distinct().take(12)

        return CoachReply(
            headline = headline.ifEmpty { "Разбор хода ${context.playedMoveSan}" }.take(maxHeadline),
            explanation = explanation,
            keyTakeaway = keyTakeaway,
            suggestedFocus = suggestedFocus,
            toneMood = toneMood,
            referencedMovesSan = referencedMoves
        )
    }

    private fun pickHeadline(context: CoachContext, tone: CoachTone, seed: Int): String {
        val variants = when (context.classification) {
            MoveClassification.BOOK -> when (tone) {
                CoachTone.WITTY -> listOf("Классика по учебнику", "Проверенная тропа дебюта")
                CoachTone.STRICT -> listOf("Теоретический ход дебюта", "Книжное продолжение")
                CoachTone.BALANCED -> listOf("Дебют по теории", "Известная линия")
                CoachTone.WARM -> listOf("Хорошее начало по теории", "Надёжный дебютный ход")
            }
            MoveClassification.BRILLIANT -> when (tone) {
                CoachTone.WITTY -> listOf("Редкая находка на доске", "Шляпу долой: яркий удар")
                CoachTone.STRICT -> listOf("Блестящее тактическое решение", "Точная жертва")
                CoachTone.BALANCED -> listOf("Блестящий тактический ход", "Смелый и точный расчёт")
                CoachTone.WARM -> listOf("Прекрасный творческий ход", "Отличная идея с расчётом")
            }
            MoveClassification.GREAT -> when (tone) {
                CoachTone.WITTY -> listOf("Единственный точный ответ", "Ниточка спасения найдена")
                CoachTone.STRICT -> listOf("Единственный сильнейший ход", "Точная находка в критике")
                CoachTone.BALANCED -> listOf("Решающий точный ход", "Единственный путь к успеху")
                CoachTone.WARM -> listOf("Вы нашли единственный ход", "Очень важная точность")
            }
            MoveClassification.BEST -> when (tone) {
                CoachTone.WITTY -> listOf("Метко в самую точку", "Кошачья точность хода")
                CoachTone.STRICT -> listOf("Сильнейшее продолжение", "Оптимальный ход по оценке")
                CoachTone.BALANCED -> listOf("Лучший ход в позиции", "Точный выбор")
                CoachTone.WARM -> listOf("Отличный и точный ход", "Всё сделано верно")
            }
            MoveClassification.EXCELLENT -> when (tone) {
                CoachTone.WITTY -> listOf("Крепко и без суеты", "Почти идеал на доске")
                CoachTone.STRICT -> listOf("Очень точное продолжение", "Высокое качество хода")
                CoachTone.BALANCED -> listOf("Отличный ход", "Позиция под контролем")
                CoachTone.WARM -> listOf("Очень хорошее решение", "Уверенный и сильный ход")
            }
            MoveClassification.GOOD -> when (tone) {
                CoachTone.WITTY -> listOf("Рабочий ход без драм", "Ровно и по делу")
                CoachTone.STRICT -> listOf("Приемлемое продолжение", "Нормальный ход, но есть точнее")
                CoachTone.BALANCED -> listOf("Хороший рабочий ход", "Устойчивое решение")
                CoachTone.WARM -> listOf("Хороший спокойный ход", "Позиция остаётся надёжной")
            }
            MoveClassification.MISS -> when (tone) {
                CoachTone.WITTY -> listOf("Добыча была рядом", "Шанс проскользнул мимо лап")
                CoachTone.STRICT -> listOf("Упущенная тактическая возможность", "Упущенный перевес")
                CoachTone.BALANCED -> listOf("Упущен сильный шанс", "Удар остался за кадром")
                CoachTone.WARM -> listOf("Небольшой упущенный шанс", "Был ещё более сильный ход")
            }
            MoveClassification.INACCURACY -> when (tone) {
                CoachTone.WITTY -> listOf("Чуть-чуть не дотянули", "Шероховатость в позиции")
                CoachTone.STRICT -> listOf("Неточность в оценке", "Небольшая потеря инициативы")
                CoachTone.BALANCED -> listOf("Позиционная неточность", "Можно сыграть точнее")
                CoachTone.WARM -> listOf("Небольшая неточность", "Есть более удачный вариант")
            }
            MoveClassification.MISTAKE -> when (tone) {
                CoachTone.WITTY -> listOf("Тут позиция заметно просела", "Подарили сопернику темп")
                CoachTone.STRICT -> listOf("Серьёзная ошибка", "Ощутимая потеря шансов")
                CoachTone.BALANCED -> listOf("Ошибка в критический момент", "Потеря позиции")
                CoachTone.WARM -> listOf("Непростая ошибка, разберём", "Здесь стоило сыграть иначе")
            }
            MoveClassification.BLUNDER -> when (tone) {
                CoachTone.WITTY -> listOf("Лапа соскользнула не туда", "Крупный подарок сопернику")
                CoachTone.STRICT -> listOf("Грубый зевок", "Решающая потеря оценки")
                CoachTone.BALANCED -> listOf("Серьёзный зевок", "Критическая ошибка")
                CoachTone.WARM -> listOf("Обидный зевок, поправим", "Соперник получил опасный шанс")
            }
        }
        return variants[seed % variants.size]
    }

    private fun buildExplanation(context: CoachContext, tone: CoachTone, seed: Int): String {
        val parts = mutableListOf<String>()
        val deltaAbs = abs(context.deltaWinPct)
        val deltaFmt = String.format(Locale.US, "%.1f", deltaAbs)
        val move = context.playedMoveSan

        val openingInfo = buildOpeningPhrase(context)
        val primaryMotif = context.tacticalMotifs.firstOrNull()

        val lead = when (context.classification) {
            MoveClassification.BOOK -> when (tone) {
                CoachTone.WITTY -> "$move — проверенная дорога${openingInfo.withSpace()}. Пока всё идёт ровно и без лишних приключений."
                CoachTone.STRICT -> "$move соответствует теории${openingInfo.withSpace()}. Оценка стабильна."
                CoachTone.BALANCED -> "$move — книжный ход${openingInfo.withSpace()} с понятным развитием."
                CoachTone.WARM -> "$move — хорошее теоретическое решение${openingInfo.withSpace()}. Фигуры встают на правильные поля."
            }
            MoveClassification.BRILLIANT -> {
                val sac = if (context.isSacrifice) " Жертва оправдана конкретным расчётом." else ""
                when (tone) {
                    CoachTone.WITTY -> "$move ломает оборону соперника — снимаю воображаемую шляпу.$sac"
                    CoachTone.STRICT -> "$move — блестящее тактическое решение с приростом $deltaFmt% шансов.$sac"
                    CoachTone.BALANCED -> "$move переворачивает позицию в вашу пользу.$sac"
                    CoachTone.WARM -> "$move — отличная и смелая идея, которая действительно работает.$sac"
                }
            }
            MoveClassification.GREAT -> when (tone) {
                CoachTone.WITTY -> "Позиция держалась на тонкой нитке, и $move оказался единственным верным ответом."
                CoachTone.STRICT -> "$move — единственный сильнейший ход в критической позиции."
                CoachTone.BALANCED -> "$move решает главную задачу позиции; другие ходы заметно хуже."
                CoachTone.WARM -> "Вы точно почувствовали момент: $move был единственным сильным выбором."
            }
            MoveClassification.BEST -> when (tone) {
                CoachTone.WITTY -> "$move попадает точно в цель и сохраняет лучший план."
                CoachTone.STRICT -> "$move — оптимальный ход по оценке."
                CoachTone.BALANCED -> "$move удерживает максимальную активность и порядок в позиции."
                CoachTone.WARM -> "$move — самый точный ход здесь, вы отлично держите позицию."
            }
            MoveClassification.EXCELLENT -> when (tone) {
                CoachTone.WITTY -> "$move почти не уступает первой линии: крепко, разумно и без суеты."
                CoachTone.STRICT -> "$move — сильное продолжение с минимальной потерей ($deltaFmt% шансов)."
                CoachTone.BALANCED -> "$move поддерживает высокий уровень игры и хороший план."
                CoachTone.WARM -> "$move — очень качественный ход, позиция остаётся приятной."
            }
            MoveClassification.GOOD -> when (tone) {
                CoachTone.WITTY -> "$move делает работу, но в рукаве оставался ход ещё острее."
                CoachTone.STRICT -> "$move допустим, потеря составила $deltaFmt% шансов."
                CoachTone.BALANCED -> "$move сохраняет баланс, хотя был более энергичный вариант."
                CoachTone.WARM -> "$move — вполне хороший ход, который не портит позицию."
            }
            MoveClassification.MISS -> when (tone) {
                CoachTone.WITTY -> "После $move игра остаётся в строю, но выгодный шанс ушёл (потеря $deltaFmt% шансов)."
                CoachTone.STRICT -> "Ход $move упускает решающую возможность (-$deltaFmt% шансов)."
                CoachTone.BALANCED -> "Ход $move оставляет в стороне сильный шанс (-$deltaFmt% шансов)."
                CoachTone.WARM -> "$move не так плох, но здесь был яркий шанс получить больше (-$deltaFmt% шансов)."
            }
            MoveClassification.INACCURACY -> when (tone) {
                CoachTone.WITTY -> "$move слегка ослабляет хватку и отдаёт $deltaFmt% шансов."
                CoachTone.STRICT -> "Неточность $move: потеря $deltaFmt% шансов."
                CoachTone.BALANCED -> "$move стоит $deltaFmt% шансов и отдаёт сопернику немного игры."
                CoachTone.WARM -> "$move немного уступает лучшей идее (-$deltaFmt% шансов)."
            }
            MoveClassification.MISTAKE -> when (tone) {
                CoachTone.WITTY -> "$move открывает сопернику лишние возможности и теряет $deltaFmt% шансов."
                CoachTone.STRICT -> "Ошибка $move ухудшает оценку на $deltaFmt% шансов."
                CoachTone.BALANCED -> "$move заметно ухудшает позицию (потеря $deltaFmt% шансов)."
                CoachTone.WARM -> "После $move позиция усложняется (-$deltaFmt% шансов), но это хороший урок."
            }
            MoveClassification.BLUNDER -> when (tone) {
                CoachTone.WITTY -> "$move дарит сопернику крупный козырь и уносит $deltaFmt% шансов."
                CoachTone.STRICT -> "Грубый зевок $move: потеря $deltaFmt% шансов."
                CoachTone.BALANCED -> "$move — критический зевок с потерей $deltaFmt% шансов."
                CoachTone.WARM -> "$move оказался очень дорогим (-$deltaFmt% шансов). Разберём, как этого избежать."
            }
        }
        parts += lead

        // Best move recommendation for inaccuracies / mistakes / misses / blunders (and good moves optionally)
        val best = context.bestMoveSan
        if (best != null && best != move) {
            val isError = context.classification in ERROR_CLASSIFICATIONS
            if (isError) {
                val pvTail = context.pv1San.take(3).joinToString(" ")
                val lineSuffix = if (pvTail.isNotEmpty() && pvTail != best) " (линия: $pvTail)" else ""
                parts += "Точнее было сыграть $best$lineSuffix."
            } else if (context.classification == MoveClassification.GOOD) {
                parts += "Альтернативой выше точностью шёл ход $best."
            }
        }

        // Threat explanation
        val threat = context.threatMoveSan
        if (threat != null) {
            val threatSeq = context.threatLineSan.take(3).joinToString(" ")
            val seqText = if (threatSeq.isNotEmpty() && threatSeq != threat) " ($threatSeq)" else ""
            if (context.classification in ERROR_CLASSIFICATIONS) {
                parts += "Соперник отвечает $threat$seqText."
            } else if (context.phase == ru.chezok.catchess.core.analytics.GamePhase.OPENING) {
                parts += "Внимание на ответ $threat$seqText."
            }
        }

        // Mate info strictly from typed ScoreValue
        if (context.scoreAfter.type == ScoreType.MATE) {
            val m = context.scoreAfter.mate ?: 0
            if (m > 0) {
                parts += "Форсированный мат в $m."
            } else if (m < 0) {
                parts += "У соперника форсированный мат в ${-m}."
            }
        }

        // Primary tactical motif
        if (primaryMotif != null) {
            parts += describeMotif(primaryMotif)
        } else if (context.isOnlyMove && seed % 2 == 0) {
            parts += "Позиция требовала высокой точности."
        }

        return parts.joinToString(" ")
    }

    private fun describeMotif(motif: TacticalMotifPayload): String {
        val label = motifLabelRu(motif.type)
        val squares = motif.involvedSquares.take(2).joinToString(", ")
        val target = motif.targetSan ?: if (squares.isNotEmpty()) squares else null
        return when {
            motif.attackerSan != null && target != null -> "Ключевой мотив: $label (${motif.attackerSan} против $target)."
            target != null -> "Ключевой мотив: $label (поля $target)."
            else -> "Ключевой мотив: $label."
        }
    }

    private fun pickTakeaway(context: CoachContext, tone: CoachTone, seed: Int): String {
        val primaryMotif = context.tacticalMotifs.firstOrNull()?.type
        if (primaryMotif != null) {
            return when (primaryMotif) {
                TacticalMotif.FORK -> "Всегда проверяйте ответные вилки перед взятием и активным ходом."
                TacticalMotif.DOUBLE_ATTACK -> "Следите за двойными ударами по незащищённым фигурам."
                TacticalMotif.ABSOLUTE_PIN -> "Абсолютная связка лишает фигуру подвижности — используйте это."
                TacticalMotif.RELATIVE_PIN -> "Связанная фигура защищает хуже, чем кажется на первый взгляд."
                TacticalMotif.SKEWER -> "Проверяйте линии, где ценная фигура стоит перед более слабой."
                TacticalMotif.DISCOVERED_CHECK -> "Вскрытый шах часто меняет баланс темпов за один ход."
                TacticalMotif.DISCOVERED_ATTACK -> "Держите в уме линии, которые откроются после ухода фигуры."
                TacticalMotif.HANGING_PIECE -> "Перед ходом проверяйте, все ли ваши фигуры имеют надёжную защиту."
                TacticalMotif.MATE_THREAT -> "При угрозе мата сначала нейтрализуйте атаку, затем считайте материал."
                TacticalMotif.OVERLOADED_DEFENDER -> "Фигура с двумя обязанностями часто не выдерживает тактического удара."
                TacticalMotif.PASSED_PAWN -> "Проходную пешку нужно поддерживать фигурами и ограничивать её блок."
                TacticalMotif.SACRIFICE -> "Жертва оправдана только при конкретном расчёте и компенсации."
                TacticalMotif.CENTER_LOSS -> "Не отдавайте центр без ясной тактической или позиционной причины."
                TacticalMotif.BACK_RANK_WEAKNESS -> "Следите за форточкой и контролем последней горизонтали."
            }
        }

        val options = when (context.classification) {
            MoveClassification.BOOK -> listOf(
                "В дебюте сначала развивайте фигуры и боритесь за центр."
            )
            MoveClassification.BRILLIANT,
            MoveClassification.GREAT -> listOf(
                "Ищите тактические ресурсы в критических позициях с нарушенной защитой."
            )
            MoveClassification.BEST,
            MoveClassification.EXCELLENT,
            MoveClassification.GOOD -> listOf(
                "Сочетайте активность фигур с контролем угроз соперника."
            )
            MoveClassification.MISS -> listOf(
                "В напряжённой позиции сначала пересчитывайте шахи, взятия и угрозы."
            )
            MoveClassification.INACCURACY -> listOf(
                "Сравнивайте свой ход с самым активным профилактическим ответом."
            )
            MoveClassification.MISTAKE,
            MoveClassification.BLUNDER -> when (tone) {
                CoachTone.WITTY -> listOf("Секундная проверка шахов и угроз спасает больше партий, чем вдохновение.")
                else -> listOf("Перед каждым ходом проверяйте шахи, взятия и главный ответ соперника.")
            }
        }
        return options[seed % options.size]
    }

    private fun pickFocus(context: CoachContext): String {
        context.tacticalMotifs.firstOrNull()?.let { motif ->
            return "Тактика: ${motifLabelRu(motif.type)}"
        }
        return when (context.classification) {
            MoveClassification.BOOK -> {
                val name = context.openingName?.takeIf { it.isNotBlank() }
                if (name != null) "Дебют: $name" else "Дебют: развитие и центр"
            }
            MoveClassification.BRILLIANT -> "Тактика: точный расчёт"
            MoveClassification.GREAT -> "Защита: единственный ход"
            MoveClassification.BEST,
            MoveClassification.EXCELLENT,
            MoveClassification.GOOD -> "Позиционная игра и план"
            MoveClassification.MISS -> "Тактика: поиск сильного шанса"
            MoveClassification.INACCURACY -> "Профилактика и точность"
            MoveClassification.MISTAKE,
            MoveClassification.BLUNDER -> "Зевки: проверка угроз"
        }
    }

    private fun buildOpeningPhrase(context: CoachContext): String {
        val name = context.openingName?.takeIf { it.isNotBlank() }
        val eco = context.ecoCode?.takeIf { it.isNotBlank() }
        return when {
            name != null && eco != null -> "в дебюте $name ($eco)"
            name != null -> "в дебюте $name"
            eco != null -> "($eco)"
            else -> ""
        }
    }

    private fun String.withSpace(): String = if (isEmpty()) "" else " $this"

    fun motifLabelRu(motif: TacticalMotif): String = when (motif) {
        TacticalMotif.FORK -> "вилка"
        TacticalMotif.DOUBLE_ATTACK -> "двойной удар"
        TacticalMotif.ABSOLUTE_PIN -> "абсолютная связка"
        TacticalMotif.RELATIVE_PIN -> "относительная связка"
        TacticalMotif.SKEWER -> "линейный удар"
        TacticalMotif.DISCOVERED_CHECK -> "вскрытый шах"
        TacticalMotif.DISCOVERED_ATTACK -> "вскрытое нападение"
        TacticalMotif.HANGING_PIECE -> "висящая фигура"
        TacticalMotif.MATE_THREAT -> "угроза мата"
        TacticalMotif.OVERLOADED_DEFENDER -> "перегрузка защитника"
        TacticalMotif.PASSED_PAWN -> "проходная пешка"
        TacticalMotif.SACRIFICE -> "жертва"
        TacticalMotif.CENTER_LOSS -> "потеря центра"
        TacticalMotif.BACK_RANK_WEAKNESS -> "слабость последней горизонтали"
    }

    private val ERROR_CLASSIFICATIONS = setOf(
        MoveClassification.MISS,
        MoveClassification.INACCURACY,
        MoveClassification.MISTAKE,
        MoveClassification.BLUNDER
    )
}
